package io.github.zimbrel.qorvel.benchmark

import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The cold start of the reduced app on a list already imported, as a viewer opens it every evening: from the launch to the
 * first image (timeToInitialDisplayMs, the brand's dial), and to the list (timeToFullDisplayMs, where the system traces it).
 * Budgets: benchmark/budgets.tsv.
 */
@RunWith(AndroidJUnit4::class)
class ColdStartBenchmark {

    @get:Rule
    val benchmark = MacrobenchmarkRule()

    private val source = LocalSource()

    @After
    fun stopServing() = source.close()

    /** An APK whose versionCode ends in 9 never asks for an update: no dialog comes over a measure. */
    @Test
    fun theMeasuredBuildNeverAsksForAnUpdate() {
        val packages = InstrumentationRegistry.getInstrumentation().targetContext.packageManager
        // The low 32 bits, all of it below the versionCodeMajor of Android 9, which this app never sets.
        @Suppress("DEPRECATION")
        val versionCode = packages.getPackageInfo(PACKAGE, 0).versionCode
        assertEquals(X86_BENCH_DIGIT, versionCode % 10)
    }

    @Test
    fun coldStartOnAnImportedList() {
        var imported = false
        benchmark.measureRepeated(
            packageName = PACKAGE,
            metrics = listOf(StartupTimingMetric()),
            startupMode = StartupMode.COLD,
            iterations = ITERATIONS,
            setupBlock = {
                if (!imported) {
                    importList(source.listAddress)
                    imported = true
                }
                pressHome()
            },
        ) {
            startActivityAndWait()
            check(device.wait(Until.hasObject(By.text(LocalSource.FIRST_CHANNEL)), LIST_MS)) { "The list did not show within $LIST_MS ms" }
        }
    }

    private companion object {
        const val ITERATIONS = 10
        const val X86_BENCH_DIGIT = 9
        const val LIST_MS = 30_000L
    }
}
