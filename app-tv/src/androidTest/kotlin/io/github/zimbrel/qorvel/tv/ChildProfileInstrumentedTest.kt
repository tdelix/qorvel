package io.github.zimbrel.qorvel.tv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.rules.Timeout
import org.junit.runner.RunWith

/** With the production engine, the picture of the streams, one colour over the whole of it, being looked for in screenshots. */
@RunWith(AndroidJUnit4::class)
class ChildProfileInstrumentedTest : ChildProfileContract() {

    /** Over the whole of a test: the limit the runner is given leaves out what opens the app and what closes it. */
    @get:Rule(order = -1)
    val limit: Timeout = Timeout.millis(TEST_MS)

    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    override val context: Context get() = instrumentation.targetContext

    override fun awaitPicture() {
        val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
        var seen = 0
        while (screen()?.also { seen++ }?.hasPicture() != true) {
            if (SystemClock.elapsedRealtime() > deadline) throw AssertionError("the picture never shows, $seen screenshots taken")
            goOn(SAMPLE_MS)
            SystemClock.sleep(SAMPLE_MS)
        }
    }

    override fun assertNoPicture() {
        // The screen shows what the app drew a few frames later, the more so on an emulator that draws without a GPU: what the test
        // waited for may not be on it yet. That it is in the very frame that blocks is the JVM's to tell (LiveScreenTest).
        val drawn = SystemClock.elapsedRealtime() + DRAWN_MS
        while (screen()?.hasPicture() != false) {
            if (SystemClock.elapsedRealtime() > drawn) throw AssertionError("a picture shows")
            goOn(SAMPLE_MS)
            SystemClock.sleep(SAMPLE_MS)
        }
        // Long enough for a first picture to be decoded, had the stream been asked for.
        val end = SystemClock.elapsedRealtime() + WATCHED_MS
        var seen = 0
        while (SystemClock.elapsedRealtime() < end || seen == 0) {
            if (SystemClock.elapsedRealtime() > end + TIMEOUT_MS) throw AssertionError("no screenshot can be taken")
            screen()?.let {
                assertFalse("a picture shows", it.hasPicture())
                seen++
            }
            goOn(SAMPLE_MS)
            SystemClock.sleep(SAMPLE_MS)
        }
    }

    /** Null when the system could not take it, which a busy emulator may do. */
    private fun screen(): Bitmap? = instrumentation.uiAutomation.takeScreenshot()

    /** Whether the plain red or green of the streams fills a good part of the screen, or of its corner: no text nor colour of the app is like it. */
    private fun Bitmap.hasPicture(): Boolean {
        val step = width / SAMPLES_ACROSS
        val lit = (0 until height step step).sumOf { y -> (0 until width step step).count { x -> isOfAStream(getPixel(x, y)) } }
        recycle()
        return lit >= ENOUGH
    }

    private fun isOfAStream(pixel: Int): Boolean {
        val (red, green, blue) = listOf(Color.red(pixel), Color.green(pixel), Color.blue(pixel))
        return blue <= DARK && ((red >= BRIGHT && green <= DARK) || (green >= BRIGHT && red <= DARK))
    }

    companion object {
        /**
         * The app is walked through with the keys alone, over what a TV has room for. A smaller screen cannot be given that size by
         * `wm size`: Android 7 stops at twice its own, and then takes no screenshot larger than it.
         */
        @BeforeClass
        @JvmStatic
        fun onATv() {
            val metrics = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics
            val (width, height) = (metrics.widthPixels / metrics.density) to (metrics.heightPixels / metrics.density)
            Log.i(STEP_TAG, "a screen of $width x $height dp")
            assertTrue("The screen of a TV is needed, 960 x 540 dp, not $width x $height", width >= TV_WIDTH_DP && height in TV_HEIGHT_DP..width)
        }

        /** Less what the bars of the system may take. */
        private const val TV_WIDTH_DP = 900f
        private const val TV_HEIGHT_DP = 480f
        private const val TEST_MS = 240_000L
        private const val TIMEOUT_MS = 20_000L
        private const val WATCHED_MS = 2_000L

        /** How late the screen may show what the app drew: a few frames, slow ones. */
        private const val DRAWN_MS = 1_000L
        private const val SAMPLE_MS = 100L
        private const val SAMPLES_ACROSS = 96
        private const val ENOUGH = 40
        private const val BRIGHT = 150
        private const val DARK = 90
    }
}
