package io.github.zimbrel.qorvel.tv.device

import android.app.Activity
import androidx.activity.ComponentActivity
import io.github.zimbrel.qorvel.core.device.LevelProposals
import io.github.zimbrel.qorvel.core.device.RenderLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import kotlin.time.Clock

/** The measure runs only when the frames are wanted and the screen is in front. */
@RunWith(RobolectricTestRunner::class)
class JankWatchTest {

    private class Tracker : FrameTracker {
        val enabled = mutableListOf<Boolean>()
        override fun enable(isEnabled: Boolean) {
            enabled += isEnabled
        }

        val isOn get() = enabled.lastOrNull() == true
    }

    private val proposals = LevelProposals(Clock.System).apply { setLevel(RenderLevel.STANDARD) }
    private val trackers = mutableListOf<Tracker>()
    private val watch = JankWatch(proposals) { Tracker().also(trackers::add) }

    private fun activity(): Activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()

    @Test
    fun theMeasureRunsWhileTheScreenIsInFrontAndStopsWhenItIsLeft() {
        val screen = activity()

        watch.onActivityStarted(screen)
        assertTrue(trackers.single().isOn)

        watch.onActivityStopped(screen)
        assertFalse(trackers.single().isOn)
    }

    @Test
    fun theMeasureStopsWhileSomethingPlaysAndComesBackAfterwards() {
        val screen = activity()
        watch.onActivityStarted(screen)

        proposals.setPlaying(true)
        watch.refresh()
        assertFalse(trackers.single().isOn)

        proposals.setPlaying(false)
        watch.refresh()
        assertTrue(trackers.single().isOn)
    }

    @Test
    fun theMeasureStaysOffAtTheLightestLevelAndWhileARefusalSleeps() {
        val screen = activity()
        proposals.setLevel(RenderLevel.LIGHT)
        watch.onActivityStarted(screen)
        assertFalse(trackers.single().isOn)

        proposals.setLevel(RenderLevel.RICH)
        proposals.refuse()
        watch.refresh()
        assertFalse(trackers.single().isOn)
    }

    @Test
    fun aScreenThatIsNotInFrontIsNotMeasuredWhateverIsWanted() {
        val screen = activity()
        watch.onActivityStarted(screen)
        watch.onActivityStopped(screen)

        watch.refresh()

        assertFalse(trackers.single().isOn)
    }

    @Test
    fun oneTrackerServesTheSameWindowAndANewWindowGetsItsOwn() {
        val first = activity()
        watch.onActivityStarted(first)
        watch.onActivityStopped(first)
        watch.onActivityStarted(first)
        assertEquals(1, trackers.size)

        watch.onActivityStarted(activity())
        assertEquals(2, trackers.size)
    }

    @Test
    fun aTrackerThatCannotBeMadeLeavesTheAppRunningUnmeasured() {
        val failing = JankWatch(proposals) { error("no frame metrics on this device") }

        failing.onActivityStarted(activity())
        failing.refresh()
        failing.onActivityStopped(activity())

        assertTrue(proposals.isWanted())
    }
}
