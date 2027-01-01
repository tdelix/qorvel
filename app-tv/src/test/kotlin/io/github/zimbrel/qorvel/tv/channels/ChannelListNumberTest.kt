package io.github.zimbrel.qorvel.tv.channels

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.tv.live.NUMBER_ENTRY_TAG
import io.github.zimbrel.qorvel.tv.organize.SELECTION_COUNT_TAG
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A channel number typed over the list: the remote goes to that channel, which plays only if OK is pressed on it afterwards. */
internal class ChannelListNumberTest : OrganizedListTest() {

    private fun type(vararg digits: Int) = digits.forEach { press(Key(RemoteKeys.DIGITS[it])) }

    private val typed get() = compose.onNodeWithTag(NUMBER_ENTRY_TAG)

    private fun isTyping() = compose.onAllNodesWithTag(NUMBER_ENTRY_TAG).fetchSemanticsNodes().isNotEmpty()

    private fun pass(ms: Long) {
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    private fun cursor(): String = textsOf(LIST_CURSOR_TAG).single()

    /** Whether the column of the channels shows [name]: only the group open does. */
    private fun listed(name: String) = compose.onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty()

    /** Each digit shows with the channel it leads to; 2 s after the last one, the remote is on it, in its group, and nothing plays. */
    @Test
    fun aNumberTypedLeadsToItsChannelInItsGroupWithoutPlayingIt() {
        show()
        assertTrue(cursor().contains("Hexa"))
        type(1)
        typed.assert(hasText("1")).assert(hasText("Canal Meuse"))
        pass(1_500)
        type(2)
        typed.assert(hasText("12")).assert(hasText("Stade"))
        pass(1_900)
        assertTrue("2 s after the last digit", cursor().contains("Hexa"))
        pass(200)
        assertTrue(cursor(), cursor().contains("Stade"))
        assertTrue(!isTyping())
        assertEquals(emptyList<String>(), events)

        type(1)
        pass(2_100)
        assertTrue(cursor(), cursor().contains("Canal Meuse"))
        assertTrue("its group is open", listed("Arena") && !listed("Hexa"))
        assertTrue(!isTyping())
        assertEquals(emptyList<String>(), events)
    }

    @Test
    fun okGoesAtOnceAndPlaysNothing() {
        show()
        type(2)
        press(Key.DirectionCenter)
        assertTrue(cursor(), cursor().contains("Arena"))
        assertTrue(!isTyping())
        pass(2_100)
        assertEquals(emptyList<String>(), events)
    }

    /** Back takes the number away and leaves the list open; an arrow takes it away and moves. */
    @Test
    fun backAndTheArrowsCancelTheNumber() {
        show()
        type(2)
        press(Key.Back)
        assertTrue(!isTyping())
        pass(2_100)
        assertTrue(cursor(), cursor().contains("Hexa"))
        assertEquals(emptyList<String>(), events)

        type(2)
        press(Key.DirectionUp)
        assertTrue(!isTyping())
        pass(2_100)
        assertTrue("round the group", cursor().contains("Stade"))
    }

    @Test
    fun aNumberNoChannelHasIsSaidAndTheRemoteStays() {
        show()
        type(9, 9)
        press(Key.DirectionCenter)
        typed.assert(hasText("Aucune chaîne n° 99"))
        assertTrue(cursor(), cursor().contains("Hexa"))
    }

    /** Two sources number from 1: the channel under the remote stands for the one playing, its source first. */
    @Test
    fun theChannelUnderTheRemoteChoosesTheSource() {
        lists = listsOf(samples + ListedSample(1, "Tiers Un", "FR", null, source = "t") + ListedSample(5, "Tiers Cinq", "FR", null, source = "t"))
        show()
        type(1)
        typed.assert(hasText("Canal Meuse"))
        press(Key.DirectionCenter)
        assertTrue(cursor(), cursor().contains("Canal Meuse"))

        // Only the other source has a channel 5: the remote goes to it, in France.
        type(5)
        press(Key.DirectionCenter)
        assertTrue(cursor(), cursor().contains("Tiers Cinq"))
        type(1)
        typed.assert(hasText("Tiers Un"))
        press(Key.DirectionCenter)
        assertTrue(cursor(), cursor().contains("Tiers Un"))
        assertEquals(emptyList<String>(), events)
    }

    /** A menu, the hidden items or a move have the keys: the digits do nothing there. */
    @Test
    fun theDigitsDoNothingOverAMenuTheHiddenItemsOrAMove() {
        show()
        holdOk()
        assertTrue(isMenuShown())
        type(1)
        pass(2_100)
        assertTrue(!isTyping())
        press(Key.Back)
        assertTrue(cursor(), cursor().contains("Hexa"))

        holdOk()
        choose("Éléments masqués…")
        type(1)
        pass(2_100)
        assertTrue(!isTyping())
        press(Key.Back)
        assertTrue(cursor(), cursor().contains("Hexa"))

        holdOk()
        choose("Déplacer dans la liste")
        type(1)
        pass(2_100)
        assertTrue(!isTyping())
        assertTrue(cursor(), cursor().contains("Hexa"))
    }

    /** While OK ticks, a number moves the remote as the arrows do, and ticks nothing; OK while it is typed goes to it. */
    @Test
    fun whileTickingANumberMovesTheRemoteAndTicksNothing() {
        show()
        holdOk()
        choose("Sélectionner plusieurs")
        assertEquals("1 chaîne cochée", textsOf(SELECTION_COUNT_TAG).single())
        type(2)
        press(Key.DirectionCenter)
        assertTrue(cursor(), cursor().contains("Arena"))
        assertEquals("1 chaîne cochée", textsOf(SELECTION_COUNT_TAG).single())
        assertEquals(emptyList<String>(), events)
    }

    /** Nothing to go to: the digits show nothing. */
    @Test
    fun inAnEmptyListTheDigitsDoNothing() {
        lists = listsOf(emptyList())
        show()
        type(1)
        assertTrue(!isTyping())
        press(Key.DirectionCenter)
        assertTrue(!isTyping())
    }

    /** A long OK is no OK: it takes the number away and opens the menu of the channel under the remote. */
    @Test
    fun aLongOkCancelsTheNumberAndOpensTheMenu() {
        show()
        type(2)
        holdOk()
        assertTrue(!isTyping())
        assertTrue(isMenuShown())
        pass(2_100)
        assertTrue(cursor(), cursor().contains("Hexa"))
    }

    /** Without a key to press, as a screen reader asks for it. */
    @Test
    fun aScreenReaderGoesToTheNumberAndPlaysNothing() {
        show()
        type(2)
        compose.onNodeWithTag(LIST_CURSOR_TAG).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertTrue(cursor(), cursor().contains("Arena"))
        assertTrue(!isTyping())
        assertEquals(emptyList<String>(), events)
        type(1)
        compose.onNodeWithTag(LIST_CURSOR_TAG).performSemanticsAction(SemanticsActions.OnLongClick)
        compose.waitForIdle()
        assertTrue(isMenuShown())
        assertTrue("the number is taken away", !isTyping())
    }
}
