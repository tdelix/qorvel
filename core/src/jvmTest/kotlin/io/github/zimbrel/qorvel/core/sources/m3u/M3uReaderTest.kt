package io.github.zimbrel.qorvel.core.sources.m3u

import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetConfig
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.net.Validators
import io.github.zimbrel.qorvel.core.sources.Catchup
import io.github.zimbrel.qorvel.core.sources.CatchupMode
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.StreamRef
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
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
import java.util.zip.GZIPOutputStream
import kotlin.coroutines.CoroutineContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

// Real sockets (MockWebServer) and a real temporary directory: these tests run in real time.
class M3uReaderTest {

    private val server = MockWebServer()
    private val spoolDir: File = Files.createTempDirectory("m3u-reader-test").toFile()
    private val net = NetClient(OkHttpClient(), NetConfig(appVersion = "1.0"), Dispatchers.IO)
    private val reader = M3uReader(net, Path(spoolDir.path), Dispatchers.IO)

    @BeforeTest
    fun startServer() = server.start()

    @AfterTest
    fun cleanUp() {
        server.close()
        net.close()
        spoolDir.deleteRecursively()
    }

    private fun secrets(path: String = "/get.m3u") = SourceSecrets.M3u(server.url(path).toString())

    private fun serve(text: String) = server.enqueue(MockResponse.Builder().body(text).build())

    @Test
    fun channelsAreKeyedAfterR50() = runBlocking<Unit> {
        serve(LIST)

        val channels = reader.channels(secrets()).toList()

        val fingerprint = { name: String -> M3uKey.fingerprint(name, "News") }
        assertEquals(
            listOf("t:one.fr", "t:two.fr|n:${fingerprint("Two HD")}", "t:two.fr|n:${fingerprint("Two SD")}", "n:${fingerprint("Bare")}"),
            channels.map { it.key },
        )
        assertEquals(StreamRef.Address("http://example.invalid/live/fictive-user/fictive-secret/1.ts"), channels[0].stream)
    }

    @Test
    fun theReversedListGivesTheSameKeys() = runBlocking<Unit> {
        serve(LIST)
        serve(reversed(LIST))

        val forward = reader.channels(secrets()).toList().associate { it.name to it.key }
        val backward = reader.channels(secrets()).toList().associate { it.name to it.key }

        assertEquals(forward, backward)
        assertEquals(4, forward.size)
    }

    @Test
    fun aGzFileGivesTheSameChannels() = runBlocking<Unit> {
        serve(LIST)
        server.enqueue(MockResponse.Builder().body(gzip(LIST)).build())

        val plain = reader.channels(secrets()).toList()
        val gz = reader.channels(secrets("/get.m3u.gz")).toList()

        assertEquals(plain, gz)
    }

    /** As `gzip` makes it from a file, with its name in it, then as some panels join several. */
    @Test
    fun aGzFileThatNamesItsContentOrHasSeveralPartsGivesTheSameChannels() = runBlocking<Unit> {
        val named = gzip(LIST).readByteArray().let { it.copyOf(3) + 8 + it.copyOfRange(4, 10) + "get.m3u".encodeToByteArray() + 0 + it.copyOfRange(10, it.size) }
        val parts = LIST.chunked(LIST.length / 2 + 1).map { gzip(it).readByteArray() }.reduce(ByteArray::plus)
        listOf(named, parts).forEach { bytes ->
            server.enqueue(MockResponse.Builder().body(Buffer().write(bytes)).build())

            assertEquals(4, reader.channels(secrets("/get.m3u.gz")).toList().size)
        }
    }

    /** Its address does not always say it. */
    @Test
    fun aListThatIsAnArchiveIsReadWhateverItsAddress() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().body(gzip(LIST)).build())

        assertEquals(4, reader.channels(secrets()).toList().size)
    }

    @Test
    fun headerGuidesAreHandedToTheCaller() = runBlocking<Unit> {
        serve("#EXTM3U url-tvg=\"http://g.invalid/1.xml,http://g.invalid/2.xml\" x-tvg-url=\"http://g.invalid/1.xml\"\n" + LIST)
        var guides: List<String>? = null

        reader.channels(secrets(), Validators.NONE) { guides = (it as M3uAnswer.Whole).guideUrls }.collect()

        assertEquals(listOf("http://g.invalid/1.xml", "http://g.invalid/2.xml"), guides)
    }

    @Test
    fun theSpoolFileIsDeletedAfterAFullRead() = runBlocking<Unit> {
        serve(LIST)

        reader.channels(secrets()).collect()

        assertSpoolEmpty()
    }

    @Test
    fun theSpoolFileIsDeletedAfterAnHttpError() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().code(500).build())

        assertFailsWith<NetException.HttpStatus> { reader.channels(secrets()).collect() }

        assertSpoolEmpty()
    }

    @Test
    fun theSpoolFileIsDeletedWhenTheCollectorStopsEarly() = runBlocking<Unit> {
        // Longer than the buffer of flowOn (64): the producer is cancelled in the middle of the list.
        server.enqueue(MockResponse.Builder().body(syntheticList(1_000)).build())

        assertEquals(1, reader.channels(secrets()).take(1).toList().size)

        assertSpoolEmpty()
    }

    @Test
    fun aListLargerThanTheSpoolCapIsAbandonedAndDeleted() = runBlocking<Unit> {
        serve(LIST + "#EXTINF:-1,Fictive filler\nhttp://example.invalid/" + "x".repeat(4096) + ".ts\n")
        val capped = M3uReader(net, Path(spoolDir.path), Dispatchers.IO, maxSpoolBytes = 1024)

        val failure = assertFailsWith<M3uException.ListTooLarge> { capped.channels(secrets()).collect() }

        assertSpoolEmpty()
        assertTrue("example.invalid" !in failure.toString(), "quotes the list: $failure")
        assertEquals(null, failure.cause)
    }

    @Test
    fun aSmallArchiveOfAListLargerThanTheCapIsAbandoned() = runBlocking<Unit> {
        val sent = gzip(LIST + "#EXTINF:-1,Fictive filler\nhttp://example.invalid/" + "x".repeat(4096) + ".ts\n")
        assertTrue(sent.size < 1024)
        server.enqueue(MockResponse.Builder().body(sent).build())
        val capped = M3uReader(net, Path(spoolDir.path), Dispatchers.IO, maxSpoolBytes = 1024)

        assertFailsWith<M3uException.ListTooLarge> { capped.channels(secrets()).collect() }

        assertSpoolEmpty()
    }

    @Test
    fun aDamagedArchiveNeverGivesAShorterList() = runBlocking<Unit> {
        val whole = gzip(LIST).readByteArray()
        listOf(whole.copyOf(whole.size - 12), whole.copyOf().also { it[2] = 0 }).forEach { bytes ->
            server.enqueue(MockResponse.Builder().body(Buffer().write(bytes)).build())
            val emitted = mutableListOf<ReadChannel>()

            assertFailsWith<M3uException.Unreadable> { reader.channels(secrets("/get.m3u.gz")).collect { emitted += it } }

            assertEquals(emptyList(), emitted)
        }
        assertSpoolEmpty()
    }

    /** The device may empty the cache of an app at any time: before the first reading, then before the second. */
    @Test
    fun aListWhoseFileIsGoneBeforeItIsReadFailsAsAList() = runBlocking<Unit> {
        fun deleteFiles() = spoolDir.listFiles().orEmpty().forEach { it.delete() }
        repeat(2) { serve(LIST) }

        assertFailsWith<M3uException> {
            reader.channels(secrets(), Validators.NONE, online = { ask -> ask(); deleteFiles() }) {}.collect()
        }
        assertFailsWith<M3uException> {
            reader.channels(secrets(), Validators.NONE) { deleteFiles() }.collect()
        }
    }

    @Test
    fun aSpoolFolderNotThereYetIsCreatedThenMeasured() = runBlocking<Unit> {
        serve(LIST)

        assertEquals(4, M3uReader(net, Path(spoolDir.path, "new"), Dispatchers.IO).channels(secrets()).toList().size)
    }

    @Test
    fun withoutRoomOverTheMarginTheListIsNotEvenAsked() = runBlocking<Unit> {
        val full = M3uReader(net, Path(spoolDir.path), Dispatchers.IO, freeSpace = { M3uReader.SPACE_MARGIN })

        assertFailsWith<M3uException.NoSpace> { full.channels(secrets()).collect() }

        assertEquals(0, server.requestCount)
    }

    @Test
    fun aListLargerThanTheRoomLeftIsAbandonedAndDeleted() = runBlocking<Unit> {
        serve(LIST)
        val short = M3uReader(net, Path(spoolDir.path), Dispatchers.IO, freeSpace = { M3uReader.SPACE_MARGIN + 100 })

        assertFailsWith<M3uException.NoSpace> { short.channels(secrets()).collect() }

        assertSpoolEmpty()
    }

    @Test
    fun theSpoolCapIsFiveHundredTwelveMebibytes() {
        assertEquals(512L * 1024 * 1024, M3uReader.MAX_SPOOL_BYTES)
    }

    @Test
    fun aListCutMidBodyFailsAndNeverGivesAShorterList() = runBlocking<Unit> {
        // Three of the four entries arrive, then the connection closes before the announced length.
        val sent = LIST.lines().take(6).joinToString("\n", postfix = "\n")
        server.enqueue(MockResponse.Builder().body(object : MockResponseBody {
            override val contentLength = LIST.length * 2L

            override fun writeTo(sink: BufferedSink) {
                sink.writeUtf8(sent)
                sink.flush()
            }
        }).onResponseEnd(SocketEffect.ShutdownConnection).build())
        // A lagging I/O context lets the engine close the cut body before the first read: the case
        // where the body used to read as finished, the failure kept in closedCause only.
        val laggingNet = NetClient(OkHttpClient(), NetConfig(appVersion = "1.0"), LaggingIo)
        val emitted = mutableListOf<ReadChannel>()

        laggingNet.use {
            assertFailsWith<NetException> {
                M3uReader(it, Path(spoolDir.path), Dispatchers.IO).channels(secrets()).collect { channel -> emitted += channel }
            }
        }

        assertEquals(emptyList(), emitted)
        assertSpoolEmpty()
    }

    // 100 000 entries of ~800 bytes (~80 MB) generated while sent: only the keys may stay in the heap.
    @Test
    fun aHundredThousandEntriesHoldInABoundedHeap() = runBlocking<Unit> {
        server.enqueue(MockResponse.Builder().body(syntheticList(ENTRIES)).build())
        val before = usedHeap()
        var count = 0
        var grown = 0L

        reader.channels(secrets()).collect {
            count++
            if (count == ENTRIES) grown = usedHeap() - before
        }

        assertEquals(ENTRIES, count)
        assertTrue(grown < HEAP_BUDGET, "heap grew by ${grown / MIB} MiB for a list of ~${LIST_BYTES / MIB} MiB")
    }

    // Panels redirect their lists to a CDN: a list GET without the source's own headers follows a
    // redirect to another host; with them, the refusal stays.
    @Test
    fun theListFollowsARedirectToAnotherHost() = runBlocking<Unit> {
        MockWebServer().use { cdn ->
            cdn.enqueue(MockResponse.Builder().body("#EXTINF:-1,Moved\nhttp://s/m\n").build())
            cdn.start()
            server.enqueue(redirectTo(elsewhere(cdn)))

            val channels = reader.channels(secrets()).toList()

            assertEquals(listOf("Moved"), channels.map { it.name })
            assertEquals(1, cdn.requestCount)
        }
        assertSpoolEmpty()
    }

    @Test
    fun theListWithItsOwnHeadersRefusesARedirectToAnotherHost() = runBlocking<Unit> {
        val withHeaders = M3uReader(net, Path(spoolDir.path), Dispatchers.IO, listHeaders = mapOf("Referer" to "http://r.invalid/"))
        MockWebServer().use { cdn ->
            cdn.start()
            server.enqueue(redirectTo(elsewhere(cdn)))

            assertFailsWith<NetException.CrossHostRedirect> { withHeaders.channels(secrets()).collect() }

            assertEquals(0, cdn.requestCount)
        }
        assertEquals("http://r.invalid/", server.takeRequest().headers["Referer"])
        assertSpoolEmpty()
    }

    @Test
    fun theListWithItsOwnUserAgentRefusesARedirectToAnotherHost() = runBlocking<Unit> {
        val withAgent = M3uReader(net, Path(spoolDir.path), Dispatchers.IO, listUserAgent = "FictiveAgent/1.0")
        MockWebServer().use { cdn ->
            cdn.start()
            server.enqueue(redirectTo(elsewhere(cdn)))

            assertFailsWith<NetException.CrossHostRedirect> { withAgent.channels(secrets()).collect() }

            assertEquals(0, cdn.requestCount)
        }
        assertEquals("FictiveAgent/1.0", server.takeRequest().headers["User-Agent"])
    }

    private fun elsewhere(other: MockWebServer) = other.url("/list.m3u").newBuilder()
        .host(if (other.hostName == "localhost") "127.0.0.1" else "localhost").build().toString()

    private fun redirectTo(location: String) = MockResponse.Builder().code(302).addHeader("Location", location).build()

    @Test
    fun categoriesComeInOrderOfFirstAppearance() = runBlocking<Unit> {
        serve("#EXTINF:-1 group-title=\"B\",1\nhttp://s/1\n#EXTINF:-1 group-title=\"A\",2\nhttp://s/2\n#EXTINF:-1 group-title=\"B\",3\nhttp://s/3\n")

        assertEquals(listOf(ReadCategory("B", "B", 0), ReadCategory("A", "A", 1)), reader.categories(secrets()))
    }

    @Test
    fun playbackUrlIsTheAddressItself() = runBlocking<Unit> {
        val address = "http://example.invalid/live/fictive-user/fictive-secret/1.ts"

        assertEquals(address, reader.playbackUrl(StreamRef.Address(address), secrets()))
        assertFailsWith<IllegalArgumentException> { reader.playbackUrl(StreamRef.ProviderId("1"), secrets()) }
        assertFailsWith<IllegalArgumentException> { reader.channels(SourceSecrets.Xtream("u", "p")).collect() }
        assertFailsWith<IllegalArgumentException> { reader.playbackUrl(StreamRef.Address(address), SourceSecrets.Xtream("u", "p")) }
    }

    @Test
    fun aReplayIsWrittenFromTheTemplateTheClockAndTheZoneOfTheDevice() = runBlocking<Unit> {
        val template = Catchup(CatchupMode.APPEND, source = "?from={utc}&now={lutc}&at={H}:{M}")
        val reader = M3uReader(net, Path(spoolDir.path), Dispatchers.IO, clock = NineOClock, deviceZone = { "Europe/Brussels" })

        assertEquals("$LIVE?from=1797276600&now=1797325200&at=20:30", reader.replayUrl(channel(template), EVENING, secrets())?.url)
        assertNull(reader.replayUrl(channel(catchup = null), EVENING, secrets()))
    }

    @Test
    fun aReplayRefusedSaysNeitherTheAddressNorTheTemplate() = runBlocking<Unit> {
        val template = Catchup(CatchupMode.APPEND, source = "?token=fictive-secret&utc={utc}")

        val failures = listOf(
            assertFailsWith<IllegalArgumentException> { reader.replayUrl(channel(template), EVENING, SourceSecrets.Xtream("u", "p")) },
            assertFailsWith<IllegalArgumentException> {
                reader.replayUrl(channel(template).copy(stream = StreamRef.ProviderId("1")), EVENING, secrets())
            },
        )

        failures.forEach { assertFalse("fictive-secret" in it.toString(), "quotes a secret") }
        assertFalse("fictive-secret" in channel(template).toString(), "quotes a secret")
    }

    private fun channel(catchup: Catchup?) = ReadChannel(key = "k", name = "One", catchup = catchup, stream = StreamRef.Address(LIVE))

    private object NineOClock : Clock {
        override fun now(): Instant = Instant.parse("2026-12-15T09:00:00Z")
    }

    private fun assertSpoolEmpty() =
        assertTrue(spoolDir.listFiles().orEmpty().isEmpty(), "spool left: ${spoolDir.listFiles()?.map { it.name }}")

    private fun reversed(list: String): String =
        list.trim().lines().chunked(2).reversed().joinToString("\n", postfix = "\n") { it.joinToString("\n") }

    private fun gzip(text: String): Buffer {
        val bytes = java.io.ByteArrayOutputStream()
        GZIPOutputStream(bytes).use { it.write(text.encodeToByteArray()) }
        return Buffer().write(bytes.toByteArray())
    }

    // Generated while sent, never held whole: the test's own heap stays out of the measure.
    private fun syntheticList(entries: Int) = object : MockResponseBody {
        private val padding = "p".repeat(640)

        private fun entry(i: Int) =
            "#EXTINF:-1 tvg-id=\"fictive.$i\" tvg-logo=\"http://logo.invalid/$padding\" group-title=\"G${i % 50}\",Fictive $i\n" +
                "http://example.invalid/live/$i.ts\n"

        override val contentLength = (0 until entries).sumOf { entry(it).length.toLong() }

        override fun writeTo(sink: BufferedSink) {
            for (i in 0 until entries) sink.writeUtf8(entry(i))
        }
    }

    // Runs every task on the I/O pool after a pause, so that the engine is always ahead of the reader.
    private object LaggingIo : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) =
            Dispatchers.IO.dispatch(context, Runnable {
                Thread.sleep(200)
                block.run()
            })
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
        const val LIVE = "http://example.invalid/live/fictive-user/fictive-secret/1.ts"
        val EVENING = ReplaySlot(Instant.parse("2026-12-14T19:30:00Z"), Instant.parse("2026-12-14T21:00:00Z"))
        const val MIB = 1024L * 1024
        const val ENTRIES = 100_000
        const val LIST_BYTES = ENTRIES * 800L
        const val HEAP_BUDGET = 32 * MIB

        // Two variants share two.fr; no two entries are identical.
        val LIST = """
            #EXTINF:-1 tvg-id="one.fr" group-title="News",One
            http://example.invalid/live/fictive-user/fictive-secret/1.ts
            #EXTINF:-1 tvg-id="two.fr" group-title="News",Two HD
            http://example.invalid/live/fictive-user/fictive-secret/2.ts
            #EXTINF:-1 tvg-id="two.fr" group-title="News",Two SD
            http://example.invalid/live/fictive-user/fictive-secret/3.ts
            #EXTINF:-1 group-title="News",Bare
            http://example.invalid/live/fictive-user/fictive-secret/4.ts
        """.trimIndent() + "\n"
    }
}
