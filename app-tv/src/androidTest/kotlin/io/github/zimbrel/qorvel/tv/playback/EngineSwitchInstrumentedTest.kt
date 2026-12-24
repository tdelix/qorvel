package io.github.zimbrel.qorvel.tv.playback

import android.graphics.SurfaceTexture
import android.os.SystemClock
import android.view.Surface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import io.github.zimbrel.qorvel.tv.live.LiveFailure
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.live.LivePlayer
import io.github.zimbrel.qorvel.tv.live.openLive
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.StreamGate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicInteger

/** From one production engine to the other on one channel, one surface and one connection at a time, on the API 24 emulator. */
@RunWith(AndroidJUnit4::class)
class EngineSwitchInstrumentedTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val server = MockWebServer()
    private val okHttp = OkHttpClient()
    private val gate = StreamGate()
    private val surfaceTexture = SurfaceTexture(0)
    private val surface = Surface(surfaceTexture)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val choice = MutableStateFlow(EngineChoice.AUTOMATIC)
    private val addresses = AtomicInteger()
    private lateinit var connections: WatchedConnections
    private lateinit var engine: PlaybackEngine<Surface>
    private lateinit var player: LivePlayer<String>

    @Before
    fun setUp() {
        // Each stream falls silent halfway, its connection left open: none ends by itself, nor before the last engine has drawn.
        val streams = TestStreams.stallingDispatcher(TestStreams.lastingTs, TestStreams.Stall.SILENT, everyTime = true)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.url.encodedPath == PAGE) MockResponse(body = "<html><body>Not a stream</body></html>") else streams.dispatch(request)

            override fun close() = streams.close()
        }
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        connections = WatchedConnections(server.port)
    }

    @After
    fun tearDown() {
        scope.cancel()
        instrumentation.runOnMainSync { engine.release() }
        connections.close()
        server.close()
        surface.release()
        surfaceTexture.release()
        okHttp.dispatcher.executorService.shutdown()
    }

    private fun watch(path: String, heldMs: Long = 0) {
        val url = connections.url(path)
        instrumentation.runOnMainSync {
            engine = everyEngine(instrumentation.targetContext, okHttp, gate, heldMs).also { it.setSurface(surface) }
            player = LivePlayer(engine, MutableStateFlow(openLive("one")), engineOf = { choice }) {
                runInterruptible(Dispatchers.IO) { gate.awaitClosed() }
                addresses.incrementAndGet()
                PlaybackItem(url)
            }
            scope.launch { player.run() }
        }
    }

    @Test
    fun eachEngineDrawsOnTheSurfaceTheOtherLeft() = switchBackAndForth(heldMs = 0)

    /** libVLC was seen to take 1.8 s to stop: Media3 opens the stream meanwhile, and draws once it has the surface. */
    @Test
    fun thePictureComesHoweverLateLibVlcLetsGoOfTheSurface() = switchBackAndForth(HELD_MS)

    private fun switchBackAndForth(heldMs: Long) {
        watch(TestStreams.lastingTs.path, heldMs)
        for ((opened, next) in listOf(EngineChoice.AUTOMATIC, EngineChoice.LIBVLC, EngineChoice.MEDIA3).withIndex()) {
            choice.value = next
            awaitUntil("a picture with $next") { addresses.get() == opened + 1 && engine.state.value == PlaybackState.Playing && engine.delivered().frames > 0 }
        }
        assertEquals("streams", 3, connections.openedSoFar())
        assertEquals("streams open at once", 1, connections.most())
    }

    /** A page in place of the stream: said once for each engine, and tried no more. */
    @Test
    fun whatNoEngineReadsIsAFormatForBothAndLibVlcIsProposedOnce() {
        watch(PAGE)
        awaitUntil("proposed") { failed()?.offersLibVlc == true }
        assertEquals(FORMAT, failed()?.cause)
        choice.value = EngineChoice.LIBVLC
        awaitUntil("failed again") { addresses.get() == 2 && failed() != null }
        assertEquals(FORMAT, failed()?.cause)
        assertFalse(checkNotNull(failed()).offersLibVlc)
        SystemClock.sleep(QUIET_MS)
        assertEquals("nothing by itself", 2, addresses.get())
        assertTrue("${connections.most()}", connections.most() <= 1)
    }

    private fun failed() = player.playback.value as? LivePlayback.Failed

    private fun awaitUntil(what: String, condition: () -> Boolean) {
        val until = SystemClock.elapsedRealtime() + TIMEOUT_MS
        while (true) {
            var met = false
            instrumentation.runOnMainSync { met = condition() }
            if (met) return
            if (SystemClock.elapsedRealtime() > until) throw AssertionError("not within $TIMEOUT_MS ms: $what; ${engine.state.value}, ${player.playback.value}, ${addresses.get()} addresses")
            Thread.sleep(POLL_MS)
        }
    }

    private companion object {
        val FORMAT = LiveFailure.Stream(PlaybackError.FORMAT)
        const val PAGE = "/page"
        const val TIMEOUT_MS = 20_000L
        const val QUIET_MS = 3_000L
        const val POLL_MS = 50L

        /** Longer than what the streams of [TestStreams.ts] give before they fall silent. */
        const val HELD_MS = 3_000L
    }
}
