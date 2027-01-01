package io.github.zimbrel.qorvel.server.sync

import io.github.zimbrel.qorvel.server.RunningServer
import io.github.zimbrel.qorvel.server.ServerConfig
import io.github.zimbrel.qorvel.server.ServerModule
import io.github.zimbrel.qorvel.server.startServer
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Path
import java.security.SecureRandom
import java.sql.DriverManager
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The real server, with an attachment deleted while it is read, and with sendings that are cut. */
class BlobEdgesTest {
    @get:Rule
    val tempDirectory = TempDirectories()

    private val directory: Path = tempDirectory()
    private val vault = randomId()
    private val deviceToken = newToken(SecureRandom())
    private val bearer = "Bearer ${encodeBase64Url(deviceToken)}"
    private val client = HttpClient.newHttpClient()
    private var server: RunningServer? = null

    private fun start(quota: Long = 1L shl 30): String {
        SyncDatabase.open(directory).use { db ->
            SyncStore(db.database).createVault(vault, randomId(), randomHash(), fakeKeyring(vault, 1), 1, sha256(deviceToken))
        }
        val running = startServer(
            ServerConfig(setOf(ServerModule.Sync), port = 0, dataDirectory = directory, creationCode = "a-creation-code-for-the-test", quotaBytes = quota, reservedBytes = 0),
            host = "127.0.0.1",
        )
        server = running
        return "http://127.0.0.1:${runBlocking { running.port() }}/api/v1/vaults/$vault/blobs"
    }

    @After
    fun stop() {
        server?.stop()
    }

    private fun count(table: String): Long = DriverManager.getConnection("jdbc:sqlite:${directory.resolve(SyncDatabase.FILE_NAME)}").use { connection ->
        connection.createStatement().use { it.executeQuery("SELECT COUNT(*) FROM $table").use { rows -> rows.next(); rows.getLong(1) } }
    }

    private fun put(base: String, id: String, size: Int): Int = client.send(
        HttpRequest.newBuilder(URI("$base/$id")).header("Authorization", bearer)
            .PUT(HttpRequest.BodyPublishers.fromPublisher(HttpRequest.BodyPublishers.ofInputStream { ByteArray(size) { 5 }.inputStream() }, size.toLong())).build(),
        HttpResponse.BodyHandlers.discarding(),
    ).statusCode()

    @Test(timeout = 120_000)
    fun anAttachmentDeletedWhileItIsReadEndsShortOfItsLengthNeverWhole() {
        val base = start()
        val size = 40 shl 20
        val id = randomId()
        assertEquals(201, put(base, id, size))
        val response = client.send(HttpRequest.newBuilder(URI("$base/$id")).header("Authorization", bearer).build(), HttpResponse.BodyHandlers.ofInputStream())
        assertEquals(200, response.statusCode())
        assertEquals(size.toLong(), response.headers().firstValueAsLong("Content-Length").orElse(-1))
        var read = 0L
        val outcome = try {
            response.body().use { input ->
                read += input.readNBytes(100).size
                // The server is held by what the connection has not taken yet; the attachment goes now.
                assertEquals(204, client.send(HttpRequest.newBuilder(URI("$base/$id")).header("Authorization", bearer).DELETE().build(), HttpResponse.BodyHandlers.discarding()).statusCode())
                val buffer = ByteArray(65_536)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    read += n
                }
            }
            "ended after $read bytes"
        } catch (e: IOException) {
            "cut after $read bytes"
        }
        assertTrue("A client took $outcome of $size for a whole file", read < size)
    }

    @Test(timeout = 120_000)
    fun sendingsThatAreCutOverAndOverKeepNoRoomAndNoChunk() {
        val base = start(quota = 6L shl 20)
        repeat(8) {
            Socket(InetAddress.getByName("127.0.0.1"), URI(base).port).use { socket ->
                val out = socket.getOutputStream()
                out.write("PUT /api/v1/vaults/$vault/blobs/${randomId()} HTTP/1.1\r\nHost: x\r\nAuthorization: $bearer\r\nContent-Length: ${5 shl 20}\r\nContent-Type: application/octet-stream\r\n\r\n".toByteArray())
                out.write(ByteArray(2 shl 20))
                out.flush()
                Thread.sleep(300)
            }
        }
        val deadline = System.nanoTime() + 20_000_000_000L
        while ((count("upload") > 0 || count("attachment_chunk") > 0) && System.nanoTime() < deadline) Thread.sleep(100)
        assertEquals("no sending left", 0L, count("upload"))
        assertEquals("no chunk left", 0L, count("attachment_chunk"))
        assertEquals("the vault is not blocked", 201, put(base, randomId(), 5 shl 20))
    }

    @Test
    fun sendingsUnderWayCountInTheRoomOfANewSendingAndAreDroppedWhenTheServerStarts() {
        SyncDatabase.open(directory).use { db ->
            val store = SyncStore(db.database)
            check(store.createVault(vault, randomId(), randomHash(), fakeKeyring(vault, 1), 1, sha256(deviceToken)) == CreateResult.Created)
            val quota = 3L shl 20
            val first = store.beginBlob(vault, randomId(), 2L shl 20, quota)
            assertTrue("the first has room", first is BlobBegin.Begun)
            assertEquals("the second has none: the first is counted", BlobBegin.QuotaExceeded, store.beginBlob(vault, randomId(), 2L shl 20, quota))
            store.dropUnfinishedUploads()
            assertTrue("none is left to count", store.beginBlob(vault, randomId(), 2L shl 20, quota) is BlobBegin.Begun)
        }
    }
}
