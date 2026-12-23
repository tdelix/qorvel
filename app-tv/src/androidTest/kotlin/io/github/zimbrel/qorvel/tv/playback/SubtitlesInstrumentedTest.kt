package io.github.zimbrel.qorvel.tv.playback

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import android.view.Surface
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.teststreams.TestStream
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.tv.MainActivity
import io.github.zimbrel.qorvel.tv.SubtitleLayer
import io.github.zimbrel.qorvel.tv.VideoPlayer
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.net.InetAddress

/**
 * Subtitles over the picture on API 24, with each production engine: images and text. Read from screenshots.
 *
 * A screenshot is the only way to see them: the subtitles are views of their own over the SurfaceView (`SubtitleLayer`), which a
 * PixelCopy of the surface, the one API 24 has, would not carry. They are taken four times a second: at twenty, the first test of this
 * class froze the emulator three times (2026-12-19, 20 and 23), adb and logcat silent from its first frames on.
 */
@RunWith(Parameterized::class)
class SubtitlesInstrumentedTest(private val engineChoice: EngineChoice) {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val server = MockWebServer().apply { dispatcher = EndlessStreams() }

    @Before
    fun setUp() = server.start(InetAddress.getByName("127.0.0.1"), 0)

    @After
    fun tearDown() = server.close()

    @Test
    fun theImagesOfABroadcastAreOnThePicture() = assertWhiteOver(TestStreams.subtitledByImages)

    /**
     * The same, again and again with libVLC, for how often it fails and where it stops: each failure says what was seen and when. Every
     * round is its own activity, as the test is.
     */
    @Test
    fun theImagesOfABroadcastAreOnThePictureEachTime() {
        assumeTrue(engineChoice == EngineChoice.LIBVLC)
        val failures = (1..ROUNDS).mapNotNull { round ->
            try {
                assertWhiteOver(TestStreams.subtitledByImages)
                null
            } catch (e: AssertionError) {
                "round $round: ${e.message}"
            }
        }
        assertTrue("${failures.size} of $ROUNDS failed\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun aTextIsOnThePicture() = assertWhiteOver(TestStreams.subtitledByText)

    /** White is on the lower part of the picture, then no more while the picture stays. */
    private fun assertWhiteOver(stream: TestStream) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var engine: PlaybackEngine<Surface>
            val item = PlaybackItem("http://127.0.0.1:${server.port}${stream.path}").readBy(engineChoice)
            scenario.onActivity { activity ->
                engine = everyEngine(activity)
                engine.setPreferredLanguages(audio = emptyList(), subtitles = listOf("fr"))
                activity.setContent {
                    DisposableEffect(engine) { onDispose { engine.release() } }
                    VideoPlayer(engine, keepScreenOn = true, Modifier.fillMaxSize()) { SubtitleLayer(engine, raisedBy = 0.dp, it) }
                }
                engine.prepare(item)
                engine.play()
            }
            // libVLC blackens the picture of a stream that ended, which a busy emulator may not have shown in time: it plays again, and
            // both are to be seen in one play.
            var hadWhite = false
            // What was seen, each time it changes, for a failure to tell where it stopped.
            val timeline = StringBuilder()
            val start = SystemClock.elapsedRealtime()
            var last = ""
            try {
                await("subtitles, then the picture alone", scenario, before = {
                    if (engine.state.value == PlaybackState.Idle) {
                        hadWhite = false
                        timeline.append(" [${SystemClock.elapsedRealtime() - start} ms: played again]")
                        engine.prepare(item)
                        engine.play()
                    }
                }) { place ->
                    val white = hasWhite(place)
                    val picture = hasPicture(place)
                    val now = "${engine.state.value} picture=$picture white=$white"
                    if (now != last) timeline.append(" [${SystemClock.elapsedRealtime() - start} ms: $now]")
                    last = now
                    if (picture && white) hadWhite = true
                    hadWhite && picture && !white
                }
            } catch (e: AssertionError) {
                throw AssertionError("${e.message}; seen:$timeline; subtitles ${engine.subtitles.value}", e)
            }
            scenario.onActivity { activity -> activity.setContent {} }
        }
    }

    /** Red or blue, the colours of the streams, above its middle: neither the app's own background nor another app. */
    private fun Bitmap.hasPicture(place: Rect): Boolean {
        val pixel = getPixel(place.centerX(), place.top + place.height() / 4)
        return maxOf(Color.red(pixel), Color.blue(pixel)) > COLOURED && Color.green(pixel) < COLOURED / 2
    }

    /** Row by row, in one call each: a pixel at a time is a hundred thousand calls a screenshot. */
    private fun Bitmap.hasWhite(place: Rect): Boolean {
        val from = place.left + place.width() / 4
        val row = IntArray(place.left + place.width() * 3 / 4 - from + 1)
        return (place.top + place.height() * 3 / 4 until place.bottom).any { y ->
            getPixels(row, 0, row.size, from, y, row.size, 1)
            row.any { it.isWhite() }
        }
    }

    private fun Int.isWhite() = Color.red(this) > WHITE && Color.green(this) > WHITE && Color.blue(this) > WHITE

    /** Waits for a screenshot that is as [seen] wants, given the place of the picture on it; [before] each one, on the main thread. */
    private fun await(what: String, scenario: ActivityScenario<MainActivity>, before: () -> Unit, seen: Bitmap.(Rect) -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
        while (true) {
            var place: Rect? = null
            scenario.onActivity { activity ->
                before()
                place = surfaceIn(activity.window.decorView)?.let(::placeOf)
            }
            // Null when the system could not take it, which a busy emulator may do.
            val shot = instrumentation.uiAutomation.takeScreenshot()
            val found = try {
                shot != null && place?.let { it.intersect(0, 0, shot.width, shot.height) && shot.seen(it) } == true
            } finally {
                shot?.recycle()
            }
            if (found) return
            if (SystemClock.elapsedRealtime() > deadline) throw AssertionError("never saw $what")
            SystemClock.sleep(SAMPLE_MS)
        }
    }

    private fun surfaceIn(view: View): SurfaceView? = when (view) {
        is SurfaceView -> view
        is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { surfaceIn(view.getChildAt(it)) }
        else -> null
    }

    private fun placeOf(view: View): Rect {
        val (x, y) = IntArray(2).also(view::getLocationOnScreen)
        return Rect(x, y, x + view.width, y + view.height)
    }

    internal companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun engines() = EVERY_ENGINE

        private const val ROUNDS = 12
        private const val TIMEOUT_MS = 20_000L
        private const val SAMPLE_MS = 250L
        private const val WHITE = 220
        private const val COLOURED = 160
    }
}
