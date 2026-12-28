package io.github.zimbrel.qorvel.benchmark

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What the baseline profile of the APK brings to the cold start and to the scrolls: nothing compiled ahead, then compiled from the
 * profile, which must be there. Run on demand, never with the bench, for the time it takes:
 * -Pandroid.testInstrumentationRunnerArguments.compareProfile=true, and class= this one. Over an APK built without
 * app-tv/src/main/baseline-prof.txt, it tells what the profiles of the libraries bring alone.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileComparison {

    @get:Rule
    val benchmark = MacrobenchmarkRule()

    private val source by lazy { LocalSource() }

    @Before
    fun onDemandOnly() = assumeTrue(InstrumentationRegistry.getArguments().getString("compareProfile") == "true")

    @After
    fun stopServing() = source.close()

    @Test
    fun coldStartWithoutProfile() = benchmark.measureColdStart(source, WITHOUT)

    @Test
    fun coldStartWithProfile() = benchmark.measureColdStart(source, WITH)

    @Test
    fun listScrollWithoutProfile() = benchmark.measureListScroll(source, WITHOUT)

    @Test
    fun listScrollWithProfile() = benchmark.measureListScroll(source, WITH)

    @Test
    fun guideScrollWithoutProfile() = benchmark.measureGuideScroll(source, WITHOUT)

    @Test
    fun guideScrollWithProfile() = benchmark.measureGuideScroll(source, WITH)

    private companion object {
        val WITHOUT = CompilationMode.None()
        val WITH = CompilationMode.Partial(BaselineProfileMode.Require)
    }
}
