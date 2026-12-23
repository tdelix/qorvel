package io.github.zimbrel.qorvel.mobile

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import java.time.Duration
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSystemClock

/** The list changed from its menus and the settings of the playback, through the screens of the app. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w360dp-h1200dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class EditsTogetherTest : OpenedAppTest() {
    private fun listed(name: String) = words().any { it.startsWith("Actions for") && name in it }

    private fun press(text: String) {
        compose.onNode(hasText(text) and hasClickAction()).performClick()
        compose.waitForIdle()
    }

    @Test
    fun aChannelIsHiddenTakenBackHiddenAgainAndShownFromTheSettings() {
        watch()
        openMenuOf("Channel 2")
        compose.onNode(hasText("Hide", substring = true) and hasText("Channel 2", substring = true)).performClick()
        waitFor("it is gone, and told") { !listed("Channel 2") && words().any { it.startsWith("Channel hidden") && "Channel 2" in it } }
        press("Undo")
        waitFor("it is back") { listed("Channel 2") && "Undone" in words() }
        assertFalse("not taken back in turn", "Undo" in words())

        openMenuOf("Channel 2")
        compose.onNode(hasText("Hide", substring = true) and hasText("Channel 2", substring = true)).performClick()
        waitFor("it is gone") { !listed("Channel 2") }
        goTo("Settings")
        waitFor("the settings") { "Hidden items" in words() }
        press("Hidden items")
        waitFor("it is named") { "Show again" in words() && "Channel 2" in words() }
        press("Channel 2")
        waitFor("nothing is hidden") { "Nothing is hidden." in words() }
        goTo("TV")
        waitFor("it is back") { listed("Channel 2") }
        assertEquals("the channel that plays was left alone", 1, engine.preparations)
    }

    @Test
    fun aGroupIsMadeWithAChannelAndAChannelIsRenamed() {
        watch()
        openMenuOf("Channel 3")
        press("New group with this channel")
        waitFor("its name is asked for") { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction()).performTextReplacement(" Mine ")
        press("Save")
        waitFor("the group is there") { listed("Mine") }

        openMenuOf("Channel 2")
        press("Rename")
        waitFor("its name is asked for") { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction()).performTextReplacement("Another")
        press("Save")
        waitFor("the new name") { listed("Another") && !listed("Channel 2") }

        openMenuOf("Another")
        press("Rename")
        waitFor("the way back") { compose.onAllNodes(hasText("Original name")).fetchSemanticsNodes().isNotEmpty() }
        press("Original name")
        waitFor("the name of before") { listed("Channel 2") }
    }

    @Test
    fun whatAMenuIsOfIsSaidToTheScreenReader() {
        watch()
        waitFor("the list") { listed("Channel 1") }
        val row = compose.onNode(hasText("Channel 1") and hasClickAction()).fetchSemanticsNode().config
        assertTrue("${row[SemanticsActions.OnLongClick].label}", row[SemanticsActions.OnLongClick].label.orEmpty().let { it.startsWith("Actions for") && "Channel 1" in it })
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
        press("Continue in a small window")
        waitFor("turned off") { "On" !in words() }
        compose.onNode(hasText("Off") and isSelectable()).performClick()
        waitFor("never") { compose.onAllNodes(isSelected() and hasText("Off")).fetchSemanticsNodes().isNotEmpty() }
        goTo("TV")
        waitFor("it plays") { engine.state.value == PlaybackState.Playing && listed("Channel 1") }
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
        assertFalse("${words()}", "Continue in a small window" in words())
    }
    @Test fun again0() = aGroupIsMadeWithAChannelAndAChannelIsRenamed()
    @Test fun again1() = aGroupIsMadeWithAChannelAndAChannelIsRenamed()
    @Test fun again2() = aGroupIsMadeWithAChannelAndAChannelIsRenamed()
    @Test fun again3() = aGroupIsMadeWithAChannelAndAChannelIsRenamed()
    @Test fun again4() = aGroupIsMadeWithAChannelAndAChannelIsRenamed()
    @Test fun again5() = aGroupIsMadeWithAChannelAndAChannelIsRenamed()
    @Test fun again6() = aGroupIsMadeWithAChannelAndAChannelIsRenamed()
    @Test fun again7() = aGroupIsMadeWithAChannelAndAChannelIsRenamed()
    @Test fun again8() = aGroupIsMadeWithAChannelAndAChannelIsRenamed()
    @Test fun again9() = aGroupIsMadeWithAChannelAndAChannelIsRenamed()
    @Test fun again10() = aGroupIsMadeWithAChannelAndAChannelIsRenamed()
    @Test fun again11() = aGroupIsMadeWithAChannelAndAChannelIsRenamed()
}
