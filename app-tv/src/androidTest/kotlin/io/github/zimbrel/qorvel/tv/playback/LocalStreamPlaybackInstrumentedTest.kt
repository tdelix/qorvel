package io.github.zimbrel.qorvel.tv.playback

import android.graphics.SurfaceTexture
import android.os.SystemClock
import android.view.Surface
import androidx.test.platform.app.InstrumentationRegistry
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.teststreams.TestStream
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.TrackKind
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.net.InetAddress

/**
 * Plays the generated test streams end to end on the API 24 emulator, one after the other as zaps, with each production engine: served
 * over plain HTTP from this process, decoded by the device, their pictures drawn on a surface.
 */
@RunWith(Parameterized::class)
class LocalStreamPlaybackInstrumentedTest(private val engineChoice: EngineChoice) {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val server = MockWebServer()
    private val surfaceTexture = SurfaceTexture(0)
    private val surface = Surface(surfaceTexture)
    private lateinit var engine: PlaybackEngine<Surface>

    @Before
    fun setUp() {
        server.start(InetAddress.getByName(LOOPBACK), 0)
        instrumentation.runOnMainSync { engine = everyEngine(instrumentation.targetContext).also { it.setSurface(surface) } }
    }

    @After
    fun tearDown() {
        instrumentation.runOnMainSync { engine.release() }
        server.close()
        surface.release()
        surfaceTexture.release()
    }

    @Test
    fun everyLocalStreamDrawsItsPictureAndHasFrenchAndEnglishAudio() {
        server.dispatcher = TestStreams.dispatcher()
        val streams = TestStreams.all
        assertTrue("no test stream", streams.size >= 4)
        streams.forEach { stream ->
            play(stream, "http://$LOOPBACK:${server.port}${stream.path}")
            awaitUntil("${stream.name}: French and English") {
                engine.tracks.value.filter { it.kind == TrackKind.AUDIO }.map { it.language }.sortedBy { it } == listOf("en", "fr")
            }
        }
    }

    /**
     * As the server sees them, whose streams stay open: only the zap closes the one before. None waits for the sound of the one before to
     * play out, two seconds of which came. The first one loads the engine.
     */
    @Test
    fun zapsHaveOneConnectionAtATime() = WatchedConnections(server.port).use { connections ->
        val halves = TestStreams.ts.associate { it.path to TestStreams.stallingDispatcher(it, TestStreams.Stall.SILENT, everyTime = true) }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = halves.getValue(request.url.encodedPath).dispatch(request)
            override fun close() = halves.values.forEach { it.close() }
        }
        repeat(ZAPS) { zap ->
            val stream = TestStreams.ts[zap % 2]
            val from = SystemClock.elapsedRealtime()
            play(stream, connections.url(stream.path))
            val tookMs = SystemClock.elapsedRealtime() - from
            if (zap > 0) assertTrue("zap $zap took $tookMs ms", tookMs < QUICK_MS)
            SystemClock.sleep(WATCHED_MS)
        }
        assertEquals(ZAPS, connections.openedSoFar())
        assertEquals(1, connections.most())
    }

    private fun play(stream: TestStream, url: String) {
        instrumentation.runOnMainSync {
            engine.prepare(PlaybackItem(url).readBy(engineChoice))
            engine.play()
        }
        awaitUntil("${stream.name}: a picture") { engine.state.value == PlaybackState.Playing && engine.delivered().frames > 0 }
    }

    private fun awaitUntil(what: String, condition: () -> Boolean) {
        val until = SystemClock.elapsedRealtime() + TIMEOUT_MS
        while (true) {
            var met = false
            var state: PlaybackState = PlaybackState.Idle
            instrumentation.runOnMainSync {
                met = condition()
                state = engine.state.value
            }
            if (met) return
            if (state is PlaybackState.Failed || SystemClock.elapsedRealtime() > until) throw AssertionError("not reached: $what; $state")
            Thread.sleep(POLL_MS)
        }
    }

    internal companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun engines() = EVERY_ENGINE

        private const val TIMEOUT_MS = 20_000L
        private const val POLL_MS = 50L
        private const val LOOPBACK = "127.0.0.1"
        private const val ZAPS = 6
        private const val QUICK_MS = 1_000L

        /** Longer than a connection has to last to count. */
        private const val WATCHED_MS = 200L
    }
}
