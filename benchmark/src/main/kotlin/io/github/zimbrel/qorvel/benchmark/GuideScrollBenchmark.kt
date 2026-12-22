package io.github.zimbrel.qorvel.benchmark

import android.view.KeyEvent
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The grid of the guide of 1 000 channels over 7 days, scrolled as a remote does, with a stream playing in the window over it, the
 * usual case: down the channels, on by groups, along the time (the window slides, then the days jump), then back to where it began.
 * The frames of the app over all that; no more than 5 % of them may take longer than two frames of a 60 Hz screen. The grid is
 * reached by the Guide key from the list, as a viewer does. Budgets: benchmark/budgets.tsv.
 */
@RunWith(AndroidJUnit4::class)
class GuideScrollBenchmark {

    @get:Rule
    val benchmark = MacrobenchmarkRule()

    private val source = LocalSource()

    @After
    fun stopServing() = source.close()

    @Test
    fun scrollOfTheGuide() {
        // Made before the first iteration: the app is not to wait for it.
        check(source.guide.isNotEmpty())
        var isReady = false
        benchmark.measureRepeated(
            packageName = PACKAGE,
            metrics = listOf(FrameTimingMetric()),
            iterations = ITERATIONS,
            setupBlock = {
                if (!isReady) {
                    openForm()
                    typeAddress(source.guidedListAddress)
                    device.pressDPadCenter()
                    // The guide is added and read once the list is in; the programmes of the first channel are by the list.
                    device.awaitScreen("the programmes of the guide", LIST_MS + GUIDE_MS, POLL_MS) { hasObject(By.textStartsWith(LocalSource.PROGRAMME_NAME)) }
                    Thread.sleep(SETTLE_MS)
                    // OK on the channel the list is on plays it in the window; the grid opens on it.
                    device.pressDPadCenter()
                    Thread.sleep(PLAY_MS)
                    device.pressKeyCode(KeyEvent.KEYCODE_GUIDE)
                    // The list shows the programme on air beside each channel; the grid shows several of the same channel.
                    device.awaitScreen("the grid of the guide", SCREEN_MS, POLL_MS) { findObjects(By.textStartsWith(SECOND_CHANNEL_PROGRAMME)).size > 1 }
                    Thread.sleep(SETTLE_MS)
                    isReady = true
                }
            },
        ) { scroll() }
    }

    /** Down the channels, on two groups, along the time and back, then up as far: the grid ends where it began. */
    private fun MacrobenchmarkScope.scroll() {
        holdKey(KeyEvent.KEYCODE_DPAD_DOWN, STEPS)
        repeat(GROUPS) { jumpGroup(KeyEvent.KEYCODE_CHANNEL_UP) }
        holdKey(KeyEvent.KEYCODE_DPAD_RIGHT, TIME_STEPS)
        holdKey(KeyEvent.KEYCODE_DPAD_LEFT, TIME_STEPS)
        repeat(GROUPS) { jumpGroup(KeyEvent.KEYCODE_CHANNEL_DOWN) }
        holdKey(KeyEvent.KEYCODE_DPAD_UP, STEPS)
    }

    private fun MacrobenchmarkScope.jumpGroup(key: Int) {
        device.pressKeyCode(key)
        Thread.sleep(GROUP_MS)
    }

    private companion object {
        const val ITERATIONS = 3
        const val STEPS = 80

        /** Held longer than the guide waits to jump a day, which is then crossed more than once. */
        const val TIME_STEPS = 80
        const val GROUPS = 2
        const val GROUP_MS = 400L
        const val SETTLE_MS = 5_000L
        const val PLAY_MS = 5_000L
        const val LIST_MS = 180_000L
        const val GUIDE_MS = 600_000L
        const val SCREEN_MS = 30_000L
        val SECOND_CHANNEL_PROGRAMME = "${LocalSource.PROGRAMME_NAME}2."
    }
}
