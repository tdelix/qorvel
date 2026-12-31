package io.github.zimbrel.qorvel.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.TraceSectionMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The grid of the guide of 1 000 channels over 7 days, scrolled as a remote does, with a stream playing in the window over it, the
 * usual case: down the channels, on by groups, along the time (the window slides, then the days jump), then back to where it began.
 * The frames of the app over all that; no more than 5 % of them may take longer than two frames of a 60 Hz screen. The grid is
 * reached by the Guide key from the list, as a viewer does. The longest read of a window of the grid (9 lines over 3 hours) is timed too,
 * by the section the app marks around it. Budgets: benchmark/budgets.tsv.
 */
@OptIn(ExperimentalMetricApi::class)
@RunWith(AndroidJUnit4::class)
class GuideScrollBenchmark {

    @get:Rule
    val benchmark = MacrobenchmarkRule()

    private val source = LocalSource()

    @After
    fun stopServing() = source.close()

    @Test
    fun scrollOfTheGuide() = benchmark.measureGuideScroll(source)
}

/** [compilation]: how much of the app is compiled ahead; by default from the profile its APK carries, as on a device after a while. */
@OptIn(ExperimentalMetricApi::class)
internal fun MacrobenchmarkRule.measureGuideScroll(source: LocalSource, compilation: CompilationMode = CompilationMode.DEFAULT) {
    // Made before the first iteration: the app is not to wait for it.
    check(source.guide.isNotEmpty())
    var isReady = false
    measureRepeated(
        packageName = PACKAGE,
        metrics = listOf(FrameTimingMetric(), TraceSectionMetric(WINDOW_SECTION, TraceSectionMetric.Mode.Max)),
        compilationMode = compilation,
        iterations = ITERATIONS,
        setupBlock = {
            if (!isReady) {
                openForm()
                importGuidedList(source)
                playInTheWindow()
                openGuide()
                isReady = true
            }
        },
    ) { scrollGuide() }
}

private const val ITERATIONS = 3
private const val WINDOW_SECTION = "GuideWindow.read"
