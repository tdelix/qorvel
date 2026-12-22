package io.github.zimbrel.qorvel.tv.playback

import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.view.Surface
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.tv.MainActivity
import io.github.zimbrel.qorvel.tv.VideoPlayer
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.media3.Media3PlaybackEngine
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The picture on API 24, with the production engine: between two channels the last picture stays on
 * the screen, in its own place, until the next one draws. Read from screenshots, what the viewer
 * sees: a copy of the surface (`PixelCopy`) may find nothing once its decoder is gone, the picture being
 * still displayed.
 */
@RunWith(AndroidJUnit4::class)
class LastPictureInstrumentedTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val server = MockWebServer()
    private val nextRequested = CountDownLatch(1)
    private val nextAllowed = CountDownLatch(1)

    @Before
    fun setUp() {
        val streams = TestStreams.dispatcher()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.url.encodedPath == GREEN.path) {
                    nextRequested.countDown()
                    nextAllowed.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)
                }
                return streams.dispatch(request)
            }
        }
        server.start(InetAddress.getByName(LOOPBACK), 0)
    }

    @After
    fun tearDown() {
        nextAllowed.countDown()
        server.close()
    }

    @Test
    fun theLastPictureStaysInItsPlaceUntilTheNextChannelDraws() {
        lateinit var engine: PlaybackEngine<Surface>
        // The only activity of the app, its own screens replaced by the player alone.
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                engine = Media3PlaybackEngine(activity, OkHttpClient(), USER_AGENT)
                activity.setContent {
                    // As the live screen: released when the player leaves, which is after this method returns.
                    DisposableEffect(engine) { onDispose { engine.release() } }
                    VideoPlayer(engine, keepScreenOn = true, Modifier.fillMaxSize())
                }
                engine.prepare(PlaybackItem(url(RED.path)))
                engine.play()
            }
            // A square picture: in its proportions, it leaves the two ends of the longer side black.
            awaitPicture(RED_PICTURE)

            // As the live screen zaps.
            instrumentation.runOnMainSync {
                engine.pause()
                engine.prepare(PlaybackItem(url(GREEN.path)))
                engine.play()
            }
            assertTrue("the next channel was never requested", nextRequested.await(TIMEOUT_MS, TimeUnit.MILLISECONDS))
            // The next channel is held back by the server: only the last picture can be on the screen.
            repeat(SAMPLES) {
                assertEquals("screen while the next channel loads", RED_PICTURE, screen())
                SystemClock.sleep(SAMPLE_MS)
            }

            nextAllowed.countDown()
            awaitPicture(GREEN_PICTURE) { seen -> assertEquals("screen before the next channel draws", RED_PICTURE, seen) }
            scenario.onActivity { activity -> activity.setContent {} }
        }
    }

    /** Waits for [expected] on the screen; whatever is seen before goes to [meanwhile]. */
    private fun awaitPicture(expected: Screen, meanwhile: (Screen) -> Unit = {}) {
        val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
        while (true) {
            val seen = screen()
            if (seen == expected) return
            meanwhile(seen)
            if (SystemClock.elapsedRealtime() > deadline) throw AssertionError("$expected not on the screen within $TIMEOUT_MS ms, but $seen")
            SystemClock.sleep(SAMPLE_MS)
        }
    }

    private data class Screen(val centre: String, val edge: String)

    private fun screen(): Screen {
        // Null when the system could not take it, which a busy emulator may do once.
        val shot = generateSequence { 0 }.take(SCREENSHOT_ATTEMPTS).firstNotNullOfOrNull { instrumentation.uiAutomation.takeScreenshot() }
        checkNotNull(shot) { "no screenshot in $SCREENSHOT_ATTEMPTS attempts" }
        // The emulator's screen may be upright: the edge is near one end of its longer side.
        val edge = if (shot.width > shot.height) shot.width / EDGE_FRACTION to shot.height / 2 else shot.width / 2 to shot.height / EDGE_FRACTION
        return Screen(
            centre = colourAt(shot, shot.width / 2, shot.height / 2),
            edge = colourAt(shot, edge.first, edge.second),
        ).also { shot.recycle() }
    }

    /** The colour at [x], [y], named when it is one of the streams' (the decoder's rounding allowed for). */
    private fun colourAt(shot: Bitmap, x: Int, y: Int): String {
        val pixel = shot.getPixel(x, y)
        val components = listOf(Color.red(pixel), Color.green(pixel), Color.blue(pixel))
        val bright = components.map { it >= BRIGHT }
        val dark = components.map { it <= DARK }
        return when {
            bright[0] && dark[1] && dark[2] -> "red"
            dark[0] && bright[1] && dark[2] -> "green"
            dark.all { it } -> "black"
            else -> "#%08x".format(pixel)
        }
    }

    // From the literal address: MockWebServer.url() resolves the host name in reverse.
    private fun url(path: String) = "http://$LOOPBACK:${server.port}$path"

    private companion object {
        val RED = TestStreams.ts.first { it.name == "ts-red" }
        val GREEN = TestStreams.ts.first { it.name == "ts-green" }
        val RED_PICTURE = Screen(centre = "red", edge = "black")
        val GREEN_PICTURE = Screen(centre = "green", edge = "black")
        const val USER_AGENT = "QorveL-test/0"
        const val LOOPBACK = "127.0.0.1"
        const val TIMEOUT_MS = 20_000L
        const val SAMPLES = 10
        const val SAMPLE_MS = 100L
        const val SCREENSHOT_ATTEMPTS = 3
        const val EDGE_FRACTION = 20
        const val BRIGHT = 180
        const val DARK = 90
    }
}
