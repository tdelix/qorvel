package io.github.zimbrel.qorvel.tv.player.media3

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.test.utils.robolectric.RobolectricUtil
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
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
import java.util.concurrent.TimeUnit

/** What moving in a movie costs its provider: one part of it at a time, and nothing where it gives none. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class MovieSeekTest {
    private val okHttp = OkHttpClient()
    private val realPace = RealPacePlayers()
    private val ranges = CopyOnWriteArrayList<String?>()
    private var givesParts = true

    /** Too slow for the whole movie to be loaded: a part further is to be asked for. */
    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val range = request.headers["Range"]
                ranges += range
                return TestStreams.inParts(TestStreams.longTs.path, range.takeIf { givesParts }).newBuilder().throttleBody(BYTES_PER_PERIOD, PERIOD_MS, TimeUnit.MILLISECONDS).build()
            }
        }
        start(InetAddress.getLoopbackAddress(), 0)
    }
    private val connections = WatchedConnections(server.port)
    private val engine = Media3PlaybackEngine(ApplicationProvider.getApplicationContext(), okHttp, "QorveL-test/0", playerFactory = { realPace.create(it) })

    @After
    fun tearDown() {
        engine.release()
        realPace.close()
        connections.close()
        server.close()
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
    }

    private fun play(startMs: Long = 0) {
        engine.prepare(PlaybackItem(connections.url("/movie.ts"), isRecording = true, isMovable = true, startMs = startMs))
        engine.play()
        await { engine.state.value == PlaybackState.Playing && engine.isSeekable != null }
    }

    private fun await(done: () -> Boolean) = RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { done() }

    /** Bytes from 0 asked as a part tell whether there are any, in the very request that opens the movie. */
    @Test
    fun aMoveAsksForOnePartOnceTheConnectionBeforeIsClosed() {
        play()
        assertEquals(true, engine.isSeekable)
        assertEquals("bytes=0-", ranges.first())
        val opened = ranges.size
        engine.seekTo(FAR_MS)
        assertEquals(FAR_MS, engine.positionMs)
        await { engine.state.value == PlaybackState.Playing && engine.positionMs > FAR_MS && ranges.size > opened }
        assertTrue("parts asked for: $ranges", ranges.drop(opened).all { it != "bytes=0-" })
        assertEquals("one stream at a time, as the provider saw them", 1, connections.most())
        assertTrue("open now: ${connections.openNow()}", connections.openNow() <= 1)
    }

    @Test
    fun aMovieGivenWholeOnlyIsAskedNothingMoreForAMove() {
        givesParts = false
        play()
        assertEquals(false, engine.isSeekable)
        val asked = ranges.size
        engine.seekTo(FAR_MS)
        assertTrue(engine.positionMs < FAR_MS)
        assertEquals(PlaybackState.Playing, engine.state.value)
        assertEquals(asked, ranges.size)
    }

    /** Read up to where it was left, it would take as long as what was seen of it. */
    @Test
    fun aMovieToBeResumedWhoseServerGivesNoPartPlaysFromItsBeginning() {
        givesParts = false
        play(startMs = FAR_MS)
        assertEquals(false, engine.isSeekable)
        assertTrue("at ${engine.positionMs}", engine.positionMs < FAR_MS)
        assertEquals("one stream at a time, as the provider saw them", 1, connections.most())
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val FAR_MS = 200_000L

        /** The movie is about 5 MB for 330 s: some sixty times the pace it is watched at. */
        const val BYTES_PER_PERIOD = 50_000L
        const val PERIOD_MS = 50L
    }
}
