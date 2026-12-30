package io.github.zimbrel.qorvel.benchmark

import android.os.SystemClock
import android.util.Log
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The import of a guide of 1 000 channels over 7 days (some 160 000 programmes), which the list of those channels announces: the app
 * adds it once the list is in, and reads it by itself. Timed from the list on the screen to the programme of the first channel on
 * it, the matching of the channels with the guide, twice, included; the Java heap of the app is read all that time. Then a second
 * import of the same guide, asked for from the screen of the sources, which clears the former content. Budgets: benchmark/budgets.tsv.
 */
@OptIn(ExperimentalMetricApi::class)
@RunWith(AndroidJUnit4::class)
class GuideImportBenchmark {

    @get:Rule
    val benchmark = MacrobenchmarkRule()

    private val source = LocalSource()

    private lateinit var heap: HeapSampler

    @After
    fun stopServing() = source.close()

    @Test
    fun importOfTheGuide() = measure { taken ->
        device.pressDPadCenter()
        // The guide is added and read once the list is in: the list is up before the guide.
        device.awaitScreen("the list", LIST_MS, POLL_MS) { hasObject(By.textStartsWith(LocalSource.LONG_LIST_NAME)) }
        val start = SystemClock.elapsedRealtime()
        val atRest = heap.mark()
        device.awaitScreen("the programmes of the guide", GUIDE_MS, POLL_MS) { hasObject(By.textStartsWith(LocalSource.PROGRAMME_NAME)) }
        taken.record("guideImportMs" to (SystemClock.elapsedRealtime() - start).toDouble(), "javaHeapMaxMb" to heap.peak(), "javaHeapAtRestMb" to atRest)
    }

    @Test
    fun secondImportOfTheSameGuide() = measure(
        SECOND_ITERATIONS,
        // The first import is the setup: the guide is in when the iteration starts.
        beforeIteration = {
            device.pressDPadCenter()
            device.awaitScreen("the programmes of the guide", LIST_MS + GUIDE_MS, POLL_MS) { hasObject(By.textStartsWith(LocalSource.PROGRAMME_NAME)) }
            // What follows an import (the matches written, the lists made) is over.
            Log.i(TAG, "first import done")
            Thread.sleep(SETTLE_MS)
        },
    ) { taken ->
        openGuideOfTheSources()
        Log.i(TAG, "guide ready to be updated")
        val atRest = heap.mark()
        val start = SystemClock.elapsedRealtime()
        device.pressDPadCenter()
        device.awaitScreen("the guide updating", ASKED_MS, FINE_POLL_MS) { hasObject(By.textStartsWith(UPDATING)) }
        Log.i(TAG, "guide updating after ${SystemClock.elapsedRealtime() - start} ms")
        device.awaitScreen("the guide updated", SECOND_MS, POLL_MS) { !hasObject(By.textStartsWith(UPDATING)) }
        taken.record("guideImportMs" to (SystemClock.elapsedRealtime() - start).toDouble(), "javaHeapMaxMb" to heap.peak(), "javaHeapAtRestMb" to atRest)
    }

    private fun measure(iterations: Int = ITERATIONS, beforeIteration: MacrobenchmarkScope.() -> Unit = {}, gesture: MacrobenchmarkScope.(Taken) -> Unit) {
        val taken = Taken()
        // Made before the first iteration: the app is not to wait for it.
        check(source.guide.isNotEmpty())
        try {
            benchmark.measureRepeated(
                packageName = PACKAGE,
                metrics = listOf(taken),
                iterations = iterations,
                setupBlock = {
                    // Not before Macrobenchmark has the device: it connects it its own way.
                    if (!::heap.isInitialized) heap = HeapSampler(PACKAGE) { device.executeShellCommand(it) }
                    openForm()
                    typeAddress(source.guidedListAddress)
                    beforeIteration()
                },
            ) { gesture(taken) }
        } finally {
            if (::heap.isInitialized) heap.close()
        }
    }

    /**
     * From the list on its channels: two keys Left reach the rail (the column of the groups, then what is on its left), Up twice its last
     * entry, the settings, then the section of the profiles and of the sources, its second entry, the guide under the source on the left, and
     * its first line, which updates it. The remote is followed by what each screen shows: the focus of a screen of Compose is not told.
     */
    private fun MacrobenchmarkScope.openGuideOfTheSources() {
        repeat(2) { keyThen(UiDevice::pressDPadLeft) }
        // Past the profile, which is first.
        repeat(2) { keyThen(UiDevice::pressDPadUp) }
        keyThen(UiDevice::pressDPadCenter)
        device.awaitScreen("the settings", ASKED_MS) { hasObject(By.text(PEOPLE)) }
        repeat(PEOPLE_SECTION) { keyThen(UiDevice::pressDPadDown) }
        device.awaitScreen("the profiles and the sources", ASKED_MS) { hasObject(By.text(SOURCES)) }
        keyThen(UiDevice::pressDPadRight)
        keyThen(UiDevice::pressDPadDown)
        keyThen(UiDevice::pressDPadCenter)
        device.awaitScreen("the sources", ASKED_MS) { hasObject(By.text(ADD_GUIDE)) }
        keyThen(UiDevice::pressDPadDown)
        device.awaitScreen("the guide", ASKED_MS) { hasObject(By.text(UPDATE_NOW)) }
        keyThen(UiDevice::pressDPadCenter)
    }

    private fun MacrobenchmarkScope.keyThen(key: UiDevice.() -> Boolean) {
        device.key()
        Thread.sleep(KEY_MS)
    }

    private companion object {
        const val ITERATIONS = 3
        const val SECOND_ITERATIONS = 2
        const val PEOPLE = "Profiles and sources"
        const val ADD_GUIDE = "Add a guide"
        /** Playback, Organise, List and guide, Appearance, Buttons and gestures, then the profiles. */
        const val PEOPLE_SECTION = 5
        const val SOURCES = "Sources and guides"
        const val UPDATE_NOW = "Update now"
        const val UPDATING = "Updating"
        const val KEY_MS = 600L
        const val SETTLE_MS = 10_000L
        const val LIST_MS = 180_000L
        const val GUIDE_MS = 600_000L
        const val SECOND_MS = 300_000L
        const val TAG = "GuideBench"
        const val ASKED_MS = 15_000L
        const val FINE_POLL_MS = 100L
    }
}
