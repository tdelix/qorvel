package io.github.zimbrel.qorvel.tv.player.timeshift

import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.StreamGate
import io.github.zimbrel.qorvel.tv.player.media3.WatchedConnections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okio.Buffer
import okio.BufferedSink
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

/**
 * The recorder is the one reader of the network while the pause buffer is on: one connection, closed before any other opens, spaced
 * and never asked again after a status, and gone with the scope of whoever runs it.
 */
class StreamRecorderTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val server = MockWebServer()
    private lateinit var watched: WatchedConnections
    private val http = OkHttpClient()
    private val gate = StreamGate()
    private val time = TestTimeSource()
    private val pauses: MutableList<Duration> = Collections.synchronizedList(mutableListOf())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Answers open at once, and the most there ever were. */
    private val openAnswers = AtomicInteger()

    private val red get() = TestStreamBytes.get(TestStreams.ts[0].path)

    @Before
    fun setUp() {
        server.start()
        watched = WatchedConnections(server.port)
    }

    @After
    fun tearDown() {
        scope.cancel()
        watched.close()
        server.close()
        http.dispatcher.executorService.shutdown()
        http.connectionPool.evictAll()
    }

    private fun ring(name: String = "ring") = SegmentRing(File(tmp.root, name), 2.hours)

    private fun recorder(
        ring: SegmentRing,
        maxPixels: Long? = null,
        okHttp: OkHttpClient = http,
        pause: suspend (Duration) -> Unit = { pauses += it; time += it },
    ) = StreamRecorder(
        okHttp = okHttp,
        gate = gate,
        ring = ring,
        maxPixels = maxPixels,
        dispatcher = Dispatchers.IO,
        defaultUserAgent = "test",
        timeSource = time,
        pause = pause,
    )

    private fun item(path: String) = PlaybackItem(watched.url(path))

    private fun StreamRecorder.start(path: String, ticket: Long = gate.ticket()): Deferred<RecordingEnd> =
        scope.async { record(item(path), ticket) }

    private fun serve(answer: (RecordedRequest, Int) -> MockResponse) {
        val count = AtomicInteger()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = answer(request, count.getAndIncrement())
        }
    }

    /** [bytes] over and over, a little at a time, as a live stream comes, until the client goes. */
    private fun endless(bytes: ByteArray) = MockResponse.Builder().body(Counted { sink ->
        while (true) {
            bytes.asList().chunked(CHUNK).forEach { chunk ->
                sink.write(chunk.toByteArray())
                sink.flush()
                Thread.sleep(1)
            }
        }
    }).build()

    /** [bytes], then nothing more, the connection held open until the client goes or [SILENCE_MS] pass. */
    private fun silentAfter(bytes: ByteArray) = MockResponse.Builder().body(Counted { sink ->
        sink.write(bytes)
        sink.flush()
        Thread.sleep(SILENCE_MS)
    }).build()

    /** [bytes], then the server closes the connection. */
    private fun cut(bytes: ByteArray) = MockResponse.Builder().body(Counted { sink -> sink.write(bytes); sink.flush() })
        .onResponseEnd(SocketEffect.CloseSocket()).build()

    private inner class Counted(private val write: (BufferedSink) -> Unit) : MockResponseBody {
        override val contentLength = -1L

        override fun writeTo(sink: BufferedSink) {
            openAnswers.incrementAndGet()
            try {
                write(sink)
            } catch (_: IOException) {
                // The client went.
            } finally {
                openAnswers.decrementAndGet()
            }
        }
    }

    private fun waitUntil(what: String, condition: () -> Boolean) {
        val until = System.nanoTime() + LONGEST_WAIT.inWholeNanoseconds
        while (!condition()) {
            if (System.nanoTime() >= until) throw AssertionError("never: $what")
            Thread.sleep(POLL_MS)
        }
    }

    private fun SegmentRing.recorded(): ByteArray = segments.fold(ByteArray(0)) { all, segment -> all + segment.file.readBytes() }

    @Test
    fun aLiveTsStreamIsWrittenOnWithNobodyReadingOverOneConnection() {
        serve { _, _ -> endless(red) }
        val ring = ring()

        recorder(ring).start(TS_PATH)
        waitUntil("three segments") { ring.segments.size >= 3 }

        assertTrue(ring.segments.all { it.duration >= 2.seconds })
        val recorded = ring.recorded()
        val served = generateSequence { red }.take(recorded.size / red.size + 1).reduce { all, next -> all + next }
        assertTrue(recorded.contentEquals(served.copyOf(recorded.size)))
        val before = ring.duration
        waitUntil("more of the stream") { ring.duration > before }
        assertEquals(1, server.requestCount)
        assertEquals(1, watched.openedSoFar())
    }

    @Test
    fun aRecorderOfTheNextChannelOpensOnlyOnceTheFirstIsGone() {
        serve { _, _ -> endless(red) }
        val first = ring("first")
        val second = ring("second")
        val firstRun = recorder(first).start(TS_PATH)
        waitUntil("the first stream") { first.segments.isNotEmpty() }

        val zapped = recorder(second).start(TS_PATH)
        Thread.sleep(SETTLE_MS)
        assertEquals(1, server.requestCount)
        assertTrue(second.segments.isEmpty())
        firstRun.cancel()
        waitUntil("the second stream") { second.segments.isNotEmpty() }

        assertTrue(zapped.isActive)
        assertEquals(2, server.requestCount)
        // As the provider counts them: the server itself only sees the first go at its next write, maybe after the second came.
        assertEquals(1, watched.most())
    }

    @Test
    fun aStreamGoneSilentOpensAgainOnlyOnceTheClientClosedItsConnection() {
        // The server keeps the silent connection open: only the client can close it, and must before it asks again.
        serve { _, index -> if (index == 0) silentAfter(red.copyOf(red.size / 2)) else endless(red) }
        val ring = ring()
        val impatient = http.newBuilder().readTimeout(SHORT_TIMEOUT_MS, TimeUnit.MILLISECONDS).build()

        recorder(ring, okHttp = impatient).start(TS_PATH)
        waitUntil("the stream after the silence") { server.requestCount == 2 && ring.segments.size >= 3 }

        assertEquals(2, watched.openedSoFar())
        assertEquals(1, watched.most())
    }

    @Test
    fun aPlayReplacedDuringACutDoesNotOpenAgain() = runBlocking {
        serve { _, _ -> cut(red.copyOf(red.size / 2)) }

        val end = withTimeout(LONGEST_WAIT) { recorder(ring(), pause = { gate.ticket() }).start(TS_PATH).await() }

        assertEquals(RecordingEnd.Replaced, end)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun aServerThatDropsTheConnectionIsAskedAgainOneThenTwoSecondsLaterThenGivenUp() = runBlocking {
        serve { _, _ -> MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build() }

        val end = withTimeout(LONGEST_WAIT) { recorder(ring()).start(TS_PATH).await() }

        assertEquals(RecordingEnd.Failed(null), end)
        assertEquals(listOf(1.seconds, 2.seconds), pauses.toList())
        assertEquals(3, server.requestCount)
    }

    @Test
    fun aStatusIsNeverAskedAgain() = runBlocking {
        serve { _, _ -> MockResponse.Builder().code(503).build() }

        val end = withTimeout(LONGEST_WAIT) { recorder(ring()).start(TS_PATH).await() }

        assertEquals(RecordingEnd.Failed(503), end)
        assertEquals(1, server.requestCount)
        assertTrue(pauses.isEmpty())
        val host = watched.url("/").toHttpUrl()
        assertTrue(gate.pacer.resting(host.host, host.port))
    }

    @Test
    fun theWritingGoesOnAfterACutAndTheSegmentAfterItSaysWhatWasLost() {
        serve { _, index -> if (index == 0) cut(red.copyOf(red.size / 2)) else endless(red) }
        val ring = ring()

        recorder(ring).start(TS_PATH)
        waitUntil("a segment after the cut") { ring.segments.any { it.gapBefore > Duration.ZERO } && ring.segments.size >= 3 }

        val after = ring.segments.indexOfFirst { it.gapBefore > Duration.ZERO }
        // The first segment of the new connection: the one before ends with the bytes the cut answer gave.
        assertEquals(red.size / 2L, ring.segments[after].position)
        assertEquals(1.seconds, ring.segments[after].gapBefore)
        assertTrue(ring.segments.take(after).all { it.gapBefore == Duration.ZERO })
        assertTrue(ring.segments.drop(after + 1).all { it.gapBefore == Duration.ZERO })
    }

    @Test
    fun cancellingTheScopeClosesTheConnectionAndFreesTheGate() {
        serve { _, _ -> endless(red) }
        val ring = ring()
        recorder(ring).start(TS_PATH)
        waitUntil("the stream") { ring.segments.isNotEmpty() }

        scope.cancel()

        waitUntil("the client gone") { openAnswers.get() == 0 && watched.openNow() == 0 }
        var closed = false
        thread { gate.awaitClosed(); closed = true }.join(LONGEST_WAIT.inWholeMilliseconds)
        assertTrue(closed)
    }

    @Test
    fun aTsStreamWithoutAnyClockIsNotRecorded() = runBlocking {
        serve { _, _ -> endless(NULL_PACKETS) }

        val end = withTimeout(LONGEST_WAIT) { recorder(ring()).start(TS_PATH).await() }

        assertEquals(RecordingEnd.Unsupported, end)
    }

    @Test
    fun aPlayThatANewerOneReplacedAsksNothing() = runBlocking {
        serve { _, _ -> endless(red) }
        val stale = gate.ticket()
        gate.ticket()

        val end = withTimeout(LONGEST_WAIT) { recorder(ring()).start(TS_PATH, stale).await() }

        assertEquals(RecordingEnd.Replaced, end)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun anHlsStreamWithItsSoundInItsSegmentsIsRecordedSegmentBySegment() = runBlocking {
        server.dispatcher = TestStreams.dispatcher()
        val ring = ring()

        val end = withTimeout(LONGEST_WAIT) { recorder(ring).start(TestStreams.hlsMuxed.path).await() }

        assertEquals(RecordingEnd.Ended, end)
        val directory = TestStreams.hlsMuxed.path.substringBeforeLast('/') + "/video"
        val served = (0 until TestStreams.HLS_SEGMENTS).map { TestStreamBytes.get("$directory/segment$it.ts") }
        assertEquals(served.map { it.toList() }, ring.segments.map { it.file.readBytes().toList() })
        assertEquals(List(TestStreams.HLS_SEGMENTS) { TestStreams.HLS_SEGMENT_SECONDS.seconds }, ring.segments.map { it.duration })
        assertEquals(2 + TestStreams.HLS_SEGMENTS, server.requestCount)
        // One connection per request, none kept, never two at once.
        assertEquals(2 + TestStreams.HLS_SEGMENTS, watched.openedSoFar())
        assertTrue(watched.most() <= 1)
    }

    @Test
    fun anHlsStreamWithItsSoundApartIsNotRecorded() = runBlocking {
        server.dispatcher = TestStreams.dispatcher()

        val end = withTimeout(LONGEST_WAIT) { recorder(ring()).start(TestStreams.hls[0].path).await() }

        assertEquals(RecordingEnd.Unsupported, end)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun anHlsStreamOfFragmentedMp4SegmentsIsNotRecorded() = runBlocking {
        val playlist = "#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXT-X-MAP:URI=\"init.mp4\"\n#EXTINF:2.0,\nsegment0.m4s\n#EXT-X-ENDLIST\n"
        serve { _, _ -> MockResponse.Builder().body(Buffer().writeUtf8(playlist)).build() }

        val end = withTimeout(LONGEST_WAIT) { recorder(ring()).start("/live/index.m3u8").await() }

        assertEquals(RecordingEnd.Unsupported, end)
        assertEquals(1, server.requestCount)
    }

    private companion object {
        const val TS_PATH = "/live/stream.ts"
        const val CHUNK = 4 * 1024
        const val POLL_MS = 20L
        const val SETTLE_MS = 500L
        const val SHORT_TIMEOUT_MS = 300L
        const val SILENCE_MS = 3_000L
        val LONGEST_WAIT = 20.seconds

        /** Packets of the null PID: a stream without any clock. */
        val NULL_PACKETS = ByteArray(1_000 * TestStreamBytes.PACKET_SIZE) { index ->
            when (index % TestStreamBytes.PACKET_SIZE) {
                0 -> 0x47
                1 -> 0x1F
                3 -> 0x10
                else -> 0xFF
            }.toByte()
        }
    }
}
