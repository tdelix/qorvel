package io.github.zimbrel.qorvel.tv.player.media3

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.test.utils.robolectric.RobolectricUtil
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.StreamGate
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.Headers.Companion.headersOf
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * What a channel over HLS opens with, as a panel that allows one connection sees it: one connection for its lists and its first segment,
 * closed right after them, and nothing beside it. In real time.
 */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class OneConnectionOpeningTest {
    private class Asked(val path: String, val atMs: Long)

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val okHttp = OkHttpClient()
    private val realPace = RealPacePlayers()
    private val gate = StreamGate()
    private val engine = Media3PlaybackEngine(context, okHttp, "QorveL-test/0", gate = gate, playerFactory = { realPace.create(it) })
    private val asked = CopyOnWriteArrayList<Asked>()
    private var answer: (path: String, response: MockResponse) -> MockResponse = { _, response -> response }

    /** The same stream under as many channels as wanted, the first part of the path. */
    private val streams = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                asked += Asked(path, now())
                return answer(path, TestStreams.inParts("/" + path.substringAfter('/').substringAfter('/'), null))
            }
        }
        start(InetAddress.getLoopbackAddress(), 0)
    }
    private val connections = WatchedConnections(streams.port)
    private val toClose = mutableListOf<AutoCloseable>(connections, streams)

    @After
    fun tearDown() {
        if (!isReleased) engine.release()
        realPace.close()
        toClose.forEach { it.close() }
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
    }

    private var isReleased = false

    private fun open(channel: Int, url: (path: String) -> String = connections::url) {
        engine.prepare(PlaybackItem(url("/c$channel${TestStreams.hlsMuxed.path}"), isOpening = true))
        engine.play()
    }

    private fun askedOf(channel: Int) = asked.filter { it.path.startsWith("/c$channel/") }

    private fun hasSegment(channel: Int) = askedOf(channel).any { it.path.endsWith(".ts") }

    private fun runUntil(limitMs: Long = TIMEOUT_MS, done: () -> Boolean) = RobolectricUtil.runMainLooperUntil(limitMs) { done() }

    private fun runFor(ms: Long) {
        val until = now() + ms
        runUntil { now() >= until }
    }

    /** The first list of channel 2 read and its next request held back, its opening coming too soon after that of channel 1. */
    private fun leaveARequestWaiting(url: (path: String) -> String = connections::url) {
        open(1, url)
        runUntil { hasSegment(1) }
        open(2, url)
        runUntil { askedOf(2).size == 1 }
        runFor(WHILE_IT_WAITS_MS)
        assertEquals("the next one waits", 1, askedOf(2).size)
    }

    /** What waits to be asked keeps no connection: closed as the channel is left, it would be just before the one of the next channel opens. */
    @Test
    fun aRequestThatWaitsKeepsNoConnection() {
        leaveARequestWaiting()
        assertEquals("open", 0, connections.openNow())
    }

    @Test
    fun aPanelSlowToSeeAConnectionClosedRefusesNothingToAFastZap() {
        val panel = LaggingPanel(streams.port, lagMs = 150).also(toClose::add)
        leaveARequestWaiting(panel::url)
        runFor(WHILE_IT_WAITS_MS)
        open(3, panel::url)
        runUntil { hasSegment(3) || engine.state.value is PlaybackState.Failed }
        assertFalse("refused: ${panel.refused}", true in panel.refused)
        assertTrue(hasSegment(3))
    }

    @Test
    fun aPanelSlowToSeeAConnectionClosedRefusesNothing() {
        // What is loaded only once, of the player and of the test, is not what is timed.
        open(1)
        runUntil { hasSegment(1) }
        engine.stop()
        for (lagMs in listOf(50L, 100L, 200L)) {
            asked.clear()
            val panel = LaggingPanel(streams.port, lagMs).also(toClose::add)
            open(1, panel::url)
            runUntil { hasSegment(1) || engine.state.value is PlaybackState.Failed }
            assertEquals("connections, refused or not, with $lagMs ms", listOf(false), panel.refused.toList())
            val times = askedOf(1).map { it.atMs }
            assertTrue("neither waited, with $lagMs ms: $times", times[2] - times[0] < 2 * SPACING_MS - JITTER_MS)
            engine.stop()
            // The next panel is another server: nothing is spaced from this one.
        }
    }

    @Test
    fun aServerThatSaysItClosesIsAskedAtTheUsualPace() = asksAtTheUsualPace { it.newBuilder().addHeader("Connection", "close").build() }

    /** The app learns of it as it asks for the next one: that one is not sent on another connection right away. */
    @Test
    fun aServerThatClosesWithoutAWordIsAskedAtTheUsualPace() = asksAtTheUsualPace { it.newBuilder().onResponseEnd(SocketEffect.ShutdownConnection).build() }

    private fun asksAtTheUsualPace(closing: (MockResponse) -> MockResponse) {
        answer = { _, response -> closing(response) }
        val panel = LaggingPanel(streams.port, lagMs = 100).also(toClose::add)
        open(1, panel::url)
        runUntil { hasSegment(1) || engine.state.value is PlaybackState.Failed }
        assertEquals("a connection each, none refused", listOf(false, false, false), panel.refused.toList())
        askedOf(1).map { it.atMs }.zipWithNext { one, next -> assertTrue("${next - one} ms", next - one >= SPACING_MS - JITTER_MS) }
    }

    /** The connection to the panel is closed before the one to the server of its streams opens; that one is then the one kept. */
    @Test
    fun aRedirectionLeavesNoConnectionToThePanel() {
        val panel = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) =
                    MockResponse(code = 302, headers = headersOf("Location", connections.url(request.url.encodedPath)), body = "moved")
            }
            start(InetAddress.getLoopbackAddress(), 0)
        }
        val panelConnections = WatchedConnections(panel.port)
        toClose += listOf(panelConnections, panel)
        val beside = CopyOnWriteArrayList<Int>()
        answer = { _, response ->
            // What a closed connection takes to be seen closed.
            Thread.sleep(JITTER_MS)
            beside += panelConnections.openNow()
            response
        }
        open(1, panelConnections::url)
        runUntil { hasSegment(1) }
        runUntil { beside.size >= 3 }
        assertEquals("open to the panel as each is asked for", listOf(0, 0, 0), beside.take(3))
        assertEquals("to the panel", 1, panelConnections.openedSoFar())
        assertEquals("to the server of the streams", 1, connections.openedSoFar())
    }

    /** The segments are on [server], where the list of a quality names them, without a redirection. */
    private fun putTheSegmentsOn(server: WatchedConnections) {
        answer = { path, response ->
            if (!path.endsWith("/video/index.m3u8")) response
            else {
                val directory = path.substringBeforeLast('/')
                val list = Buffer().also { checkNotNull(response.body).writeTo(it) }.readUtf8()
                response.newBuilder().body(list.replace(Regex("(?m)^segment")) { server.url("$directory/segment") }).build()
            }
        }
    }

    /** The first request to a server follows nothing there: it starts at once, on a connection of its own, the one before being closed. */
    @Test
    fun aSegmentOnAnotherServerWaitsForNothing() {
        open(1)
        runUntil { hasSegment(1) }
        engine.stop()
        runFor(BETWEEN_OPENINGS_MS)
        val segments = WatchedConnections(streams.port).also(toClose::add)
        putTheSegmentsOn(segments)
        val beside = CopyOnWriteArrayList<Int>()
        val rewritten = answer
        answer = { path, response ->
            if (path.endsWith(".ts")) {
                // What a closed connection takes to be seen closed.
                Thread.sleep(JITTER_MS)
                beside += connections.openNow()
            }
            rewritten(path, response)
        }
        open(2)
        runUntil { hasSegment(2) && beside.isNotEmpty() }
        val (_, quality, segment) = askedOf(2)
        assertTrue("${segment.atMs - quality.atMs} ms", segment.atMs - quality.atMs < SPACING_MS)
        assertEquals("open to the server of the lists", 0, beside.first())
        assertEquals("to the server of the segments", 1, segments.openedSoFar())
    }

    @Test
    fun theConnectionIsClosedOnceTheChannelIsOpen() {
        open(1)
        runUntil { askedOf(1).size >= 4 }
        assertEquals("the second segment has its own", 2, connections.openedSoFar())
        assertTrue("open at once", connections.most() <= 1)
        engine.stop()
        runUntil(SOON_MS) { connections.openNow() == 0 }
    }

    @Test
    fun aStopLeavesNothingToAsk() {
        leaveARequestWaiting()
        engine.stop()
        // The test player takes its messages as this thread runs, the one that stops it too: nothing waits here before it, nor until what is
        // held back is asked.
        runFor(JITTER_MS)
        gate.awaitClosed()
        runFor(SPACING_MS)
        assertEquals("asked for nothing more", 1, askedOf(2).size)
        assertEquals("open", 0, connections.openNow())
    }

    /** As the app goes behind another one. */
    @Test
    fun aReleaseLeavesNoConnection() {
        leaveARequestWaiting()
        engine.release()
        isReleased = true
        gate.awaitClosed()
        runUntil(SOON_MS) { connections.openNow() == 0 }
    }

    @Test
    fun aZapOpensNothingBesideTheChannelLeft() {
        leaveARequestWaiting()
        val opened = connections.openedSoFar()
        open(3)
        runUntil { hasSegment(3) }
        assertTrue("another connection", connections.openedSoFar() > opened)
        assertEquals("open at once", 1, connections.most())
        assertEquals("asked of the one left", 1, askedOf(2).size)
    }

    /** A list that cannot be read: the item fails between two requests. */
    @Test
    fun aFailureClosesTheConnectionKept() {
        answer = { _, _ -> MockResponse(body = "#EXTM3U\n#EXT-X-TARGETDURATION:none\n") }
        open(1)
        runUntil { engine.state.value is PlaybackState.Failed }
        runUntil(SOON_MS) { connections.openNow() == 0 }
        gate.awaitClosed()
        assertFalse(hasSegment(1))
    }

    private companion object {
        fun now() = System.nanoTime() / 1_000_000

        const val TIMEOUT_MS = 20_000L
        const val SPACING_MS = 250L

        /** Longer than an opening keeps the next one from going as fast. */
        const val BETWEEN_OPENINGS_MS = 1_600L

        /** What a request, or the closing of a connection, may lose on its way. */
        const val JITTER_MS = 60L

        /** Enough for a list to be read, and less than the next request waits. */
        const val WHILE_IT_WAITS_MS = 100L

        /** Less than a connection nobody closes stays in its pool. */
        const val SOON_MS = 500L
    }
}

/** A relay to the server on [port] that allows one connection, and counts one as open for [lagMs] after it closed: any other gets a 403. */
private class LaggingPanel(private val port: Int, private val lagMs: Long) : AutoCloseable {
    private val loopback = InetAddress.getByName("127.0.0.1")
    private val server = ServerSocket(0, 50, loopback)
    private val threads = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
    private val lock = Any()
    private var open = 0
    private var freeAt = Long.MIN_VALUE

    /** Whether each connection was refused, in their order. */
    val refused = CopyOnWriteArrayList<Boolean>()

    init {
        threads.execute {
            while (true) {
                val client = runCatching { server.accept() }.getOrNull() ?: break
                threads.execute { serve(client) }
            }
        }
    }

    fun url(path: String) = "http://127.0.0.1:${server.localPort}$path"

    private fun now() = System.nanoTime() / 1_000_000

    private fun serve(client: Socket) {
        val isRefused = synchronized(lock) {
            (open > 0 || now() < freeAt).also { refused += it; if (!it) open++ }
        }
        if (isRefused) {
            runCatching {
                client.getInputStream().read(ByteArray(BUFFER_SIZE))
                client.getOutputStream().write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            }
            client.close()
            return
        }
        val upstream = Socket(loopback, port)
        val closed = AtomicBoolean()
        fun closeBoth() {
            if (!closed.compareAndSet(false, true)) return
            synchronized(lock) {
                open--
                freeAt = now() + lagMs
            }
            client.close()
            upstream.close()
        }
        threads.execute {
            copy(upstream.getInputStream(), client.getOutputStream())
            closeBoth()
        }
        copy(client.getInputStream(), upstream.getOutputStream())
        closeBoth()
    }

    private fun copy(from: InputStream, to: OutputStream) {
        val buffer = ByteArray(BUFFER_SIZE)
        // Either side gone ends it.
        runCatching {
            while (true) {
                val read = from.read(buffer)
                if (read < 0) break
                to.write(buffer, 0, read)
                to.flush()
            }
        }
    }

    override fun close() {
        server.close()
        threads.shutdownNow()
    }

    private companion object {
        const val BUFFER_SIZE = 16 * 1024
    }
}
