package io.github.zimbrel.qorvel.tv.playback

import android.graphics.SurfaceTexture
import android.os.SystemClock
import android.view.Surface
import androidx.test.platform.app.InstrumentationRegistry
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.tv.live.LivePlayer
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
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicInteger

/**
 * A live stream whose server falls silent halfway, its connection left open, on the API 24 emulator and its own decoders: the player
 * sees the picture stop, closes the stream and opens the channel again, whose picture comes back.
 */
@RunWith(Parameterized::class)
class StallReconnectInstrumentedTest(private val engineChoice: EngineChoice) {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val server = MockWebServer()
    private val okHttp = OkHttpClient()
    private val gate = StreamGate()
    private val surfaceTexture = SurfaceTexture(0)
    private val surface = Surface(surfaceTexture)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var engine: PlaybackEngine<Surface>
    private val addresses = AtomicInteger()

    @After
    fun tearDown() {
        scope.cancel()
        instrumentation.runOnMainSync { engine.release() }
        server.close()
        surface.release()
        surfaceTexture.release()
        okHttp.dispatcher.executorService.shutdown()
    }

    @Test
    fun aStreamThatFallsSilentIsOpenedAgainAndItsPictureComesBack() {
        val stream = TestStreams.ts.first()
        server.dispatcher = TestStreams.stallingDispatcher(stream, TestStreams.Stall.SILENT)
        server.start(InetAddress.getByName(LOOPBACK), 0)
        // Built off the main thread, from the literal address: no reverse lookup there.
        val url = "http://$LOOPBACK:${server.port}${stream.path}"
        instrumentation.runOnMainSync {
            engine = everyEngine(instrumentation.targetContext, okHttp, gate)
            engine.setSurface(surface)
            val player = LivePlayer(engine, MutableStateFlow(openLive("one")), engineOf = { flowOf(engineChoice) }) {
                runInterruptible(Dispatchers.IO) { gate.awaitClosed() }
                addresses.incrementAndGet()
                PlaybackItem(url)
            }
            scope.launch { player.run() }
        }

        awaitUntil("the first picture", FIRST_PICTURE_MS) { addresses.get() == 1 && engine.delivered().frames > 0 }
        awaitUntil("the channel opened again", LivePlayer.STALLED_AFTER.inWholeMilliseconds + FIRST_PICTURE_MS) { addresses.get() >= 2 }
        val reopened = SystemClock.elapsedRealtime()
        awaitUntil("the next item prepared", PICTURE_BACK_MS) { engine.state.value != PlaybackState.Idle }
        awaitUntil("the picture back", PICTURE_BACK_MS) { engine.delivered().frames > 0 }
        assertTrue("back in ${SystemClock.elapsedRealtime() - reopened} ms", SystemClock.elapsedRealtime() - reopened < PICTURE_BACK_MS)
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
        private const val PICTURE_BACK_MS = 15_000L
        private const val POLL_MS = 100L
    }
}
