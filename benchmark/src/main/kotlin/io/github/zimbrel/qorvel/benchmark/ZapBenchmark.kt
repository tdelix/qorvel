package io.github.zimbrel.qorvel.benchmark

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.view.KeyEvent
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Zapping between two channels, one over HLS and one over TS, by the key of the next channel, each left playing for a moment. The
 * provider is to see one stream at a time all along. And the subtitles of the reduced app, which R8 could have taken away.
 * Budgets: benchmark/budgets.tsv.
 */
@OptIn(ExperimentalMetricApi::class)
@RunWith(AndroidJUnit4::class)
class ZapBenchmark {

    @get:Rule
    val benchmark = MacrobenchmarkRule()

    private val source = LocalSource()

    @After
    fun stopServing() = source.close()

    @Test
    fun zapOverTheLocalStreams() {
        var watching = false
        benchmark.measureRepeated(
            packageName = PACKAGE,
            metrics = listOf(ZapMetric()),
            iterations = ZAPS,
            setupBlock = {
                if (!watching) {
                    watchFirstChannel(source)
                    watching = true
                }
            },
        ) { zap() }
        assertEquals("streams open at once, as the provider sees them", 1, source.connections.most())
    }

    @Test
    fun subtitlesShowUnderR8() = MacrobenchmarkScope(PACKAGE, launchWithClearTask = true).run {
        // Without a choice of the profile, the subtitles are those of the captions of the device.
        device.executeShellCommand("settings put secure accessibility_captioning_enabled 1")
        device.executeShellCommand("settings put secure accessibility_captioning_locale fr")
        try {
            val (images, text) = LocalSource.SUBTITLED_CHANNELS.keys.toList()
            importList(source.subtitlesListAddress, By.text(images))
            openOnTheWholeScreen(images, other = text)
            awaitSubtitles(images)
            device.pressKeyCode(KeyEvent.KEYCODE_CHANNEL_UP)
            awaitSubtitles(text)
        } finally {
            killProcess()
            device.executeShellCommand("settings delete secure accessibility_captioning_enabled")
            device.executeShellCommand("settings delete secure accessibility_captioning_locale")
        }
    }

    /** White comes over the lower part of the picture of [channel], its banner put away, then goes while the picture stays. */
    private fun MacrobenchmarkScope.awaitSubtitles(channel: String) {
        // Its name is white too. It may be gone by itself already.
        if (device.awaitScreen(BANNER_MS, FINE_POLL_MS) { hasObject(By.textContains(channel)) }) device.pressBack()
        device.awaitScreen("$channel without its banner", SHOWN_MS, FINE_POLL_MS) { !hasObject(By.textContains(channel)) }
        device.awaitScreen("the subtitles of $channel", SHOWN_MS, FINE_POLL_MS) { seen { hasPicture(it) && hasWhite(it) } }
        device.awaitScreen("$channel without its subtitles", SHOWN_MS, FINE_POLL_MS) { seen { hasPicture(it) && !hasWhite(it) } }
    }

    /** Whether the screen is as [isAs] says, given the place of the square picture in its middle; false when it could not be taken. */
    private fun seen(isAs: Bitmap.(Rect) -> Boolean): Boolean {
        val shot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return false
        val left = (shot.width - shot.height) / 2
        return shot.isAs(Rect(left, 0, left + shot.height, shot.height)).also { shot.recycle() }
    }

    /** Red or blue, the colours of the streams, above its middle. */
    private fun Bitmap.hasPicture(place: Rect): Boolean {
        val pixel = getPixel(place.centerX(), place.height() / 4)
        return maxOf(Color.red(pixel), Color.blue(pixel)) > COLOURED && Color.green(pixel) < COLOURED / 2
    }

    private fun Bitmap.hasWhite(place: Rect): Boolean = (place.height() * 3 / 4 until place.bottom).any { y ->
        (place.left + place.width() / 4..place.left + place.width() * 3 / 4).any { x -> getPixel(x, y).isWhite() }
    }

    private fun Int.isWhite() = Color.red(this) > WHITE && Color.green(this) > WHITE && Color.blue(this) > WHITE

    private companion object {
        const val SHOWN_MS = 30_000L
        const val BANNER_MS = 3_000L
        const val WHITE = 220
        const val COLOURED = 160
    }
}
