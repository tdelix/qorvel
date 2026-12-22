package io.github.zimbrel.qorvel.core.sync.rig

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.sync.JournalBench
import io.github.zimbrel.qorvel.core.sync.SyncEngine
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.server.ServerConfig
import io.github.zimbrel.qorvel.server.ServerModule
import io.github.zimbrel.qorvel.server.startServer
import io.github.zimbrel.qorvel.syncclient.HttpJournalStorage
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.time.Clock
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * A storage server and a Kotlin device, for the tests of the layers that talk to a real server (the site, the engine over HTTP). Test code only:
 * both listen on the loopback address, the server keeps an empty database in a folder that is removed at the end, and the device is an instance of
 * `core` over an in-memory database; nothing real is in them. Run by `./gradlew :core:syncRig`; the single line it prints once it is ready says on
 * which ports (`rig ready server=<port> control=<port>`).
 *
 * The device is driven over HTTP on the control port, one request at a time:
 *
 * | Request | Does |
 * |---|---|
 * | `POST /vault` | The device makes its vault and creates it on the server; answers `vault`, `device`, `deviceToken`, `creationCode`. |
 * | `POST /write` `{record, field, text}` | The device writes a field of the overlay. |
 * | `GET /read?record=<id>` | The fields the device holds for a record, name to text, number or null. |
 * | `POST /sync/start`, `POST /sync/stop` | Starts or stops the exchange of the device with the server. |
 * | `GET /sync/state` | `{state, waiting}`: the state of the engine and the number of changes it has not sent. |
 * | `POST /sync/settle` | Waits until the device has sent and read everything, at most 30 s. |
 * | `GET /entries` | `{count}`: the entries the server holds in the journal of the vault. |
 * | `POST /stop` | Ends the process. |
 */
internal class SyncRig private constructor(private val server: io.github.zimbrel.qorvel.server.RunningServer, private val serverPort: Int) {
    private val clock = SettableClock(Clock.System.now())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val turn = Mutex()
    private val client = HttpClient(OkHttp)
    private val base = "http://127.0.0.1:$serverPort"
    private val done = CountDownLatch(1)
    private val ticking = scope.launch {
        while (true) {
            clock.instant = Clock.System.now()
            delay(50)
        }
    }
    private lateinit var device: JournalBench
    private lateinit var storage: HttpJournalStorage
    private lateinit var engine: SyncEngine
    private var running: Job? = null

    private suspend fun makeVault(): JsonObject {
        device = JournalBench.launch(inMemoryDriver(), clock, Dispatchers.IO)
        device.makeVault()
        val (vault, sealed) = device.household.open()!!.use { it.keyring.vault.toString() to it.keyring.bytes }
        val id = Identifier(Uuid.parse(DEVICE_ID).toByteArray()).toString()
        val response = client.post("$base/api/v1/vaults") {
            header("X-QorveL-Creation-Code", CREATION_CODE)
            contentType(ContentType.Application.Json)
            val recovery = ByteArray(32).also(SecureRandom()::nextBytes)
            setBody(
                buildJsonObject {
                    put("vault", vault)
                    put("device", id)
                    put("recoveryTokenHash", b64(MessageDigest.getInstance("SHA-256").digest(recovery)))
                    put("keyring", b64(sealed))
                }.toString(),
            )
        }
        check(response.status.isSuccess()) { "the server refused the vault: ${response.status}" }
        val token = Json.parseToJsonElement(response.bodyAsText()).jsonObject.getValue("deviceToken").jsonPrimitive.content
        storage = HttpJournalStorage(client, base, vault, token)
        engine = device.engine(storage)
        return buildJsonObject {
            put("vault", vault)
            put("device", id)
            put("deviceToken", token)
            put("creationCode", CREATION_CODE)
        }
    }

    private suspend fun write(body: JsonObject): JsonObject {
        device.overlay.write(body.text("record"), mapOf(body.text("field") to OverlayValue.Text(body.text("text"))))
        return JsonObject(emptyMap())
    }

    private suspend fun read(record: String): JsonObject = JsonObject(
        device.overlay.read(record).mapValues { (_, field) ->
            when (val value = field.value) {
                is OverlayValue.Text -> JsonPrimitive(value.value)
                is OverlayValue.Integer -> JsonPrimitive(value.value)
                OverlayValue.Cleared -> JsonNull
                else -> JsonPrimitive("sealed")
            }
        },
    )

    private fun start(): JsonObject {
        if (running?.isActive != true) running = scope.launch { engine.run() }
        return state()
    }

    private suspend fun stop(): JsonObject {
        running?.cancelAndJoin()
        running = null
        return state()
    }

    private fun state(): JsonObject = buildJsonObject {
        put("state", if (::engine.isInitialized) engine.state.value.name else SyncState.STOPPED.name)
        put("waiting", if (::device.isInitialized) device.waiting().size else 0)
    }

    private suspend fun settle(): JsonObject {
        withTimeout(SETTLE_MILLIS) {
            var calm = 0
            while (calm < 3) {
                calm = if (engine.state.value == SyncState.UP_TO_DATE && device.waiting().isEmpty()) calm + 1 else 0
                delay(300)
            }
        }
        return state()
    }

    private suspend fun entries(): JsonObject {
        var count = 0
        var position: String? = null
        do {
            val page = storage.readSince(position, PAGE)
            count += page.entries.size
            position = page.position
        } while (page.hasMore)
        return buildJsonObject { put("count", count) }
    }

    private suspend fun answer(exchange: HttpExchange): JsonElement = turn.withLock {
        val body = exchange.requestBody.readBytes().decodeToString().takeIf { it.isNotBlank() }?.let { Json.parseToJsonElement(it).jsonObject }
        when ("${exchange.requestMethod} ${exchange.requestURI.path}") {
            "POST /vault" -> makeVault()
            "POST /write" -> write(body ?: error("a body is expected"))
            "GET /read" -> read(Regex("record=([^&]*)").find(exchange.requestURI.rawQuery.orEmpty())?.groupValues?.get(1)?.let { java.net.URLDecoder.decode(it, Charsets.UTF_8) } ?: error("record is expected"))
            "POST /sync/start" -> start()
            "POST /sync/stop" -> stop()
            "GET /sync/state" -> state()
            "POST /sync/settle" -> settle()
            "GET /entries" -> entries()
            "POST /stop" -> JsonObject(emptyMap()).also { done.countDown() }
            else -> throw NoSuchElementException()
        }
    }

    /** Listens on the loopback address, on a free port; returns it. */
    fun listen(): Int {
        val http = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        http.executor = Executors.newCachedThreadPool()
        http.createContext("/") { exchange ->
            val (status, text) = try {
                200 to runBlocking { answer(exchange) }.toString()
            } catch (_: NoSuchElementException) {
                404 to """{"error":"unknown request"}"""
            } catch (e: Exception) {
                // The kind of failure only: the answer of a server may carry what the device must not repeat.
                500 to buildJsonObject { put("error", e::class.simpleName.orEmpty()) }.toString()
            }
            val bytes = text.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        http.start()
        controlServer = http
        return http.address.port
    }

    private var controlServer: HttpServer? = null

    fun waitForStop() {
        done.await()
        // The answer to the request that ended it is still being written.
        controlServer?.stop(1)
        ticking.cancel()
        runBlocking { running?.cancelAndJoin() }
        client.close()
        server.stop()
        scope.cancel()
    }

    private fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.content

    companion object {
        private const val CREATION_CODE = "the code of the tests"
        private const val DEVICE_ID = "3f0c7a52-9d1e-4b7c-8a06-5e2d41b9c7f3"
        private const val SETTLE_MILLIS = 30_000L
        private const val PAGE = 500

        private fun b64(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

        /** The server on a free port, in an empty folder. */
        fun start(): Pair<SyncRig, Int> {
            val data = Files.createTempDirectory("qorvel-rig-")
            val config = ServerConfig(setOf(ServerModule.Sync), port = 0, dataDirectory = data, creationCode = CREATION_CODE)
            val server = startServer(config, host = "127.0.0.1")
            val port = runBlocking { server.port() }
            Runtime.getRuntime().addShutdownHook(Thread { data.toFile().deleteRecursively() })
            return SyncRig(server, port) to port
        }
    }
}

fun main() {
    val (rig, serverPort) = SyncRig.start()
    val control = rig.listen()
    println("rig ready server=$serverPort control=$control")
    rig.waitForStop()
}
