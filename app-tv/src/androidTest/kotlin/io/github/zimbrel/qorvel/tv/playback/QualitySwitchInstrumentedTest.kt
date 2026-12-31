package io.github.zimbrel.qorvel.tv.playback

import android.graphics.SurfaceTexture
import android.os.SystemClock
import android.view.Surface
import androidx.test.platform.app.InstrumentationRegistry
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.tv.live.LivePlayer
import io.github.zimbrel.qorvel.tv.live.StreamServer
import io.github.zimbrel.qorvel.tv.live.openLive
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.StreamGate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.net.InetAddress
import java.util.Collections

/**
 * A line of two qualities whose first stream is cut halfway by its server, on the API 24 emulator and its own decoders: the player
 * goes on with the second quality, or with the same channel of another source, on its own server, whose picture comes soon after.
 */
@RunWith(Parameterized::class)
class QualitySwitchInstrumentedTest(private val engineChoice: EngineChoice) {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val server = MockWebServer()
    private val other = MockWebServer()
    private val okHttp = OkHttpClient()
    private val gate = StreamGate()
    private val surfaceTexture = SurfaceTexture(0)
    private val surface = Surface(surfaceTexture)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var engine: PlaybackEngine<Surface>
    private val asked: MutableList<String> = Collections.synchronizedList(mutableListOf())

    @After
    fun tearDown() {
        scope.cancel()
        instrumentation.runOnMainSync { engine.release() }
        server.close()
        other.close()
        surface.release()
        surfaceTexture.release()
        okHttp.dispatcher.executorService.shutdown()
    }

    @Test
    fun aQualityCutHalfwayGoesOnWithTheNextWhosePictureComes() {
        val (cut, whole) = TestStreams.ts
        server.dispatcher = TestStreams.stallingDispatcher(cut, TestStreams.Stall.CUT)
        val base = address(server)
        goesOn(base + cut.path, base + whole.path) { item ->
            LivePlayer(engine, MutableStateFlow(openLive("one")), qualitiesOf = { listOf("one", "two") }, engineOf = { flowOf(engineChoice) }, itemOf = item)
        }
    }

    @Test
    fun aChannelCutHalfwayGoesOnWithTheOneOfAnotherSourceWhosePictureComes() {
        val (cut, whole) = TestStreams.ts
        server.dispatcher = TestStreams.stallingDispatcher(cut, TestStreams.Stall.CUT)
        other.dispatcher = TestStreams.dispatcher()
        goesOn(address(server) + cut.path, address(other) + whole.path) { item ->
            LivePlayer(engine, MutableStateFlow(openLive("one")), standInsOf = { listOf("two") }, serverOf = { StreamServer(it) }, engineOf = { flowOf(engineChoice) }, itemOf = item)
        }
    }

    /** Started off the main thread, from the literal address: no reverse lookup there. */
    private fun address(server: MockWebServer): String {
        server.start(InetAddress.getByName(LOOPBACK), 0)
        return "http://$LOOPBACK:${server.port}"
    }

    /** The player made by [playerOf] plays `one`, at the address [cut], then `two`, at [whole]. */
    private fun goesOn(cut: String, whole: String, playerOf: (itemOf: suspend (String) -> PlaybackItem) -> LivePlayer<String>) {
        instrumentation.runOnMainSync {
            engine = everyEngine(instrumentation.targetContext, okHttp, gate)
            engine.setSurface(surface)
            val player = playerOf { quality ->
                runInterruptible(Dispatchers.IO) { gate.awaitClosed() }
                asked += quality
                PlaybackItem(if (quality == "one") cut else whole)
            }
            scope.launch { player.run() }
        }

        awaitUntil("the first picture", FIRST_PICTURE_MS) { asked.size == 1 && engine.delivered().frames > 0 }
        awaitUntil("the next quality asked", CUT_SEEN_MS) { asked.size >= 2 }
        val switched = SystemClock.elapsedRealtime()
        // Stopped before its address was asked, then given the next one: its count starts again.
        awaitUntil("the next item prepared", PICTURE_MS) { engine.state.value != PlaybackState.Idle }
        awaitUntil("its picture", PICTURE_MS) { engine.delivered().frames > 0 }
        assertTrue("picture in ${SystemClock.elapsedRealtime() - switched} ms", SystemClock.elapsedRealtime() - switched < PICTURE_MS)
        assertEquals(listOf("one", "two"), asked.toList())
    }

    private fun awaitUntil(what: String, timeoutMs: Long, condition: () -> Boolean) {
        val until = SystemClock.elapsedRealtime() + timeoutMs
        while (true) {
            var met = false
            instrumentation.runOnMainSync { met = condition() }
            if (met) return
            check(SystemClock.elapsedRealtime() < until) { "$what not within $timeoutMs ms" }
            Thread.sleep(POLL_MS)
        }
    }

    internal companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun engines() = EVERY_ENGINE

        private const val LOOPBACK = "127.0.0.1"
        private const val FIRST_PICTURE_MS = 20_000L

        /** Half of the stream played, then its end seen, or a stall. */
        private const val CUT_SEEN_MS = 30_000L
        private const val PICTURE_MS = 10_000L
        private const val POLL_MS = 100L
    }
}
