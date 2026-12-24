package io.github.zimbrel.qorvel.tv

import androidx.annotation.OptIn
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.media3.common.util.UnstableApi
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.tv.live.INSET_TAG
import io.github.zimbrel.qorvel.tv.live.liveEngine
import io.github.zimbrel.qorvel.tv.live.runInRealTime
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.media3.RealPacePlayers
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.MAC
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.ceil

/**
 * The time a zap between channels over HLS takes on the whole screen, and what it asks of a provider that allows one connection and
 * refuses any other, over the whole app and in real time. The figures are printed, each on a line that starts with [FIGURES]. The player
 * has no decoder here: what a device takes to show the picture is not in them. Fictive values only.
 */
@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalTestApi::class)
class PortalHlsZapTest : ProfilesAppTest() {
    private class Asked(val path: String, val atMs: Long, val connection: Int) {
        /** The channel whose stream it is of; null for any other request. */
        val channel = path.channelOfStream()
    }

    /** The next channel was asked for at [atMs], the last stream asked for being that of [left]. */
    private class Zap(val left: String?, val atMs: Long)

    private val players = RealPacePlayers()
    private val watching = CoroutineScope(Dispatchers.Default)
    private val asked = CopyOnWriteArrayList<Asked>()

    /** When the player said it plays, each time. */
    private val playing = CopyOnWriteArrayList<Long>()
    private var opened: OneConnectionProvider? = null
    private val provider get() = checkNotNull(opened)
    private var isShown = false

    @After
    fun tearDown() {
        if (isShown) close()
        watching.cancel()
        players.close()
        opened?.close()
    }

    private fun choose(isFaster: Boolean) = runBlocking { assertEquals(SettingEnd.DONE, graph.chooseFasterZaps(isFaster).await()) }

    /** The app on the first channel, on the whole screen, its provider seeing each connection closed [lagMs] late. */
    private fun watchTheFirst(isPortal: Boolean, lagMs: Long, isFaster: Boolean = true) {
        // Made here, for no request to wait for it.
        TestStreams.inParts(TestStreams.hlsMuxed.path, null)
        graph = app.start()
        if (isFaster) choose(true)
        // Every connection counts for a list. A portal is asked beside the stream too: its streams alone are counted, as they are where the
        // closing is seen late, the list itself being read just before the first of them.
        val isAllCounted = !isPortal && lagMs == 0L
        opened = OneConnectionProvider(app.server.port, lagMs) { path -> isAllCounted || path.channelOfStream() != null }
        serve()
        graph.engineIn = { context ->
            graph.liveEngine(context) { forPlayer, _, loadControl -> players.create(forPlayer, loadControl) }.also { engine ->
                watching.launch { engine.state.collect { if (it == PlaybackState.Playing) playing += now() } }
            }
        }
        if (isPortal) showThePortal() else showTheList()
        isShown = true
        awaitCursor(CHANNELS.first())
        // In the window of the list, then on the whole screen.
        press(Remote.OK)
        compose.waitUntilExactlyOneExists(hasTestTag(PLAYER_TAG), TIMEOUT_MS)
        runUntil { playing.isNotEmpty() || provider.refused.isNotEmpty() }
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag(INSET_TAG)).fetchSemanticsNodes().isEmpty() }
        runFor(WATCHED_MS)
        assertNothingRefused()
        // The channel left by the first zap is still to be known.
        val last = asked.last { it.channel != null }
        asked.removeAll { it !== last }
    }

    private fun serve() {
        val rest = app.server.dispatcher
        app.server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                asked += Asked(path, now(), request.connectionIndex)
                return when {
                    path.channelOfStream() != null -> TestStreams.inParts("/" + path.removePrefix("/").substringAfter('/'), null)
                    request.url.queryParameter("action") == "create_link" -> {
                        val link = request.url.queryParameter("cmd").orEmpty().substringAfterLast("/ch/").substringBefore('_')
                        MockResponse(body = """{"js":{"cmd":"ffmpeg ${streamOf(link.toInt())}"}}""")
                    }
                    else -> rest.dispatch(request)
                }
            }
        }
    }

    private fun streamOf(channel: Int) = provider.url("/c$channel${TestStreams.hlsMuxed.path}")

    private fun showTheList() {
        app.answer("/list.m3u", "#EXTM3U\n" + CHANNELS.mapIndexed { index, name -> "#EXTINF:-1 group-title=\"News\",$name\n${streamOf(index)}\n" }.joinToString(""))
        show(provider.url("/list.m3u"))
    }

    private fun showThePortal() {
        app.servePortal()
        val rows = CHANNELS.mapIndexed { index, name -> """{"id":"$index","name":"$name","cmd":"ffmpeg http://localhost/ch/${index}_","tv_genre_id":"10"}""" }
        app.answer("/portal.php#get_ordered_list", """{"js":{"total_items":"${rows.size}","max_page_items":14,"data":$rows}}""")
        app.answer("/portal.php#get_short_epg", """{"js":[]}""")
        runBlocking {
            val entry = SourceEntry.Stalker(provider.url("/portal.php"), MAC, "").resolve()
            graph.importer.await().import(graph.sources.await().add("Portal", entry.addresses.single(), entry.secrets))
        }
        show()
    }

    private fun runUntil(done: () -> Boolean) = runInRealTime(compose, TIMEOUT_MS, done)

    private fun runFor(ms: Long) {
        val until = now() + ms
        runUntil { now() >= until }
    }

    private fun zap(): Zap {
        compose.waitForIdle()
        val zap = Zap(asked.lastOrNull { it.channel != null }?.channel, now())
        compose.onNodeWithTag(PLAYER_TAG).performKeyInput { pressKey(Key.ChannelUp) }
        return zap
    }

    private fun segmentOf(zap: Zap): Long? =
        asked.firstOrNull { it.atMs >= zap.atMs && it.channel != null && it.channel != zap.left && it.path.endsWith(".ts") }?.atMs

    private fun playingOf(zap: Zap): Long? = segmentOf(zap)?.let { segment -> playing.firstOrNull { it >= segment } }

    /** Waits for the channel of [zap] to play: what it took until its first segment was asked for, and until it played. */
    private fun awaitPlaying(zap: Zap): Pair<Long, Long> {
        runUntil { playingOf(zap) != null || provider.refused.isNotEmpty() }
        assertNothingRefused()
        return segmentOf(zap)!! - zap.atMs to playingOf(zap)!! - zap.atMs
    }

    private fun assertNothingRefused() = assertEquals("refused for being one connection too many", emptyList<String>(), provider.refused.toList())

    private fun tell(what: String, times: List<Pair<Long, Long>>) {
        fun List<Long>.told() = sorted().let { "median ${it[it.size / 2]} ms, P90 ${it[ceil(it.size * 0.9).toInt() - 1]} ms, longest ${it.last()} ms" }
        println("$FIGURES $what, ${times.size} zaps, to the first segment asked for: ${times.map { it.first }.told()}")
        println("$FIGURES $what, ${times.size} zaps, to the player playing: ${times.map { it.second }.told()}")
    }

    /** The most requests that began within any second, those of the streams then all of them. */
    private fun checkThePace(what: String) {
        fun most(starts: List<Long>) = starts.maxOf { from -> starts.count { it in from until from + 1_000 } }
        val all = asked.toList()
        val ofStreams = most(all.filter { it.channel != null }.map { it.atMs })
        val ofAll = most(all.map { it.atMs })
        println("$FIGURES $what, most requests in a second: $ofStreams of streams, $ofAll in all; refused: ${provider.refused.size}")
        assertTrue("$ofAll requests in a second", ofAll <= AT_MOST_IN_A_SECOND)
    }

    private fun zapFromChannelToChannel(what: String, isPortal: Boolean) {
        watchTheFirst(isPortal, lagMs = 0)
        val times = List(ZAPS) { awaitPlaying(zap()).also { runFor(WATCHED_MS) } }
        assertNothingRefused()
        tell(what, times)
        checkThePace(what)
    }

    @Test
    fun aZapOverHlsInAList() = zapFromChannelToChannel("list", isPortal = false)

    @Test
    fun aZapOverHlsInAPortal() = zapFromChannelToChannel("portal", isPortal = true)

    /** Five channels in a row, at several paces of the hand; the time is that of the last one, the only one watched. */
    private fun zapFast(what: String, isPortal: Boolean) {
        watchTheFirst(isPortal, LATE_MS)
        val times = BETWEEN_PRESSES_MS.map { between ->
            repeat(IN_A_ROW - 1) {
                val zap = zap()
                runUntil { now() >= zap.atMs + between }
            }
            awaitPlaying(zap()).also { runFor(WATCHED_MS) }
        }
        assertNothingRefused()
        tell(what, times)
        checkThePace(what)
    }

    @Test
    fun fiveChannelsInARowInAList() = zapFast("list, five in a row", isPortal = false)

    @Test
    fun fiveChannelsInARowInAPortal() = zapFast("portal, five in a row", isPortal = true)

    /** Each channel left as soon as its first segment is asked for: the most that zapping can have the app ask for. */
    @Test
    fun theMostRequestsZappingCanAskFor() {
        watchTheFirst(isPortal = false, lagMs = 0)
        repeat(ZAPS) {
            val zap = zap()
            runUntil { segmentOf(zap) != null || provider.refused.isNotEmpty() }
            assertNothingRefused()
        }
        checkThePace("list, each left at its first segment")
    }

    /** The first requests for the channel of [zap], once it plays: its list, that of its quality, then a segment. */
    private fun openingOf(zap: Zap): List<Asked> {
        awaitPlaying(zap)
        runFor(WATCHED_MS)
        val opening = asked.filter { it.atMs >= zap.atMs && it.channel != null && it.channel != zap.left }.take(3)
        assertEquals(listOf("m3u8", "m3u8", "ts"), opening.map { it.path.substringAfterLast('.') })
        return opening
    }

    /** One connection for each request, and the usual pause between two. */
    private fun assertUsual(opening: List<Asked>) {
        assertEquals("connections", 3, opening.map { it.connection }.distinct().size)
        opening.zipWithNext { one, next -> assertTrue("${next.atMs - one.atMs} ms", next.atMs - one.atMs >= SPACING_MS - JITTER_MS) }
    }

    /** Nobody chose to change channels faster: a provider sees what it always saw. */
    @Test
    fun aZapOverHlsAsksAtTheUsualPaceUntilChosenOtherwise() {
        watchTheFirst(isPortal = false, lagMs = 0, isFaster = false)
        repeat(4) { assertUsual(openingOf(zap())) }
    }

    @Test
    fun changingChannelsFasterCountsFromTheNextZapOnAndOpensNothingAgain() {
        watchTheFirst(isPortal = false, lagMs = 0, isFaster = false)
        assertUsual(openingOf(zap()))
        listOf(true, false).forEach { isFaster ->
            val lists = asked.count { it.path.endsWith(".m3u8") }
            choose(isFaster)
            runFor(WATCHED_MS / 2)
            assertEquals("the channel that plays goes on", lists, asked.count { it.path.endsWith(".m3u8") })
            val opening = openingOf(zap())
            if (isFaster) assertEquals("connections", 1, opening.map { it.connection }.distinct().size) else assertUsual(opening)
        }
        assertNothingRefused()
    }

    private companion object {
        const val FIGURES = "HLS-ZAP"
        val CHANNELS = listOf("Delta", "Epsilon", "Zeta", "Eta", "Theta", "Iota", "Kappa", "Lambda")

        const val ZAPS = 24
        const val IN_A_ROW = 5

        /** How long a channel is watched once it plays: its stream lasts 6 s, and is not to end. */
        const val WATCHED_MS = 2_000L

        /** Between two presses, from a hand in a hurry to one that reads the banner; each twice. */
        val BETWEEN_PRESSES_MS = (250L..700L step 50).toList().let { it + it }

        /** What a provider may take to see a connection closed. Less than the pause between two requests, or nothing could be asked of it. */
        const val LATE_MS = 150L

        /** Between two requests to a server, and what the first may lose on its way more than the next one. */
        const val SPACING_MS = 250L
        const val JITTER_MS = 40L

        /** Six, and one that comes late enough to fall in the second of the next ones. */
        const val AT_MOST_IN_A_SECOND = 7

        fun now() = System.nanoTime() / 1_000_000

        private val STREAM = Regex("^/(c\\d+)/")

        fun String.channelOfStream(): String? = STREAM.find(this)?.groupValues?.get(1)
    }
}

/**
 * A relay to the server on [port] that allows one connection of those whose first request [counts] a path of, and counts it as open for
 * [lagMs] after it closed: any other gets a 403. One that comes as the one before closes waits a moment for that to be seen.
 */
private class OneConnectionProvider(private val port: Int, private val lagMs: Long, private val counts: (path: String) -> Boolean) : AutoCloseable {
    private val loopback = InetAddress.getByName("127.0.0.1")
    private val server = ServerSocket(0, 50, loopback)
    private val threads = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
    private val lock = ReentrantLock()
    private val closed = lock.newCondition()
    private var open = 0
    private var freeAt = Long.MIN_VALUE

    /** The paths refused, in their order. */
    val refused = CopyOnWriteArrayList<String>()

    init {
        threads.execute {
            while (true) {
                val client = runCatching { server.accept() }.getOrNull() ?: break
                threads.execute { client.use { runCatching { serve(it) } } }
            }
        }
    }

    fun url(path: String) = "http://127.0.0.1:${server.localPort}$path"

    private fun now() = System.nanoTime() / 1_000_000

    private fun admits(path: String, arrivedAt: Long): Boolean = lock.withLock {
        var left = TimeUnit.MILLISECONDS.toNanos(SEEN_CLOSED_MS)
        while (open > 0 && left > 0) left = closed.awaitNanos(left)
        val isAdmitted = open == 0 && arrivedAt >= freeAt
        if (isAdmitted) open++ else refused += path
        isAdmitted
    }

    private fun leaves() = lock.withLock {
        open--
        if (lagMs > 0) freeAt = now() + lagMs
        closed.signalAll()
    }

    private fun serve(client: Socket) {
        val arrivedAt = now()
        val head = ByteArray(BUFFER_SIZE)
        val read = client.getInputStream().read(head)
        if (read < 0) return
        val path = String(head, 0, read, Charsets.ISO_8859_1).substringAfter(' ').substringBefore(' ')
        val isCounted = counts(path)
        if (isCounted && !admits(path, arrivedAt)) {
            client.getOutputStream().write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            return
        }
        val hasLeft = AtomicBoolean()
        fun leave() {
            if (isCounted && hasLeft.compareAndSet(false, true)) leaves()
        }
        try {
            Socket(loopback, port).use { upstream ->
                threads.execute {
                    copy(upstream.getInputStream(), client.getOutputStream())
                    leave()
                    client.close()
                }
                upstream.getOutputStream().write(head, 0, read)
                copy(client.getInputStream(), upstream.getOutputStream())
            }
        } finally {
            leave()
        }
    }

    /** Until either side is gone. */
    private fun copy(from: InputStream, to: OutputStream) {
        val buffer = ByteArray(BUFFER_SIZE)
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

        /** Longer than a closed connection takes to be seen closed on this machine. */
        const val SEEN_CLOSED_MS = 50L
    }
}
