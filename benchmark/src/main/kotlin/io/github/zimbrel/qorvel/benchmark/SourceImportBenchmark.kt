package io.github.zimbrel.qorvel.benchmark

import android.os.SystemClock
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.TraceSectionMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The import of a list of 10 000 channels, from OK on Load until the list shows, on the app's first launch each time: the list is read,
 * its columns sealed in the process, written to the database, the channels classified. The frames of the app over the same time tell
 * whether its screen ran smoothly, and the sections of the trace where the time goes. Budgets: benchmark/budgets.tsv.
 */
@OptIn(ExperimentalMetricApi::class)
@RunWith(AndroidJUnit4::class)
class SourceImportBenchmark {

    @get:Rule
    val benchmark = MacrobenchmarkRule()

    private val source = LocalSource()

    @After
    fun stopServing() = source.close()

    @Test
    fun importOfTenThousandChannels() {
        val taken = Taken()
        benchmark.measureRepeated(
            packageName = PACKAGE,
            metrics = listOf(taken, FrameTimingMetric()) + SECTIONS.map { TraceSectionMetric(it, TraceSectionMetric.Mode.Sum) },
            iterations = ITERATIONS,
            setupBlock = {
                openForm()
                typeAddress(source.longListAddress)
            },
        ) {
            val start = SystemClock.elapsedRealtime()
            device.pressDPadCenter()
            device.awaitScreen("the list", IMPORT_MS, FINE_POLL_MS) { hasObject(By.textStartsWith(LocalSource.LONG_LIST_NAME)) }
            taken.record("importMs" to (SystemClock.elapsedRealtime() - start).toDouble())
        }
    }

    private companion object {
        /** What the app marks in the system trace on the way, in that order; the download and the second reading of the list are the rest. */
        val SECTIONS = listOf(
            "M3uReader.count", "ChannelStore.seal", "ChannelStore.stage", "ChannelStore.commit",
            "ChannelClassifier.open", "ChannelClassifier.read", "ChannelClassifier.detect", "ChannelClassifier.shared", "ChannelClassifier.write",
            "EffectiveList.compute", "EffectiveList.read", "ChannelLists.of",
        )
        const val ITERATIONS = 5
        const val IMPORT_MS = 180_000L
        const val FINE_POLL_MS = 100L
    }
}
