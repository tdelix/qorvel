package io.github.zimbrel.qorvel.tv.channels

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import io.github.zimbrel.qorvel.tv.organize.MenuAction
import io.github.zimbrel.qorvel.tv.organize.SELECTION_ACTIONS_TAG
import io.github.zimbrel.qorvel.tv.organize.SELECTION_COUNT_TAG
import androidx.compose.ui.test.onNodeWithText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Several channels and groups ticked from the remote, before acting on them all at once. */
internal class ChannelListSelectionTest : OrganizedListTest() {

    private fun startSelecting() {
        holdOk()
        choose("Sélectionner plusieurs")
    }

    private fun count() = textsOf(SELECTION_COUNT_TAG).single()

    private fun isSelecting() = textsOf(SELECTION_COUNT_TAG).isNotEmpty()

    /** What the line under the remote says of its tick. */
    private fun cursorState(): String? =
        compose.onNodeWithTag(LIST_CURSOR_TAG).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)

    private fun told(): String = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)).fetchSemanticsNodes()
        .mapNotNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.single() }.single()

    @Test
    fun okTicksTheChannelsAndTheGroupsWithoutPlayingAny() {
        show()
        holdOk()
        assertEquals(listOf("Sélectionner plusieurs", "Éléments masqués…"), entries().takeLast(2))
        press(Key.Back)
        startSelecting()
        assertEquals("1 chaîne cochée", count())
        // The count is told as it changes.
        compose.onNodeWithTag(SELECTION_COUNT_TAG).assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        assertEquals("coché", cursorState())
        assertEquals("Sélection : OK coche, OK long : actions", told())
        assertEquals(listOf("Masquer, Déplacer en bloc, Mettre dans un groupe personnel, Ajouter à une playlist…, Ajouter aux favoris"), textsOf(SELECTION_ACTIONS_TAG))
        compose.onNodeWithText("OK long : actions").assertExists()
        press(Key.DirectionDown)
        assertEquals("non coché", cursorState())
        assertTrue(told(), told().endsWith("non coché"))
        press(Key.DirectionCenter)
        assertEquals("2 chaînes cochées", count())
        press(Key.DirectionLeft, Key.DirectionCenter)
        assertEquals("2 chaînes et 1 groupe cochés", count())
        assertEquals(emptyList<String>(), events)
    }

    @Test
    fun thePanelTicksAndUnticksAllAndEndsTheSelection() {
        show()
        startSelecting()
        holdOk()
        assertEquals(
            listOf(
                "Masquer", "Déplacer en bloc", "Mettre dans un groupe personnel", "Ajouter à une playlist…", "Ajouter aux favoris",
                "Tout cocher dans ce groupe", "Tout décocher", "Terminer la sélection",
            ),
            entries(),
        )
        press(Key.Back)
        assertFalse(isMenuShown())
        assertEquals("1 chaîne cochée", count())
        holdOk()
        choose("Tout cocher dans ce groupe")
        assertEquals("2 chaînes cochées", count())
        holdOk()
        choose("Tout décocher")
        assertEquals("Aucun élément coché", count())
        holdOk()
        choose("Terminer la sélection")
        assertFalse(isSelecting())
        assertEquals(emptyList<String>(), events)
        assertTrue(gestures.isEmpty())
    }

    @Test
    fun backAsksBeforeGivingUpSeveralTicked() {
        show()
        startSelecting()
        press(Key.DirectionDown, Key.DirectionCenter, Key.Back)
        assertTrue(isAsking())
        compose.onNode(hasText("Abandonner la sélection ?")).assertExists()
        assertFocused("Continuer")
        backInDialog()
        assertFalse(isAsking())
        assertEquals("2 chaînes cochées", count())
        press(Key.Back)
        pressInDialog(Key.DirectionLeft, Key.DirectionCenter)
        assertFalse(isSelecting())
        assertEquals("the list stays open", emptyList<String>(), events)
    }

    /** From "give up", on its left, to the edge: that is to go on, as Back is. */
    @Test
    fun leftPastTheAnswersGoesOnWithTheSelection() {
        show()
        startSelecting()
        press(Key.DirectionDown, Key.DirectionCenter, Key.Back)
        pressInDialog(Key.DirectionLeft)
        assertFocused("Abandonner")
        pressInDialog(Key.DirectionLeft)
        assertFalse(isAsking())
        assertEquals("2 chaînes cochées", count())
    }

    @Test
    fun theKeyThatClosesTheListAsksBeforeGivingUpSeveralTicked() {
        show(remote = CLOSING)
        startSelecting()
        press(Key.DirectionDown, Key.DirectionCenter, Key.ProgramRed)
        assertTrue(isAsking())
        assertEquals(emptyList<String>(), events)
    }

    @Test
    fun backLeavesAtOnceWithOneTicked() {
        show()
        startSelecting()
        press(Key.Back)
        assertFalse(isAsking())
        assertFalse(isSelecting())
        assertEquals(emptyList<String>(), events)
    }

    @Test
    fun theGuideAndTheSearchKeysDoNotLeaveTheSelection() {
        var left = 0
        show(onGuide = { left++ }, onSearch = { left++ })
        startSelecting()
        press(Key.Guide, Key.Search)
        assertEquals(0, left)
        assertEquals("1 chaîne cochée", count())
    }

    /** As the app offers it until the actions are carried out. */
    @Test
    fun withoutTheEntryNothingIsTicked() {
        show(actions = MenuAction.entries.toSet() - MenuAction.SELECT_MANY)
        holdOk()
        assertFalse("Sélectionner plusieurs" in entries())
    }
}
