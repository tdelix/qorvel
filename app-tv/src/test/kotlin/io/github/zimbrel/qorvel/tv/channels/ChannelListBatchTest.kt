package io.github.zimbrel.qorvel.tv.channels

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.onAllNodesWithText
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.GestureWriter
import io.github.zimbrel.qorvel.tv.organize.Given
import io.github.zimbrel.qorvel.tv.organize.MenuAction
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.organize.SELECTION_COUNT_TAG
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is ticked, acted on at once, and Back that takes it all back. */
internal class ChannelListBatchTest : OrganizedListTest() {

    private fun startSelecting() {
        holdOk()
        choose("Sélectionner plusieurs")
    }

    private fun top(name: String) = compose.onAllNodesWithText(name, substring = true).fetchSemanticsNodes().first().boundsInRoot.top

    private fun count() = textsOf(SELECTION_COUNT_TAG).singleOrNull()

    private fun act(entry: String) {
        holdOk()
        choose(entry)
    }

    /** Hexa and Stade, the channels of France, then the group of Belgium. */
    private fun tickTwoAndAGroup() {
        show()
        startSelecting()
        press(Key.DirectionDown, Key.DirectionCenter, Key.DirectionLeft, Key.DirectionUp, Key.DirectionCenter)
        assertEquals("2 chaînes et 1 groupe cochés", count())
    }

    @Test
    fun whatIsHiddenAtOnceIsTakenBackAtOnceAndTickedAgain() {
        tickTwoAndAGroup()
        act("Masquer")
        val hide = OrganizeGesture.HideAll(setOf(channel(11), channel(12)), setOf(Country("BE").encode()))
        assertEquals(listOf(hide), gestures)
        assertEquals(null, count())
        assertTold("2 chaînes et 1 groupe masqués", offersUndo = true)

        press(Key.Back)
        assertEquals(listOf(hide, OrganizeGesture.Undo(hide)), gestures)
        assertEquals("2 chaînes et 1 groupe cochés", count())
        assertTrue("on the line it was on", "Belgique" in textsOf(LIST_CURSOR_TAG).single())
        assertEquals("the list stays open", emptyList<String>(), events)
    }

    @Test
    fun theFavouritesAddedAreThoseThatWereNot() {
        show()
        startSelecting()
        press(Key.DirectionDown, Key.DirectionCenter)
        act("Ajouter aux favoris")
        assertEquals(listOf(OrganizeGesture.AddFavourites(listOf(channel(11)), after = channel(12))), gestures)
        assertTold("1 chaîne ajoutée aux favoris", offersUndo = true)
    }

    @Test
    fun theFavouritesAndThoseOfAGroupAreTakenOutAtOnce() {
        show()
        // Favoris, what makes a playlist, Soir, Nuit, BE then FR.
        press(Key.DirectionLeft, Key.DirectionUp, Key.DirectionUp, Key.DirectionUp, Key.DirectionUp, Key.DirectionUp, Key.DirectionRight)
        startSelecting()
        act("Retirer des favoris")
        assertEquals(listOf(OrganizeGesture.RemoveFavourites(setOf(channel(12)))), gestures)
        assertTold("1 chaîne retirée des favoris", offersUndo = true)

    }

    @Test
    fun thoseOfAPersonalGroupAreTakenOutAtOnce() {
        show(12, group = PersonalGroup("Soir").encode())
        startSelecting()
        press(Key.DirectionDown, Key.DirectionCenter)
        act("Retirer du groupe personnel")
        assertEquals(listOf(OrganizeGesture.RemoveAllFromGroup(PersonalGroup("Soir").encode(), setOf(channel(12), channel(2)))), gestures)
        assertTold("2 chaînes retirées de « Soir »", offersUndo = true)
    }

    @Test
    fun theTickedGoIntoAPersonalGroupOrANewOne() {
        show()
        startSelecting()
        act("Mettre dans un groupe personnel")
        assertEquals(listOf("Soir", "Nuit", "Nouveau groupe…"), entries())
        press(Key.Back)
        assertFalse(isMenuShown())
        assertEquals("1 chaîne cochée", count())
        act("Mettre dans un groupe personnel")
        choose("Soir")
        assertEquals(listOf(OrganizeGesture.AddAllToGroup(PersonalGroup("Soir").encode(), setOf(channel(11)))), gestures)
        assertTold("1 chaîne ajoutée à « Soir »", offersUndo = true)

        press(Key.Back)
        gestures.clear()
        act("Mettre dans un groupe personnel")
        choose("Nouveau groupe…")
        assertTrue(isAsking())
        backInDialog()
        assertEquals("nothing written", emptyList<Any>(), gestures)
        assertEquals("1 chaîne cochée", count())

        act("Mettre dans un groupe personnel")
        choose("Nouveau groupe…")
        end = CompletableDeferred(GestureEnd.GroupMade(PersonalGroup("Mon groupe 1").encode()))
        pressInDialog(Key.DirectionDown, Key.DirectionCenter)
        assertEquals(listOf(Given(OrganizeGesture.NewGroupOf(setOf(channel(11))), "Mon groupe 1")), gestures)
        assertTold("Groupe « Mon groupe 1 » créé avec 1 chaîne", offersUndo = true)
    }

    @Test
    fun aGroupKeptForOtherChannelsIsSaidSo() {
        show()
        startSelecting()
        act("Mettre dans un groupe personnel")
        choose("Nouveau groupe…")
        end = CompletableDeferred(GestureEnd.GroupMade(PersonalGroup("Mon groupe 1").encode()))
        pressInDialog(Key.DirectionDown, Key.DirectionCenter)
        end = CompletableDeferred(GestureEnd.GroupKept)
        press(Key.Back)
        assertEquals(OrganizeGesture.Undo(OrganizeGesture.NewGroupOf(setOf(channel(11)))), gestures.last())
        assertTold("Groupe gardé : il contient d’autres chaînes", offersUndo = false)
        assertEquals("1 chaîne cochée", count())
    }

    @Test
    fun aGroupRenamedElsewhereIsSaidKept() {
        show()
        startSelecting()
        act("Mettre dans un groupe personnel")
        choose("Nouveau groupe…")
        end = CompletableDeferred(GestureEnd.GroupMade(PersonalGroup("Mon groupe 1").encode()))
        pressInDialog(Key.DirectionDown, Key.DirectionCenter)
        end = CompletableDeferred(GestureEnd.GroupRenamed)
        press(Key.Back)
        assertTold("Groupe gardé : il a été renommé ailleurs", offersUndo = false)
    }

    @Test
    fun theTickedMoveTogetherOrStayWhereTheyWere() {
        show(1)
        startSelecting()
        act("Déplacer en bloc")
        press(Key.DirectionDown)
        assertTrue("the block below", top("Arena") < top("Canal Meuse"))
        assertTrue("1 Canal Meuse" in textsOf(LIST_CURSOR_TAG).single())
        press(Key.Back)
        assertEquals("nothing written", emptyList<Any>(), gestures)
        assertEquals("1 chaîne cochée", count())
        assertTrue("where it was", top("Canal Meuse") < top("Arena"))

        act("Déplacer en bloc")
        press(Key.DirectionDown, Key.DirectionCenter)
        assertEquals(listOf(OrganizeGesture.MoveChannels(Country("BE").encode(), listOf(channel(1)), after = channel(2), before = null)), gestures)
    }

    /** A key pressed before the end of the writing does not lose what was ticked. */
    @Test
    fun whatFailsGivesWhatWasTickedBack() {
        tickTwoAndAGroup()
        end = CompletableDeferred()
        act("Masquer")
        assertEquals(null, count())
        press(Key.DirectionDown)
        end.complete(GestureEnd.Failed)
        compose.waitForIdle()
        assertEquals("2 chaînes et 1 groupe cochés", count())
        assertTold("La modification n’a pas pu être enregistrée.", offersUndo = false)

        end = CompletableDeferred(GestureEnd.WrongTime)
        act("Masquer")
        assertEquals("2 chaînes et 1 groupe cochés", count())
    }

    @Test
    fun theAppOffersToTickSeveral() {
        assertTrue(MenuAction.SELECT_MANY in GestureWriter.ACTIONS)
    }
}
