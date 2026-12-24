package io.github.zimbrel.qorvel.tv.player.media3

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.test.utils.robolectric.RobolectricUtil
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** How fast a panel is asked for what channels over HLS open with, as it sees it. In real time. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class HlsOpeningPaceTest {
    private class Seen(val path: String, val atMs: Long)

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val okHttp = OkHttpClient()
    private val realPace = RealPacePlayers()
    private val seen = CopyOnWriteArrayList<Seen>()
    private val underWay = AtomicInteger()
    private val most = AtomicInteger()
    private var answer: (path: String) -> MockResponse? = { null }

    /** The same stream under as many channels as wanted, the first part of the path. */
    private val panel = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                most.accumulateAndGet(underWay.incrementAndGet(), ::maxOf)
                val path = request.url.encodedPath
                seen += Seen(path, System.nanoTime() / 1_000_000)
                return (answer(path) ?: TestStreams.inParts("/" + path.substringAfter('/').substringAfter('/'), null)).also { underWay.decrementAndGet() }
            }
        }
        start(InetAddress.getLoopbackAddress(), 0)
    }
    private val engine = Media3PlaybackEngine(context, okHttp, "QorveL-test/0", playerFactory = { realPace.create(it) })

    @After
    fun tearDown() {
        engine.release()
        realPace.close()
        panel.close()
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
    }

    private fun open(channel: Int, isOpening: Boolean) {
        engine.stop()
        engine.prepare(PlaybackItem(panel.url("/c$channel${TestStreams.hlsMuxed.path}").toString(), isOpening = isOpening))
        engine.play()
    }

    private fun askedOf(channel: Int) = seen.filter { it.path.startsWith("/c$channel/") }

    private fun runUntil(done: () -> Boolean) = RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { done() }

    /** The most requests that began within any second. */
    private fun mostInASecond(): Int = seen.map { it.atMs }.let { starts -> starts.maxOf { from -> starts.count { it in from until from + 1_000 } } }

    /** Ten channels, each left as soon as its first segment is asked for: as fast as requests can be made to go. */
    private fun zapAtTheWorst(isOpening: Boolean): Int {
        seen.clear()
        repeat(CHANNELS) { channel ->
            open(channel, isOpening)
            runUntil { askedOf(channel).any { it.path.endsWith(".ts") } }
        }
        return mostInASecond()
    }

    /** Ten channels, one each [every] milliseconds whatever came of the one before. */
    private fun zapEvery(every: Long, isOpening: Boolean): Int {
        seen.clear()
        repeat(CHANNELS) { channel ->
            val until = System.nanoTime() + every * 1_000_000
            open(channel, isOpening)
            runUntil { System.nanoTime() >= until }
        }
        return mostInASecond()
    }

    @Test
    fun theMostRequestsInASecondWhileZapping() {
        assertTrue("spaced", zapAtTheWorst(isOpening = false) <= 4 + JITTER)
        assertTrue("two more", zapAtTheWorst(isOpening = true) <= 6 + JITTER)
        assertTrue("two more", zapEvery(500, isOpening = true) <= 6 + JITTER)
        assertEquals("one after the other", 1, most.get())
    }

    @Test
    fun aChannelThatOpensAsksForItsFirstSegmentWithoutAPauseThenWaitsAgain() {
        open(1, isOpening = true)
        runUntil { askedOf(1).size >= 4 }
        val (list, quality, segment, next) = askedOf(1)
        assertTrue(list.path.endsWith("/index.m3u8") && quality.path.endsWith("/index.m3u8") && segment.path.endsWith("/segment0.ts"))
        assertTrue("${segment.atMs - list.atMs} ms", segment.atMs - list.atMs < SPACING_MS)
        assertTrue("${next.atMs - segment.atMs} ms", next.atMs - segment.atMs >= SPACING_MS - JITTER_MS)
    }

    @Test
    fun aListThatFailsLeavesNothingToAskWithoutAPause() {
        val failures = AtomicInteger()
        // A list cut short is asked for again by the player itself.
        answer = { path -> if (path.contains("/video/index") && failures.getAndIncrement() == 0) TestStreams.lostMidway(path.replaceFirst("/c1", "")) else null }
        open(1, isOpening = true)
        runUntil { askedOf(1).any { it.path.endsWith(".ts") } || engine.state.value is PlaybackState.Failed }
        val times = askedOf(1).map { it.atMs }
        assertTrue(times.size >= 3)
        times.drop(1).zipWithNext { one, after -> assertTrue("${after - one} ms", after - one >= SPACING_MS - JITTER_MS) }
    }

    private companion object {
        const val CHANNELS = 10
        const val TIMEOUT_MS = 20_000L
        const val SPACING_MS = 250L

        /** What a request may lose on its way more than the next one. */
        const val JITTER_MS = 40L

        /** One more, that such a loss brings into the second. */
        const val JITTER = 1
    }
}
