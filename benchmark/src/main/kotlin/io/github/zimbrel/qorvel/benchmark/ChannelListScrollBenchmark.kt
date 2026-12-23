package io.github.zimbrel.qorvel.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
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
    fun scrollOfTheListWithAStreamInTheWindow() = benchmark.measureListScroll(source)
}

/** [compilation]: as for [measureGuideScroll]. */
internal fun MacrobenchmarkRule.measureListScroll(source: LocalSource, compilation: CompilationMode = CompilationMode.DEFAULT) {
    var isReady = false
    measureRepeated(
        packageName = PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        compilationMode = compilation,
        iterations = ITERATIONS,
        setupBlock = {
            if (!isReady) {
                importList(source.longListAddress, By.textStartsWith(LocalSource.LONG_LIST_NAME))
                // The channels are classified, and the list made again, before the first scroll.
                Thread.sleep(SETTLE_MS)
                playInTheWindow()
                isReady = true
            }
        },
    ) { scrollList() }
}

private const val ITERATIONS = 3
private const val SETTLE_MS = 20_000L
