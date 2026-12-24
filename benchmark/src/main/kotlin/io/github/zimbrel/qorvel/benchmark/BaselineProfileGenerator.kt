package io.github.zimbrel.qorvel.benchmark

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Writes the baseline profile of the app: what it runs from its first launch and import to a cold start on its list, the list scrolled,
 * a channel played, the guide scrolled and the sheet of a programme read, the groups, the rail and Films. Android compiles that ahead instead of interpreting it at first. Run by
 * .github/scripts/run-profile.sh on a fresh Android 13 emulator, the oldest that gives a profile without root, over the build R8 left
 * alone: the names are those of the code, and the build of an APK rewrites them to what R8 made of them. Never part of the bench, on Android 7.
 */
@SdkSuppress(minSdkVersion = 33)
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val profile = BaselineProfileRule()

    private val source = LocalSource()

    @After
    fun stopServing() = source.close()

    @Test
    fun generate() {
        // Made before the first iteration: the app is not to wait for it.
        check(source.guide.isNotEmpty())
        // The profile adds up over the iterations; what the runtime samples differs a little each time, so they may never be all alike.
        profile.collect(packageName = PACKAGE, maxIterations = ITERATIONS, stableIterations = 2) {
            if (iteration == 1) {
                // Never cleared: the app would then add the profile its own APK carries, that of the libraries, to the one collected.
                openFirstForm()
                importGuidedList(source)
            }
            startOnTheList()
            playInTheWindow()
            openGuide()
            scrollGuide()
            openTheSheet()
            startOnTheList()
            // Last: on a list this short it does not end on the channel it began on, the one the grid is looked for at.
            scrollList()
            openTheGroupsTheRailAndTheFilms()
        }
    }

    private fun MacrobenchmarkScope.startOnTheList() {
        killProcess()
        pressHome()
        startActivityAndWait()
        awaitProgrammes(START_MS)
    }

    private companion object {
        const val ITERATIONS = 5
        const val START_MS = 60_000L
    }
}
