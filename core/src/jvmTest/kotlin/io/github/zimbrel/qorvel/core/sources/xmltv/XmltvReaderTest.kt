package io.github.zimbrel.qorvel.core.sources.xmltv

import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetConfig
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.sources.m3u.M3uReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.io.files.Path
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import okio.Buffer
import okio.BufferedSink
import java.io.File
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.zip.GZIPOutputStream
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

// Real sockets (MockWebServer): these tests run in real time.
class XmltvReaderTest {

    private val server = MockWebServer()
    private val net = NetClient(OkHttpClient(), NetConfig(appVersion = "1.0"), Dispatchers.IO)
    private val spoolDir: File = Files.createTempDirectory("xmltv-reader-test").toFile()
    private val reader = XmltvReader(net, Path(spoolDir.path))

    @BeforeTest
    fun startServer() = server.start()

    @AfterTest
    fun cleanUp() {
        server.close()
        net.close()
        spoolDir.deleteRecursively()
    }

    private fun files() = spoolDir.listFiles().orEmpty().toList()

    private suspend fun XmltvReader.read(url: String, onChannel: suspend (XmltvChannel) -> Unit, onProgramme: suspend (XmltvProgramme) -> Unit) =
        download(url) { it.read(onChannel, onProgramme) }

    private suspend fun readAll(path: String): Pair<List<Any>, XmltvReadSummary> {
        val items = mutableListOf<Any>()
        val summary = reader.read(server.url(path).toString(), { items += it }, { items += it })!!
        return items to summary
    }

    @Test
    fun aGzGuideReadsLikeThePlainOne() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().body(GUIDE).build())
        server.enqueue(MockResponse.Builder().body(gzip(GUIDE)).build())

        val plain = readAll("/guide.xml")
        val gz = readAll("/guide.xml.gz")

        assertEquals(XmltvReadSummary(channels = 2, programmes = 2, skipped = 0), plain.second)
        assertEquals(plain, gz)
    }

    @Test
    fun aBodyCutInTransferFailsWithTheNetworkErrorNotTruncated() = runBlocking<Unit> {
        val whole = "<tv>" + (0 until 200).joinToString("") { programme(it) }
        server.enqueue(
            MockResponse.Builder().body(object : MockResponseBody {
                override val contentLength = whole.length * 2L

                override fun writeTo(sink: BufferedSink) {
                    sink.writeUtf8(whole)
                    sink.flush()
                }
            }).onResponseEnd(SocketEffect.ShutdownConnection).build(),
        )

        assertFailsWith<NetException.Transport> { readAll("/guide.xml") }
        assertEquals(emptyList(), files())
    }

    /** As `gzip` makes it from a file, then as some panels join several: neither says so in its address. */
    @Test
    fun anArchiveThatNamesItsFileOrHasSeveralPartsIsRead() = runBlocking<Unit> {
        val named = gzip(GUIDE).readByteArray().let { it.copyOf(3) + 8 + it.copyOfRange(4, 10) + "guide.xml".encodeToByteArray() + 0 + it.copyOfRange(10, it.size) }
        val parts = GUIDE.chunked(GUIDE.length / 2 + 1).map { gzip(it).readByteArray() }.reduce(ByteArray::plus)
        listOf(named, parts).forEach { bytes ->
            server.enqueue(MockResponse.Builder().body(Buffer().write(bytes)).build())
            assertEquals(XmltvReadSummary(channels = 2, programmes = 2, skipped = 0), readAll("/epg").second)
        }
    }

    @Test
    fun aDamagedArchiveIsATruncatedGuide() = runBlocking<Unit> {
        val whole = gzip(GUIDE).readByteArray()
        listOf(whole.copyOf(whole.size / 2), whole.copyOf().also { it.fill(-1, whole.size / 2, whole.size) }).forEach { bytes ->
            server.enqueue(MockResponse.Builder().body(Buffer().write(bytes)).build())
            assertFailsWith<XmltvException.Truncated> { readAll("/guide.xml.gz") }
        }
        assertEquals(emptyList(), files())
    }

    /** The device may empty the cache of an app at any time. */
    @Test
    fun aGuideWhoseFileIsGoneBeforeItIsReadIsATruncatedOne() = runBlocking<Unit> {
        repeat(2) { server.enqueue(MockResponse.Builder().body(GUIDE).build()) }
        val url = server.url("/guide.xml").toString()

        assertFailsWith<XmltvException.Truncated> {
            reader.download(url) { guide ->
                files().forEach { it.delete() }
                guide.read({}, {})
            }
        }
        assertFailsWith<XmltvException.Truncated> {
            reader.download(url) { guide ->
                guide.read({}, {})
                files().forEach { it.delete() }
                guide.read({}, {})
            }
        }
    }

    /** The storage of a box is small: a guide its server compresses takes ten times less of it. */
    @Test
    fun aGuideSentCompressedIsKeptSoAndDeletedOnceUsed() = runBlocking<Unit> {
        val sent = gzip(GUIDE)
        val size = sent.size
        server.enqueue(MockResponse.Builder().addHeader("Content-Encoding", "gzip").addHeader("ETag", "\"v1\"").body(sent).build())

        reader.download(server.url("/guide.xml").toString()) { guide ->
            assertEquals(listOf(size), files().map { it.length() })
            assertEquals("\"v1\"", guide.validators.etag)
            repeat(2) { assertEquals(2, guide.read({}, {}).programmes, "read as often as needed") }
        }

        assertEquals("gzip", server.takeRequest().headers["Accept-Encoding"])
        assertEquals(emptyList(), files())
        server.enqueue(MockResponse.Builder().body(GUIDE).build())
        assertFailsWith<IllegalStateException> { reader.download(server.url("/guide.xml").toString()) { error("not used") } }
        assertEquals(emptyList(), files())
    }

    /** The connection is given back before the guide is read. */
    @Test
    fun whatDownloadsTheGuideEndsBeforeItIsUsed() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().body(GUIDE).build())
        val steps = mutableListOf<String>()

        reader.download(server.url("/guide.xml").toString(), online = { ask -> steps += "asks"; ask(); steps += "asked" }) { steps += "used" }

        assertEquals(listOf("asks", "asked", "used"), steps)
    }

    @Test
    fun aGuideTheStorageHasNoRoomForIsNotKept() = runBlocking<Unit> {
        fun with(room: Long) = XmltvReader(net, Path(spoolDir.path), freeSpace = { M3uReader.SPACE_MARGIN + room })
        suspend fun XmltvReader.refuse() = assertFailsWith<XmltvException.NoSpace> { read(server.url("/guide.xml").toString(), {}, {}) }

        with(room = 0).refuse()
        assertEquals(0, server.requestCount, "nothing is asked for")

        // An archive, its length told, then not; then a guide to be compressed.
        val room = gzip(GUIDE).size
        server.enqueue(MockResponse.Builder().body(gzip(GUIDE)).build())
        with(room - 1).refuse()
        server.enqueue(MockResponse.Builder().chunkedBody(gzip(GUIDE), 100).build())
        with(room - 1).refuse()
        server.enqueue(MockResponse.Builder().body(GUIDE).build())
        with(room = 100).refuse()
        assertEquals(emptyList(), files())

        server.enqueue(MockResponse.Builder().chunkedBody(gzip(GUIDE), 100).build())
        assertEquals(2, with(room).read(server.url("/guide.xml").toString(), {}, {})!!.programmes)
    }

    /** Its server does not compress it: a small storage may not have several times the room. */
    @Test
    fun aGuideSentAsItIsIsCompressedWhereRoomIsShort() = runBlocking<Unit> {
        val long = guideOf(5_000)
        server.enqueue(MockResponse.Builder().body(long).build())
        val roomy = XmltvReader(net, Path(spoolDir.path), freeSpace = { M3uReader.SPACE_MARGIN + long.length / 5 })

        val read = roomy.download(server.url("/guide.xml").toString()) { guide ->
            assertTrue(files().single().length() < long.length / 5, "${files().single().length()} of ${long.length}")
            guide.read({}, {})
        }

        assertEquals(5_000, read!!.programmes)
        server.enqueue(MockResponse.Builder().body(long).build())
        XmltvReader(net, Path(spoolDir.path), freeSpace = { Long.MAX_VALUE }).download(server.url("/guide.xml").toString()) {
            assertEquals(long.length.toLong(), files().single().length(), "there is room for it")
        }
    }

    /** What is long in it: the network waits elsewhere. */
    @Test
    fun theGuideIsReadWhereItIsToldTo() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().body(GUIDE).build())
        val threads = mutableSetOf<String>()
        Executors.newSingleThreadExecutor { Thread(it, "behind") }.asCoroutineDispatcher().use { behind ->
            val note = { threads += Thread.currentThread().name.substringBefore(" @") }
            XmltvReader(net, Path(spoolDir.path), behind).read(server.url("/guide.xml").toString(), onChannel = { note() }, onProgramme = { note() })
        }

        assertEquals(setOf("behind"), threads)
    }

    @Test
    fun aServerErrorFailsWithItsStatus() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().code(500).body("<tv></tv>").build())

        assertEquals(500, assertFailsWith<NetException.HttpStatus> { readAll("/guide.xml") }.code)
    }

    /**
     * A panel sends its guide from another server: a guide asks with no header of its own, so the redirect is followed, as
     * that of a list without any. The query of the address asked, which may carry the account, never goes there.
     */
    @Test
    fun aGuideRedirectedToAnotherServerIsReadThereWithoutTheQueryOfTheAddressAsked() = runBlocking<Unit> {
        MockWebServer().use { other ->
            other.enqueue(MockResponse.Builder().body(GUIDE).build())
            other.start()
            server.enqueue(MockResponse.Builder().code(302).addHeader("Location", other.url("/epg.xml").toString()).build())

            val items = mutableListOf<Any>()
            reader.read(server.url("/xmltv.php?username=fictive-user&password=fictive-pass").toString(), { items += it }, { items += it })

            assertTrue(items.isNotEmpty())
            val asked = other.takeRequest()
            assertEquals("/epg.xml", asked.url.encodedPath)
            assertEquals(null, asked.url.encodedQuery)
        }
    }

    // ~80 MB of programmes generated while sent: nothing of them may stay in the heap.
    @Test
    fun eightyMegabytesOfProgrammesHoldInABoundedHeap() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().body(syntheticGuide(PROGRAMMES)).build())
        val before = usedHeap()
        var count = 0
        var grown = 0L

        reader.read(server.url("/guide.xml").toString(), onChannel = {}, onProgramme = {
            count++
            if (count == PROGRAMMES) grown = usedHeap() - before
        })

        assertEquals(PROGRAMMES, count)
        assertTrue(grown < HEAP_BUDGET, "heap grew by ${grown / MIB} MiB for a guide of ~${GUIDE_BYTES / MIB} MiB")
    }

    private fun guideOf(programmes: Int) = (0 until programmes).joinToString("", "<tv>", "</tv>") { programme(it) }

    private fun gzip(text: String): Buffer {
        val bytes = java.io.ByteArrayOutputStream()
        GZIPOutputStream(bytes).use { it.write(text.encodeToByteArray()) }
        return Buffer().write(bytes.toByteArray())
    }

    // Generated while sent, never held whole: the test's own heap stays out of the measure.
    private fun syntheticGuide(programmes: Int) = object : MockResponseBody {
        private val head = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<tv>\n"
        private val tail = "</tv>\n"

        override val contentLength =
            head.length + tail.length + (0 until programmes).sumOf { programme(it).length.toLong() }

        override fun writeTo(sink: BufferedSink) {
            sink.writeUtf8(head)
            for (i in 0 until programmes) sink.writeUtf8(programme(i))
            sink.writeUtf8(tail)
        }
    }

    private fun usedHeap(): Long {
        val runtime = Runtime.getRuntime()
        repeat(3) {
            System.gc()
            Thread.sleep(50)
        }
        return runtime.totalMemory() - runtime.freeMemory()
    }

    private companion object {
        const val MIB = 1024L * 1024
        const val PROGRAMMES = 100_000
        const val GUIDE_BYTES = PROGRAMMES * 800L
        const val HEAP_BUDGET = 32 * MIB
        private val PADDING = "p".repeat(560)

        fun programme(i: Int) =
            "<programme start=\"20261212${(i % 24).toString().padStart(2, '0')}0000 +0100\" stop=\"20261212235900 +0100\" " +
                "channel=\"fictive.${i % 1000}\">\n  <title lang=\"fr\">Fictive $i</title>\n" +
                "  <desc lang=\"fr\">$PADDING</desc>\n  <category lang=\"en\">News</category>\n</programme>\n"

        val GUIDE = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tv>
              <channel id="one.fictive"><display-name lang="fr">Une</display-name></channel>
              <channel id="two.fictive"><display-name lang="fr">Deux</display-name><icon src="http://logo.invalid/2.png"/></channel>
              ${programme(1)}
              ${programme(2)}
            </tv>
        """.trimIndent()
    }
}
