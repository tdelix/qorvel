package io.github.zimbrel.qorvel.mobile

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import io.github.zimbrel.qorvel.ui.live.Touch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The list changed from its menus, through the screens of the app. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w360dp-h1200dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class EditsTogetherTest : OpenedAppTest() {
    /** The three channels are in one group, once the list is sorted too: by its name alone, the third would be of Thailand. */
    override val providerGroup = "FR| News"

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
        waitFor("the settings") { "Organise" in words() }
        press("Organise")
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
        openMenuOf("Channel 1")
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

    /** The channels in the order of the list, by their menus. */
    private fun order() = words().filter { it.startsWith("Actions for") && "Channel" in it }.map { said -> said.last { it.isDigit() } }.joinToString("")

    /** A button by what the screen reader says of it: a sign, or a short word, is all it shows. */
    private fun does(said: String) {
        compose.onNode(hasContentDescription(said) and hasClickAction()).assertIsEnabled().performClick()
        compose.waitForIdle()
    }

    private fun tick(name: String) {
        compose.onNode(hasText(name) and isToggleable()).performClick()
        compose.waitForIdle()
    }

    /** Two channels go to the end by the buttons alone, stay there once the app is opened again, and nothing asks for the stream again. */
    @Test
    fun twoChannelsAreMovedTogetherByTheButtonsAndTheirOrderIsKept() {
        watch()
        waitFor("the list") { order() == "123" }
        openMenuOf("Channel 1")
        press("Select several")
        waitFor("one is ticked") { "1 channel ticked" in words() }
        compose.onNode(hasText("Channel 1") and isToggleable()).assertIsOn()
        tick("Channel 2")
        waitFor("two are") { "2 channels ticked" in words() }
        does("Move together")
        waitFor("where they are") { "2 channels, 1 of 3" in words() }
        compose.onNode(hasContentDescription("Move up")).assertIsNotEnabled()
        does("Move down")
        waitFor("where they would go") { "2 channels, 2 of 3" in words() }
        press("Confirm")
        waitFor("the new order") { order() == "312" && "New order saved" in words() }
        press("Undo")
        waitFor("the order of before") { order() == "123" }

        openMenuOf("Channel 1")
        press("Move in the list")
        waitFor("it is moved alone") { "Channel 1, 1 of 3" in words() }
        does("Move to the end")
        press("Confirm")
        waitFor("the new order") { order() == "231" }
        assertEquals("the channel that plays was left alone", 1, engine.preparations)
        controller.pause().stop().destroy()
        open()
        waitFor("the order is there") { order() == "231" }
    }

    @Test
    fun allOfAGroupIsPutInANewOneThenTakenBackAtOnce() {
        watch()
        openMenuOf("France")
        press("Tick all in this group")
        waitFor("all are ticked") { "3 channels ticked" in words() }
        does("Put in a personal group")
        press("New group…")
        waitFor("its name is asked for") { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction()).performTextReplacement("Mine")
        press("Save")
        waitFor("the group is there") { listed("Mine") && "3 channels ticked" !in words() }
        press("Undo")
        waitFor("it is gone") { !listed("Mine") }
        assertEquals(1, engine.preparations)
    }

    /** On its side the phone gives the whole of its window to the list, and what plays goes on. */
    @Test
    @Config(qualifiers = "w740dp-h360dp-land")
    fun onItsSideThePhoneShowsNoPictureWhileChannelsAreTickedAndThatOneIsBackAfter() {
        watch()
        graph.live.session!!.touched(Touch.OPEN_LIST)
        openMenuOf("Channel 1")
        // The menu is taller than the window: the entry is a scroll away.
        compose.onNode(hasText("Select several") and hasClickAction()).performScrollTo().performClick()
        compose.waitForIdle()
        waitFor("one is ticked") { "1 channel ticked" in words() }
        assertEquals(0, surfaces.size)
        back()
        waitFor("the list") { listed("Channel 1") }
        assertEquals(1, surfaces.size)
        assertEquals(1, engine.preparations)
    }

    @Test
    fun whatIsTickedIsForgottenOnceTheAppIsLeft() {
        watch()
        openMenuOf("Channel 1")
        press("Select several")
        waitFor("one is ticked") { "1 channel ticked" in words() }
        controller.pause().stop()
        compose.waitForIdle()
        controller.restart().resume()
        waitFor("the list as it was") { listed("Channel 1") && "1 channel ticked" !in words() }
    }

    @Test
    fun whatAMenuIsOfIsSaidToTheScreenReader() {
        watch()
        waitFor("the list") { listed("Channel 1") }
        val row = compose.onNode(hasText("Channel 1") and hasClickAction()).fetchSemanticsNode().config
        assertTrue("${row[SemanticsActions.OnLongClick].label}", row[SemanticsActions.OnLongClick].label.orEmpty().let { it.startsWith("Actions for") && "Channel 1" in it })
    }
}
