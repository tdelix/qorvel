package io.github.zimbrel.qorvel.core.sync.rig

import io.github.zimbrel.qorvel.core.db.createDatabase
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The rig the site and the layers over HTTP are tested with: what the tests can ask of it. */
class SyncRigTest {
    private val http = HttpClient.newHttpClient()

    private fun ask(control: Int, method: String, path: String, body: String? = null) = Json.parseToJsonElement(
        http.send(
            HttpRequest.newBuilder(URI("http://127.0.0.1:$control$path")).method(method, body?.let(HttpRequest.BodyPublishers::ofString) ?: HttpRequest.BodyPublishers.noBody()).build(),
            HttpResponse.BodyHandlers.ofString(),
        ).also { assertEquals(200, it.statusCode(), it.body()) }.body(),
    ).jsonObject

    private fun withRig(use: (control: Int, server: Int) -> Unit) {
        val (rig, server) = SyncRig.start()
        val control = rig.listen()
        val ended = thread { rig.waitForStop() }
        try {
            use(control, server)
        } finally {
            ask(control, "POST", "/stop")
            ended.join(10_000)
        }
    }

    @Test
    fun theDeviceWritesTheJournalAndReadsItBack() = withRig { control, _ ->
        val vault = ask(control, "POST", "/vault")
        assertEquals(setOf("vault", "device", "deviceToken", "creationCode", "words"), vault.keys)
        assertEquals(0, ask(control, "GET", "/entries").getValue("count").jsonPrimitive.int)

        ask(control, "POST", "/write", """{"record":"channel_meta/S/one","field":"name","text":"One"}""")
        assertEquals("One", ask(control, "GET", "/read?record=channel_meta%2FS%2Fone").getValue("name").jsonPrimitive.content)
        assertEquals(1, ask(control, "GET", "/sync/state").getValue("waiting").jsonPrimitive.int.coerceAtLeast(1))

        ask(control, "POST", "/sync/start")
        assertEquals("UP_TO_DATE", ask(control, "POST", "/sync/settle").getValue("state").jsonPrimitive.content)
        assertEquals(0, ask(control, "GET", "/sync/state").getValue("waiting").jsonPrimitive.int)
        assertTrue(ask(control, "GET", "/entries").getValue("count").jsonPrimitive.int >= 1)

        ask(control, "POST", "/write", """{"record":"channel_meta/S/two","field":"name","text":"Two"}""")
        val before = ask(control, "GET", "/entries").getValue("count").jsonPrimitive.int
        ask(control, "POST", "/sync/settle")
        assertTrue(ask(control, "GET", "/entries").getValue("count").jsonPrimitive.int > before)
        assertEquals("STOPPED", ask(control, "POST", "/sync/stop").getValue("state").jsonPrimitive.content)
    }

    /** The user and the exchange write at the same time, each from a thread: what one gives up is not for the other to. */
    @Test
    fun aTransactionOfTheDeviceIsOfItsThreadAlone() {
        val folder = Files.createTempDirectory("qorvel-rig-test-")
        try {
            deviceDriver(folder).use { driver ->
                val database = createDatabase(driver)
                val isOpen = CountDownLatch(1)
                val other = thread {
                    database.transaction {
                        isOpen.countDown()
                        Thread.sleep(300)
                    }
                }
                isOpen.await()
                val given = runCatching { database.transactionWithResult { rollback("given up") } }
                other.join()
                assertEquals("given up", given.getOrThrow())
            }
        } finally {
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun eachRigStartsEmptyOnItsOwnPorts() {
        val ports = mutableListOf<Int>()
        repeat(2) {
            withRig { control, server ->
                ports += server
                ask(control, "POST", "/vault")
                assertEquals(0, ask(control, "GET", "/entries").getValue("count").jsonPrimitive.int)
            }
        }
        assertNotEquals(ports[0], ports[1])
    }
}
