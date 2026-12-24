package io.github.zimbrel.qorvel.tv.guide

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.tv.DeviceZone
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.live.NUMBER_ENTRY_TAG
import io.github.zimbrel.qorvel.tv.live.SAMPLE_ZONE
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A channel number typed over the guide, at 20:41: the remote goes to its line, at the time it was at; nothing plays. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp-mdpi")
@RunWith(RobolectricTestRunner::class)
class GuideNumberTest {

    @get:Rule(order = 0)
    val zone = DeviceZone(SAMPLE_ZONE)

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val led = mutableListOf<String>()

    private fun show(number: Int = 11, ranking: ChannelRanking = ChannelRanking.COUNTRY) {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            InterfaceLanguage("fr") {
                QorvelTheme {
                    GuideScreen(
                        listsOf(GuideSamples.channels, favourites = listOf(12, 4)), ranking, GuideSamples.channel(number), null, guideSource(),
                        onPlay = { channel, group -> led += "play ${channel.key} in $group" },
                        onReplay = { channel, _, _ -> led += "replay ${channel.key}" },
                        onTop = { led += "close" },
                    )
                }
            }
        }
        pass(1_000)
    }

    private fun pass(ms: Long) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    private fun press(vararg keys: Any) = keys.forEach {
        compose.onNodeWithTag(GUIDE_TAG).performKeyInput { pressKey(it as Key) }
        compose.waitForIdle()
    }

    private fun pressLong() {
        compose.onNodeWithTag(GUIDE_TAG).performKeyInput { pressKey(Key.DirectionCenter, pressDurationMillis = 700) }
        compose.waitForIdle()
    }

    private fun type(vararg digits: Int) = digits.forEach { press(Key(RemoteKeys.DIGITS[it])) }

    private val typed get() = compose.onNodeWithTag(NUMBER_ENTRY_TAG)

    private fun isTyping() = compose.onAllNodesWithTag(NUMBER_ENTRY_TAG).fetchSemanticsNodes().isNotEmpty()

    private fun title() = compose.onNodeWithTag(GUIDE_TITLE_TAG).fetchSemanticsNode().config[SemanticsProperties.Text].single().text

    private fun group() = compose.onAllNodesWithTag(GUIDE_GROUP_TAG, useUnmergedTree = true).fetchSemanticsNodes().map { it.config[SemanticsProperties.Text].single().text }

    private fun isOn(channel: String) = compose.onAllNodes(hasText(channel) and isSelected()).fetchSemanticsNodes().isNotEmpty()

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    /** In the group shown, on the line of the channel, at the time the remote was at: 21:30. */
    @Test
    fun aNumberLeadsToTheLineOfItsChannelAtTheSameTime() {
        show()
        press(Key.DirectionRight, Key.DirectionRight)
        assertEquals("Questions de famille", title())
        type(1, 2)
        typed.assert(hasText("12")).assert(hasText("Info 24"))
        pass(1_900)
        assertEquals("not yet", "Questions de famille", title())
        pass(200)
        assertTrue(isOn("Info 24"))
        assertEquals(listOf("France"), group())
        assertEquals("Le Grand Débat", title())
        assertTrue(!isTyping())
        assertEquals(emptyList<String>(), led)
    }

    /** The grid shows one group: a channel of another one opens it, on its line, at the same time. */
    @Test
    fun aChannelOfAnotherGroupOpensThatGroup() {
        show()
        press(Key.DirectionRight)
        assertEquals("Les Voisins", title())
        type(2)
        press(Key.DirectionCenter)
        assertEquals(listOf("Belgique"), group())
        assertTrue(isOn("Bruxelles Info"))
        assertEquals("Grand Reportage", title())
        assertEquals(emptyList<String>(), led)
    }

    /** Typed with the column of the groups open, the number folds it. */
    @Test
    fun fromTheColumnTheNumberFoldsIt() {
        show(number = 13, ranking = ChannelRanking.COUNTRY_THEME)
        press(Key.DirectionLeft)
        assertTrue(exists(GUIDE_GROUPS_TAG))
        type(2, 3)
        press(Key.DirectionCenter)
        assertTrue(!exists(GUIDE_GROUPS_TAG))
        assertEquals(listOf("Royaume-Uni · Sport"), group())
        assertTrue(isOn("Pitch TV"))
        assertEquals("A very long match", title())
        assertEquals(emptyList<String>(), led)
    }

    /** OK while a number is typed goes to it: it neither plays the channel nor opens the sheet. The next OK plays it, as ever. */
    @Test
    fun okGoesToTheNumberAndOnlyThere() {
        show()
        type(1, 2)
        press(Key.DirectionCenter)
        assertTrue(isOn("Info 24"))
        assertEquals("Le Journal", title())
        assertTrue(!exists(GUIDE_SHEET_TAG))
        assertEquals(emptyList<String>(), led)
        press(Key.DirectionCenter)
        assertEquals(1, led.size)
    }

    /** Back takes the number away and leaves the guide open; Down takes it away and moves. */
    @Test
    fun backAndTheArrowsCancelTheNumber() {
        show()
        type(1, 2)
        press(Key.Back)
        assertTrue(!isTyping())
        pass(2_100)
        assertTrue(isOn("Hexa"))
        assertEquals(emptyList<String>(), led)

        type(1, 4)
        press(Key.DirectionDown)
        assertTrue(!isTyping())
        pass(2_100)
        assertTrue(isOn("Info 24"))
    }

    @Test
    fun aNumberNoChannelHasIsSaidAndTheRemoteStays() {
        show()
        type(9, 9)
        press(Key.DirectionCenter)
        typed.assert(hasText("Aucune chaîne n° 99"))
        assertTrue(isOn("Hexa"))
    }

    /** The sheet has the keys: the digits do nothing there. */
    @Test
    fun theDigitsDoNothingOverTheSheet() {
        show()
        pressLong()
        assertTrue(exists(GUIDE_SHEET_TAG))
        type(1, 2)
        assertTrue(!isTyping())
        pass(2_100)
        assertTrue(exists(GUIDE_SHEET_TAG))
        assertEquals("Le Quiz du soir", title())
    }

    /** Without a key to press, as a screen reader asks for it. */
    @Test
    fun aScreenReaderGoesToTheNumberAndPlaysNothing() {
        // The channel, then its programme once it is read.
        fun cell() = compose.onAllNodes(isSelected() and hasClickAction()).onFirst()
        show()
        type(1, 2)
        cell().performSemanticsAction(SemanticsActions.OnClick)
        pass(100)
        assertTrue(isOn("Info 24"))
        assertTrue(!isTyping())
        assertEquals(emptyList<String>(), led)
        type(1, 4)
        cell().performSemanticsAction(SemanticsActions.OnLongClick)
        compose.waitForIdle()
        assertTrue(exists(GUIDE_SHEET_TAG))
        assertTrue("the number is taken away", !isTyping())
    }
}
