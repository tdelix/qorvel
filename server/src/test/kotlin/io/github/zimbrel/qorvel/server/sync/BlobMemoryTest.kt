package io.github.zimbrel.qorvel.server.sync

import java.io.InputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Path
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.CRC32
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * What the server holds in memory for an attachment does not depend on its size. The real server runs in a JVM whose heap is a fraction of what one attachment takes
 * twice (the row read whole, then its copy in the channel of the answer), as the one of the image is for fifty mebibytes in 512: attachments of [BLOB_BYTES], clients that
 * come together, that read slowly or not at all, that go away.
 */
class BlobMemoryTest {
    @get:Rule
    val tempDirectory = TempDirectories()

    private val heapMegabytes = 64
    private lateinit var directory: Path
    private lateinit var process: Process
    private lateinit var base: String
    private lateinit var vault: String
    private lateinit var bearer: String
    private val client = HttpClient.newHttpClient()
    private val stalled = mutableListOf<InputStream>()

    @Before
    fun start() {
        directory = tempDirectory()
        vault = randomId()
        val deviceToken = newToken(SecureRandom())
        SyncDatabase.open(directory).use { db ->
            val store = SyncStore(db.database)
            check(store.createVault(vault, randomId(), sha256(newToken(SecureRandom())), fakeKeyring(vault, 1), 1, sha256(deviceToken)) == CreateResult.Created)
            // Put in by the test, whose heap is its own.
            check(store.putBlob(vault, READ_ID, content(), Long.MAX_VALUE) == BlobResult.Stored)
        }
        bearer = "Bearer ${encodeBase64Url(deviceToken)}"
        val java = ProcessHandle.current().info().command().orElse("java")
        process = ProcessBuilder(
            java, "-Xmx${heapMegabytes}m", "-XX:+UseSerialGC", "-Xss512k", "-XX:+ExitOnOutOfMemoryError",
            "-cp", System.getProperty("java.class.path"), "io.github.zimbrel.qorvel.server.sync.BlobMemoryServerKt", directory.toString(),
        ).redirectErrorStream(true).redirectOutput(directory.resolve("server.log").toFile()).start()
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60)
        var port: String? = null
        while (port == null && System.nanoTime() < deadline) {
            port = directory.resolve("server.log").toFile().readLines().firstOrNull { it.startsWith("PORT ") }?.removePrefix("PORT ")
            if (port == null) Thread.sleep(100)
        }
        base = "http://127.0.0.1:${checkNotNull(port) { "The server did not start: ${log()}" }}/api/v1/vaults/$vault/blobs"
    }

    @After
    fun stop() {
        stalled.forEach { runCatching { it.close() } }
        process.destroyForcibly().waitFor()
    }

    private fun log() = directory.resolve("server.log").toFile().takeIf { it.exists() }?.readText().orEmpty().lines().take(15).joinToString("\n")

    private fun read(id: String = READ_ID): HttpRequest = HttpRequest.newBuilder(URI("$base/$id")).header("Authorization", bearer).build()

    /** The same bytes each time, which the reader checks as they come. */
    private fun content() = ByteArray(BLOB_BYTES) { (it * 31 + it / 65_536).toByte() }

    private val expectedCrc = CRC32().also { it.update(content()) }.value

    /** What came of a read to its end: its status, and the length and checksum of what it carried. */
    private class Read(val status: Int, val length: Long, val crc: Long)

    private fun readToTheEnd(request: HttpRequest, pauseMillis: Long = 0): Read {
        val response = client.send(request, HttpResponse.BodyHandlers.ofInputStream())
        val crc = CRC32()
        var length = 0L
        response.body().use { input ->
            val buffer = ByteArray(65_536)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                crc.update(buffer, 0, n)
                length += n
                if (pauseMillis > 0) Thread.sleep(pauseMillis)
            }
        }
        return Read(response.statusCode(), length, crc.value)
    }

    private fun together(count: Int, body: (Int) -> Read): List<Read> {
        val reads = arrayOfNulls<Read>(count)
        val threads = List(count) { n -> Thread { reads[n] = runCatching { body(n) }.getOrElse { Read(-1, 0, 0) } }.also { it.start() } }
        threads.forEach { it.join(TimeUnit.MINUTES.toMillis(2)) }
        return reads.map { it ?: Read(-2, 0, 0) }
    }

    private fun assertAnsweredOrTurnedAway(reads: List<Read>) {
        assertTrue("The server is gone: exit ${if (process.isAlive) "none" else process.exitValue()}\n${log()}", process.isAlive)
        reads.forEach {
            when (it.status) {
                200 -> {
                    assertEquals(BLOB_BYTES.toLong(), it.length)
                    assertEquals(expectedCrc, it.crc)
                }
                429, 503 -> Unit
                else -> throw AssertionError("A read ended with ${it.status}\n${log()}")
            }
        }
    }

    @Test(timeout = 240_000)
    fun readsThatComeTogetherAreAnsweredOrTurnedAwayAndNeverStopTheServer() {
        val reads = together(READERS) { readToTheEnd(read()) }
        assertAnsweredOrTurnedAway(reads)
        assertTrue("None of them was answered", reads.any { it.status == 200 })
        assertEquals("The server answers the next one", 200, readToTheEnd(read()).status)
    }

    @Test(timeout = 240_000)
    fun slowReadersDoNotKeepWhatAnotherNeeds() {
        val reads = together(READERS) { readToTheEnd(read(), pauseMillis = 5) }
        assertAnsweredOrTurnedAway(reads)
        assertTrue(reads.count { it.status == 200 } >= 2)
    }

    @Test(timeout = 240_000)
    fun readersThatStopReadingOrGoAwayHoldNothingAndLockNothing() {
        repeat(STALLED) {
            val response = client.send(read(), HttpResponse.BodyHandlers.ofInputStream())
            assertEquals(200, response.statusCode())
            // Not a byte read: the server has more to say than the connection takes.
            stalled += response.body()
        }
        repeat(STALLED) {
            val response = client.send(read(), HttpResponse.BodyHandlers.ofInputStream())
            response.body().use { it.readNBytes(1_000) }
        }
        // Another is answered at once, and so is a write: no stalled client holds the database or what the others need.
        val started = System.nanoTime()
        val another = readToTheEnd(read())
        assertTrue("Answered after ${TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - started)} s: ${another.status}", another.status == 200 && System.nanoTime() - started < TimeUnit.SECONDS.toNanos(30))
        assertEquals(expectedCrc, another.crc)
        val small = HttpRequest.newBuilder(URI("$base/${randomId()}")).header("Authorization", bearer).PUT(HttpRequest.BodyPublishers.ofByteArray(ByteArray(100))).build()
        assertEquals(201, client.send(small, HttpResponse.BodyHandlers.discarding()).statusCode())
        assertTrue("The server is gone\n${log()}", process.isAlive)
    }

    @Test(timeout = 240_000)
    fun attachmentsSentTogetherAreStoredOrTurnedAwayAndNeverStopTheServer() {
        val sent = AtomicInteger()
        val ids = List(WRITERS) { randomId() }
        val statuses = together(WRITERS) { n ->
            val request = HttpRequest.newBuilder(URI("$base/${ids[n]}")).header("Authorization", bearer)
                .PUT(HttpRequest.BodyPublishers.fromPublisher(HttpRequest.BodyPublishers.ofInputStream { content().inputStream() }, BLOB_BYTES.toLong())).build()
            Read(client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode().also { if (it == 201) sent.incrementAndGet() }, 0, 0)
        }
        assertTrue("The server is gone\n${log()}", process.isAlive)
        statuses.forEach { assertTrue("A write ended with ${it.status}\n${log()}", it.status in listOf(201, 429, 503)) }
        assertTrue("None was stored", sent.get() > 0)
        ids.forEachIndexed { n, id -> if (statuses[n].status == 201) assertEquals(expectedCrc, readToTheEnd(read(id)).crc) }
    }

    private companion object {
        const val READ_ID = "0123456789abcdef0123456789abcdef"
        const val BLOB_BYTES = 36 shl 20
        const val READERS = 4
        const val WRITERS = 3
        const val STALLED = 6
    }
}
