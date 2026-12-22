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
 * The list of 10 000 channels scrolled as a remote does: Down held, the next groups, then Up held back to where it began, the frames
 * of the app over all that, with a stream playing in the window beside the list, the usual case and the slower one: the list alone
 * is no slower. Nothing is budgeted: the figures are read from the summary. The list and the keys are those a viewer has; no screen
 * layout is relied on.
 */
@RunWith(AndroidJUnit4::class)
class ChannelListScrollBenchmark {

    @get:Rule
    val benchmark = MacrobenchmarkRule()

    private val source = LocalSource()

    @After
    fun stopServing() = source.close()

    @Test
    fun scrollOfTheListWithAStreamInTheWindow() {
        var isReady = false
        benchmark.measureRepeated(
            packageName = PACKAGE,
            metrics = listOf(FrameTimingMetric()),
            iterations = ITERATIONS,
            setupBlock = {
                if (!isReady) {
                    importList(source.longListAddress, By.textStartsWith(LocalSource.LONG_LIST_NAME))
                    // The channels are classified, and the list made again, before the first scroll.
                    Thread.sleep(SETTLE_MS)
                    // OK on the channel the list is on plays it in the window, the list staying as it is.
                    device.pressDPadCenter()
                    Thread.sleep(PLAY_MS)
                    isReady = true
                }
            },
        ) { scroll() }
    }

    /** Down along the first group and on, two groups ahead, then back up as far: the list ends where it began. */
    private fun MacrobenchmarkScope.scroll() {
        holdKey(KeyEvent.KEYCODE_DPAD_DOWN, STEPS)
        repeat(GROUPS) { jumpGroup(KeyEvent.KEYCODE_CHANNEL_UP) }
        holdKey(KeyEvent.KEYCODE_DPAD_DOWN, STEPS)
        holdKey(KeyEvent.KEYCODE_DPAD_UP, STEPS)
        repeat(GROUPS) { jumpGroup(KeyEvent.KEYCODE_CHANNEL_DOWN) }
        holdKey(KeyEvent.KEYCODE_DPAD_UP, STEPS)
    }

    private fun MacrobenchmarkScope.jumpGroup(key: Int) {
        device.pressKeyCode(key)
        Thread.sleep(GROUP_MS)
    }

    private companion object {
        const val ITERATIONS = 3
        const val STEPS = 60
        const val GROUPS = 2
        const val GROUP_MS = 400L
        const val SETTLE_MS = 20_000L
        const val PLAY_MS = 5_000L
    }
}
