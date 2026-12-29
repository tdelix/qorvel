package io.github.zimbrel.qorvel.core.sync.rig

import app.cash.sqldelight.db.SqlDriver
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.github.zimbrel.qorvel.core.crypto.HostAgreement
import io.github.zimbrel.qorvel.core.crypto.PairingHost
import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException
import io.github.zimbrel.qorvel.core.crypto.ShortCode
import io.github.zimbrel.qorvel.core.crypto.StorageOrigin
import io.github.zimbrel.qorvel.core.crypto.openSnapshotHeader
import io.github.zimbrel.qorvel.core.crypto.openSnapshotState
import io.github.zimbrel.qorvel.core.crypto.signedEpoch
import io.github.zimbrel.qorvel.core.crypto.toJson
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.address
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sync.JournalBench
import io.github.zimbrel.qorvel.core.sync.ReceivedRecords
import io.github.zimbrel.qorvel.core.sync.SyncEngine
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.sync.VaultExchange
import io.github.zimbrel.qorvel.core.vault.VaultOnStorage
import io.github.zimbrel.qorvel.server.ServerConfig
import io.github.zimbrel.qorvel.server.ServerModule
import io.github.zimbrel.qorvel.server.startServer
import io.github.zimbrel.qorvel.syncclient.HttpAttachmentStorage
import io.github.zimbrel.qorvel.syncclient.HttpJournalStorage
import io.github.zimbrel.qorvel.syncclient.HttpRecoveryStorage
import io.github.zimbrel.qorvel.syncclient.HttpSyncStore
import io.github.zimbrel.qorvel.syncclient.PairingClient
import io.github.zimbrel.qorvel.syncclient.PairingSlot
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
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

/** The database of a device, in a file of [folder] as that of the app: the user and the exchange write from two threads, whose transactions a database in memory would mix up. */
internal fun deviceDriver(folder: Path): SqlDriver = DriverFactory("${Files.createTempDirectory(folder, "device-").resolve("qorvel.db")}").createDriver()

/**
 * A storage server and a Kotlin device, for the tests of the layers that talk to a real server (the site, the engine over HTTP). Test code only:
 * both listen on the loopback address, the server keeps an empty database in a folder that is removed at the end, and the device is an instance of
 * `core` over a database of its own in that folder; nothing real is in them. Run by `./gradlew :core:syncRig`; the single line it prints once it is ready says on
 * which ports (`rig ready server=<port> control=<port>`).
 *
 * The device is driven over HTTP on the control port, one request at a time:
 *
 * | Request | Does |
 * |---|---|
 * | `POST /vault` | The device makes its vault and creates it on the server; answers `vault`, `device`, `deviceToken`, `creationCode` and the `words` of the vault (made for the test). |
 * | `POST /household` | The device makes its vault as its screen does, and its exchange follows from then on, of which nothing leaves as long as it has no storage; answers the `words`. |
 * | `POST /put` `{origin, words}` | The user puts the vault of that device on the storage at `origin`: `{outcome}`. |
 * | `GET /sources` | The sources of the device, name to user name, as it opens them. |
 * | `POST /source` `{name, host, username, password}` | The user adds a source on the device, whose list came. |
 * | `POST /source/name` `{from, to}` | The user gives another name to a source of the device. |
 * | `POST /write` `{record, field, text}` | The device writes a field of the overlay. |
 * | `GET /read?record=<id>` | The fields the device holds for a record, name to text, number or null. |
 * | `POST /sources` | The device reads two fictive sources and publishes their channels: `{profile, sources}`. |
 * | `GET /list?profile=<id>` | What the app shows to this profile, as spec/sync/list-v1.json says it. |
 * | `GET /elements?record=<id>` | `{elements}`: what a set holds. |
 * | `POST /gesture` `{does, profile, channels, group, name}` | The gesture of the app on its list; see [RigLists.make]. |
 * | `GET /snapshot` | The latest one of the server, given to a device that has nothing yet: `{taken, epoch, author, covered}`, or `{}` when there is none. |
 * | `POST /sync/start`, `POST /sync/stop` | Starts or stops the exchange of the device with the server. |
 * | `GET /sync/state` | `{state, waiting}`: the state of the engine and the number of changes it has not sent. |
 * | `POST /sync/settle` | Waits until the device has sent and read everything, at most 30 s. |
 * | `GET /entries` | `{count}`: the entries the server holds in the journal of the vault. |
 * | `POST /pair/show` `{origin, typed}` | The device shows a new code, for a site at `origin`: `{shown}`, the text of the QR code, or the short code when `typed` is there. |
 * | `POST /pair/meet` | Waits for whoever reads that code, at most 30 s: `{code, name}`, the six digits and what it calls itself. |
 * | `POST /pair/admit` | The user says yes: `{outcome, device}`. |
 * | `POST /pair/exclude` | Takes the last device let in out of the vault, which is done once an exchange went through. |
 * | `GET /devices` | Whether each device of the vault has its place still, by its identifier. |
 * | `GET /backup` | `{file}`: a backup of the device, in hexadecimal. |
 * | `POST /backup/import` `{file, words}` | The device merges a backup: `{outcome}`. |
 * | `POST /backup/restore` `{file, words}` | A device that has nothing takes the vault back from a backup: `{outcome, vault, devices, sources}`. |
 * | `POST /words` `{words}` | `{inForce}`: whether the device holds these for the words of its vault. |
 * | `POST /stop` | Ends the process. |
 */
internal class SyncRig private constructor(private val server: io.github.zimbrel.qorvel.server.RunningServer, private val serverPort: Int, private val data: Path) {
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
    private lateinit var exchange: VaultExchange
    private var running: Job? = null
    private lateinit var made: RigVault
    private lateinit var lists: RigLists
    private lateinit var backups: RigBackups
    private lateinit var pairing: PairingClient
    private var showing: PairingHost? = null
    private var met: HostAgreement? = null
    private var admitted: String? = null

    private suspend fun makeVault(): JsonObject {
        device = JournalBench.launch(deviceDriver(data), clock, Dispatchers.IO)
        made = device.makeVaultOn(client, base)
        pairing = PairingClient(client, base, made.deviceToken, pollMillis = 100)
        storage = HttpJournalStorage(client, base, made.vault, made.deviceToken)
        engine = device.engine(storage)
        lists = RigLists(device, clock, HttpAttachmentStorage(HttpSyncStore(client, base, made.vault, made.deviceToken)))
        backups = RigBackups(device, clock, data)
        return buildJsonObject {
            put("vault", made.vault)
            put("device", made.device)
            put("deviceToken", made.deviceToken)
            put("creationCode", RIG_CREATION_CODE)
            put("words", made.words)
        }
    }

    /** As the app has it: the exchange follows before there is any storage. */
    private suspend fun makeHousehold(): JsonObject {
        stop()
        val bench = JournalBench.launch(deviceDriver(data), clock, Dispatchers.IO)
        device = bench
        val words = bench.makeVault()
        val following = VaultExchange({ bench.household }, MutableStateFlow(true), engineAt = { _, place ->
            storage = HttpJournalStorage(client, place.origin, place.vault, place.deviceToken)
            bench.engine(storage).also { engine = it }
        })
        exchange = following
        running = scope.launch { following.follow() }
        return buildJsonObject { put("words", words) }
    }

    private suspend fun put(body: JsonObject): JsonObject {
        val origin = body.text("origin")
        val outcome = exchange.whileStopped {
            VaultOnStorage(device.household, Dispatchers.IO).put(HttpRecoveryStorage(client, origin), origin, RIG_CREATION_CODE, body.text("words"))
        }
        return buildJsonObject { put("outcome", outcome::class.simpleName) }
    }

    private suspend fun sources() = JsonObject(
        device.registry.all().associate { source ->
            source.name to JsonPrimitive((device.registry.open(source.id)?.secrets as? SourceSecrets.Xtream)?.username)
        },
    )

    private suspend fun addSource(body: JsonObject): JsonObject {
        val id = device.registry.add(body.text("name"), SourceAddress(body.text("host")), SourceSecrets.Xtream(body.text("username"), body.text("password")))
        // Nobody answers there: its list is said to have come.
        device.sql("UPDATE source SET last_refreshed_at = 1 WHERE id = '$id'")
        return JsonObject(emptyMap())
    }

    private suspend fun renameSource(body: JsonObject): JsonObject {
        val source = device.registry.all().single { it.name == body.text("from") }
        device.registry.update(source.id, body.text("to"), source.address(), streamFormatOverride = null)
        return JsonObject(emptyMap())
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

    private suspend fun snapshot(): JsonObject = device.household.open()!!.use { vault ->
        val there = storage.readSince(null, 1).snapshot ?: return JsonObject(emptyMap())
        val keyring = vault.keyring
        keyring.vaultKeyOf(signedEpoch(there.header))!!.use { key ->
            val header = openSnapshotHeader(there.header, keyring.vault, key, keyring::signingKeyOf)
            val state = ReceivedRecords.of(openSnapshotState(storage.readAttachment("${header.attachment.identifier}")!!, header, keyring.vault, key))
            val newcomer = JournalBench.launch(deviceDriver(data), clock, Dispatchers.IO)
            val isTaken = try {
                newcomer.receiver.receive(state)
            } catch (_: RefusedBytesException) {
                false
            }
            buildJsonObject {
                put("taken", isTaken)
                put("epoch", header.epoch)
                put("author", "${header.author}")
                put("covered", header.covered.toJson())
            }
        }
    }

    private suspend fun show(body: JsonObject): JsonObject {
        val origin = StorageOrigin(body.text("origin"))
        val code = ShortCode.draw()
        val isTyped = "typed" in body
        val host = device.household.open()!!.use { vault ->
            val (id, devices) = vault.keyring.vault to vault.keyring.body.devices
            if (isTyped) PairingHost.showingShortCode(code, id, origin, devices, vault.author) else PairingHost.showingCode(id, origin, devices, vault.author)
        }
        pairing.open(made.vault, "${host.mailbox}")
        showing = host
        return buildJsonObject { put("shown", if (isTyped) code.shown else host.link!!) }
    }

    private suspend fun meet(): JsonObject = withTimeout(SETTLE_MILLIS) {
        val host = showing!!
        val box = "${host.mailbox}"
        pairing.fill(box, PairingSlot.Response, host.answer(pairing.waitSlot(box, PairingSlot.Commitment)))
        val agreement = host.agree(pairing.waitSlot(box, PairingSlot.Reveal))
        met = agreement
        buildJsonObject {
            put("code", agreement.code)
            put("name", agreement.guestName)
        }
    }

    private suspend fun admit(): JsonObject {
        val guest = met!!.accept()
        val box = "${showing!!.mailbox}"
        val outcome = engine.admit(guest) { name, hash -> pairing.approve(made.vault, box, name, hash) }
        admitted = "${guest.device.identifier}"
        return buildJsonObject {
            put("outcome", outcome.name)
            put("device", admitted)
        }
    }

    private suspend fun exclude(): JsonObject {
        engine.revoke(setOf(admitted!!))
        return JsonObject(emptyMap())
    }

    private suspend fun devices(): JsonObject = device.household.open()!!.use { vault ->
        JsonObject(vault.keyring.body.devices.associate { "${it.identifier}" to JsonPrimitive(it.isActive) })
    }

    private suspend fun answer(exchange: HttpExchange): JsonElement = turn.withLock {
        val body = exchange.requestBody.readBytes().decodeToString().takeIf { it.isNotBlank() }?.let { Json.parseToJsonElement(it).jsonObject }
        // What is done here comes after what the caller did just before, however short ago.
        clock.instant = Clock.System.now()
        when ("${exchange.requestMethod} ${exchange.requestURI.path}") {
            "POST /vault" -> makeVault()
            "POST /household" -> makeHousehold()
            "POST /put" -> put(body ?: error("a body is expected"))
            "GET /sources" -> sources()
            "POST /source" -> addSource(body ?: error("a body is expected"))
            "POST /source/name" -> renameSource(body ?: error("a body is expected"))
            "POST /write" -> write(body ?: error("a body is expected"))
            "GET /read" -> read(exchange.asked("record"))
            "POST /sources" -> lists.addSources()
            "GET /list" -> lists.shown(exchange.asked("profile"))
            "GET /elements" -> lists.elements(exchange.asked("record"))
            "POST /gesture" -> lists.make(body ?: error("a body is expected"))
            "GET /snapshot" -> snapshot()
            "POST /sync/start" -> start()
            "POST /sync/stop" -> stop()
            "GET /sync/state" -> state()
            "POST /sync/settle" -> settle()
            "GET /entries" -> entries()
            "POST /pair/show" -> show(body ?: error("a body is expected"))
            "POST /pair/meet" -> meet()
            "POST /pair/admit" -> admit()
            "POST /pair/exclude" -> exclude()
            "GET /devices" -> devices()
            "GET /backup" -> backups.export()
            "POST /backup/import" -> body!!.let { backups.import(it.text("file"), it.text("words")) }
            "POST /backup/restore" -> body!!.let { backups.restore(it.text("file"), it.text("words")) }
            "POST /words" -> backups.check(body!!.text("words"))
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

    private fun HttpExchange.asked(name: String): String {
        val value = requestURI.rawQuery.orEmpty().split('&').firstOrNull { it.startsWith("$name=") } ?: error("$name is expected")
        return URLDecoder.decode(value.substringAfter('='), Charsets.UTF_8)
    }

    private fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.content

    companion object {
        private const val SETTLE_MILLIS = 30_000L
        private const val PAGE = 500

        /** The server on a free port, in an empty folder. */
        fun start(): Pair<SyncRig, Int> {
            val data = Files.createTempDirectory("qorvel-rig-")
            val config = ServerConfig(setOf(ServerModule.Sync), port = 0, dataDirectory = data, creationCode = RIG_CREATION_CODE)
            val server = startServer(config, host = "127.0.0.1")
            val port = runBlocking { server.port() }
            Runtime.getRuntime().addShutdownHook(Thread { data.toFile().deleteRecursively() })
            return SyncRig(server, port, data) to port
        }
    }
}

fun main() {
    val (rig, serverPort) = SyncRig.start()
    val control = rig.listen()
    println("rig ready server=$serverPort control=$control")
    rig.waitForStop()
}
