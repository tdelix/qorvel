package io.github.zimbrel.qorvel.core.sources.xmltv

import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetConfig
import io.github.zimbrel.qorvel.core.net.NetException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import okio.Buffer
import okio.BufferedSink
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
    private val reader = XmltvReader(net)

    @BeforeTest
    fun startServer() = server.start()

    @AfterTest
    fun cleanUp() {
        server.close()
        net.close()
    }

    private suspend fun readAll(path: String): Pair<List<Any>, XmltvReadSummary> {
        val items = mutableListOf<Any>()
        val summary = reader.read(server.url(path).toString(), { items += it }, { items += it })!!.value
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
    }

    /** As `gzip` makes it from a file, then as some panels join several: neither says so in its address. */
    @Test
    fun anArchiveThatNamesItsFileOrHasSeveralPartsIsRead() = runBlocking<Unit> {
        val named = gzip(GUIDE).readByteArray().let { it.copyOf(3) + 8 + it.copyOfRange(4, 10) + "guide.xml".encodeToByteArray() + 0 + it.copyOfRange(10, it.size) }
        val parts = GUIDE.chunked(GUIDE.length / 2 + 1).map { gzip(it).readByteArray() }.reduce(ByteArray::plus)
        listOf(named, parts).forEach { bytes ->
            server.enqueue(MockResponse.Builder().body(Buffer().write(bytes)).build())
            assertEquals(XmltvReadSummary(channels = 2, programmes = 2, skipped = 0), readAll("/guide.xml.gz").second)
        }
    }

    /** What is long in it: the network waits elsewhere. */
    @Test
    fun theGuideIsReadWhereItIsToldTo() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().body(GUIDE).build())
        val threads = mutableSetOf<String>()
        Executors.newSingleThreadExecutor { Thread(it, "behind") }.asCoroutineDispatcher().use { behind ->
            val note = { threads += Thread.currentThread().name.substringBefore(" @") }
            XmltvReader(net, behind).read(server.url("/guide.xml").toString(), onChannel = { note() }, onProgramme = { note() })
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
