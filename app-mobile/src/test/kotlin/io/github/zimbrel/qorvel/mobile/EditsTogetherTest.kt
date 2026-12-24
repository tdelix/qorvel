package io.github.zimbrel.qorvel.mobile

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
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

    @Test
    fun whatAMenuIsOfIsSaidToTheScreenReader() {
        watch()
        waitFor("the list") { listed("Channel 1") }
        val row = compose.onNode(hasText("Channel 1") and hasClickAction()).fetchSemanticsNode().config
        assertTrue("${row[SemanticsActions.OnLongClick].label}", row[SemanticsActions.OnLongClick].label.orEmpty().let { it.startsWith("Actions for") && "Channel 1" in it })
    }
}
