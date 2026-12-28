package io.github.zimbrel.qorvel.mobile

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.performClick
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import java.time.Duration
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSystemClock

/** The settings of the playback, held to by the app: how long it plays untouched, and its small window. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w360dp-h1200dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class PlaybackSettingsTogetherTest : OpenedAppTest() {
    private fun press(text: String) {
        compose.onNode(hasText(text) and hasClickAction()).performClick()
        compose.waitForIdle()
    }

    /** The time passes for the device as for the screens. */
    private fun waits(time: Duration) {
        ShadowSystemClock.advanceBy(time)
        compose.mainClock.advanceTimeBy(1_100)
        ShadowLooper.idleMainLooper(20, TimeUnit.MILLISECONDS)
        compose.waitForIdle()
    }

    private fun isWarned() = "Still there?" in words()

    @Test
    fun playbackStopsAfterFourHoursThatNobodyTouched() {
        watch()
        waits(Duration.ofMinutes(239))
        assertFalse(isWarned())
        waits(Duration.ofSeconds(70))
        waitFor("it is said") { compose.mainClock.advanceTimeBy(200); isWarned() }
        press("Touch the screen to go on.")
        waitFor("a touch goes on") { compose.mainClock.advanceTimeBy(200); !isWarned() }
        waits(Duration.ofMinutes(3))
        assertFalse(system.wentBehind)
        assertEquals(PlaybackState.Playing, engine.state.value)

        waits(Duration.ofMinutes(237))
        waitFor("it is said again") { compose.mainClock.advanceTimeBy(200); isWarned() }
        waits(Duration.ofSeconds(61))
        waitFor("the app goes behind") { compose.mainClock.advanceTimeBy(200); system.wentBehind }
        controller.pause().stop()
        assertNull(graph.live.session)
    }

    @Test
    fun theSettingsOfThePlaybackAreHeldTo() {
        watch()
        waitFor("the small window may open") { opensByItself }
        goTo("Settings")
        waitFor("the settings") { "Playback" in words() }
        press("Playback")
        waitFor("they are read") { "On" in words() }
        press("Small window")
        waitFor("turned off") { "On" !in words() }
        press("Automatic stop")
        compose.onNode(hasText("Off") and isSelectable()).performClick()
        waitFor("never") { compose.onAllNodes(isSelected() and hasText("Off")).fetchSemanticsNodes().isNotEmpty() }
        goTo("TV")
        waitFor("it plays") { engine.state.value == PlaybackState.Playing }
        moment()
        assertFalse("the small window stays shut", opensByItself)
        waits(Duration.ofHours(30))
        waits(Duration.ofMinutes(2))
        assertFalse(isWarned())
        assertFalse(system.wentBehind)
    }

    @Test
    @Config(sdk = [24])
    fun beforeAndroid8NoSmallWindowIsOffered() {
        watch()
        goTo("Settings")
        waitFor("the settings") { "Playback" in words() }
        press("Playback")
        moment()
        assertFalse("${words()}", "Small window" in words())
    }
}
