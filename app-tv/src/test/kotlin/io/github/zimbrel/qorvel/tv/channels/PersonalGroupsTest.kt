package io.github.zimbrel.qorvel.tv.channels

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performImeAction
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.Given
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The groups the user makes, names, fills and deletes, with the remote alone. */
@OptIn(ExperimentalTestApi::class)
internal class PersonalGroupsTest : OrganizedListTest() {

    private val evening = PersonalGroup("Soir").encode()

    private fun cursor() = textsOf(LIST_CURSOR_TAG).single()

    /** On the groups of the user, above the countries. */
    private fun goToGroup(name: String) {
        press(Key.DirectionLeft)
        repeat(9) { if (name !in cursor()) press(Key.DirectionUp) }
        assertTrue(name in cursor())
    }

    @Test
    fun aGroupMadeFromAChannelIsNamedThenHasIt() {
        show()
        holdOk()
        choose("Nouveau groupe avec cette chaîne")
        assertEquals("made before it has a name", emptyList<Any>(), gestures)
        field.assertIsFocused()
        assertEquals("Mon groupe 1", typed())
        end = CompletableDeferred<GestureEnd>(GestureEnd.GroupMade("made"))
        type(" Week-end ")
        assertEquals("the proposed name is replaced", " Week-end ", typed())
        pressInDialog(Key.DirectionDown)
        assertFocused("Enregistrer")
        pressInDialog(Key.DirectionUp)
        field.assertIsFocused()
        pressInDialog(Key.DirectionUp, Key.DirectionDown, Key.DirectionCenter)

        assertEquals(listOf(Given(OrganizeGesture.NewGroup(channel(11)), "Week-end")), gestures)
        assertTrue(!isAsking())
        assertTold("Groupe créé : Week-end", offersUndo = false)
        compose.onNodeWithTag(CHANNEL_LIST_TAG).assertIsFocused()
        assertTrue("11 Hexa" in cursor())
        press(Key.DirectionDown)
        assertTrue("12 Stade" in cursor())
        assertEquals(emptyList<String>(), events)
    }

    @Test
    fun theWindowOffersNothingToWatchForAnEmptyGroup() {
        show(number = 12, group = evening, hasEmptyWindow = true)
        compose.onNodeWithText("OK : regarder ici").assertIsDisplayed()
        press(Key.DirectionLeft, Key.DirectionDown)
        assertTrue(cursor(), "Nuit" in cursor())
        compose.onAllNodesWithText("OK : regarder ici", substring = true).assertCountEquals(0)
    }

    /** OK does something else in a menu, on a line that moves, on one to tick and on a group: its window tells the channel alone. */
    @Test
    fun theWindowOffersToWatchOnlyWhereOkDoes() {
        fun offers() = compose.onAllNodesWithText("OK : regarder ici", substring = true).fetchSemanticsNodes().size
        show(hasEmptyWindow = true)
        // In the window, and in the help of the list.
        assertEquals(2, offers())
        holdOk()
        assertEquals("in the menu", 0, offers())
        choose("Déplacer dans la liste")
        assertEquals("a line that moves", 0, offers())
        press(Key.Back)
        assertEquals("given up", 2, offers())
        press(Key.DirectionLeft)
        assertEquals("on a group", 0, offers())
        press(Key.DirectionRight)
        assertEquals("back on the channel", 2, offers())
        holdOk()
        choose("Sélectionner plusieurs")
        assertEquals("lines to tick", 0, offers())
    }

    /** A channel of a group of the user goes up to that group, not to the one of its country; a group without a channel is at the top as any other. */
    @Test
    fun backGoesFromAChannelToTheGroupOfTheUserItIsIn() {
        show(number = 12, group = evening)
        press(Key.Back)
        assertTrue(cursor(), "Soir" in cursor())
        assertEquals(emptyList<String>(), events)
        press(Key.DirectionDown)
        assertTrue(cursor(), "Nuit" in cursor())
        press(Key.Back)
        assertEquals(listOf("close"), events)
    }

    @Test
    fun theRemoteGoesToAnEmptyGroupJustMade() {
        show()
        press(Key.DirectionLeft)
        holdOk()
        choose("Nouveau groupe")
        end = CompletableDeferred<GestureEnd>(GestureEnd.GroupMade(PersonalGroup("Mon groupe 1").encode()))
        pressInDialog(Key.DirectionDown, Key.DirectionCenter)
        assertEquals(listOf(Given(OrganizeGesture.NewGroup(null), "Mon groupe 1")), gestures)
        lists = listsOf(samples, personal = mapOf("Soir" to listOf(12), "Mon groupe 1" to emptyList()))
        compose.waitForIdle()
        assertTrue("Mon groupe 1" in cursor())
        compose.onNodeWithText("OK long : menu · Pour le remplir : OK long sur une chaîne").assertIsDisplayed()
        compose.onNode(hasContentDescription("Mon groupe 1. Aucune chaîne dans ce groupe. OK long : menu · Pour le remplir : OK long sur une chaîne")).assertExists()
        holdOk()
        assertEquals(listOf("Renommer", "Déplacer dans la liste", "Supprimer « Mon groupe 1 »", "Nouveau groupe", "Nouvelle playlist", "Sélectionner plusieurs", "Éléments masqués…"), entries())
    }

    @Test
    fun theProposedNameIsTheFirstFreeOne() {
        lists = listsOf(samples, personal = mapOf("Mon groupe 1" to listOf(1), "Mon groupe 3" to listOf(1)))
        show()
        holdOk()
        choose("Nouveau groupe avec cette chaîne")
        assertEquals("Mon groupe 2", typed())
    }

    @Test
    fun aGroupIsRenamedFromTheNameItHas() {
        show()
        goToGroup("Soir")
        holdOk()
        choose("Renommer")
        assertEquals("Soir", typed())
        type("ée")
        field.performImeAction()
        compose.waitForIdle()
        assertEquals("the key of the keyboard saves", listOf(Given(OrganizeGesture.RenameGroup(evening), "Soirée")), gestures)
        assertTrue(!isAsking())
        assertTrue("on its group still", "Soir" in cursor())
    }

    @Test
    fun aNameIsNeededAndNotTooLong() {
        show()
        goToGroup("Soir")
        holdOk()
        choose("Nouveau groupe")
        type("  ")
        pressInDialog(Key.DirectionDown, Key.DirectionCenter)
        compose.onNodeWithText("Écrivez un nom.").assertIsDisplayed()
        assertEquals(emptyList<Any>(), gestures)
        field.assertIsFocused()
        type("a")
        compose.onNodeWithText("Écrivez un nom.").assertDoesNotExist()
        type("b".repeat(200))
        assertTrue("${typed().length}", typed().length <= 100)
    }

    /** One that another device gave: it can be edited, not made longer. */
    @Test
    fun aLongNameIsNotCut() {
        val long = "x".repeat(300)
        lists = listsOf(samples, personal = mapOf(long to listOf(1)))
        show(1, group = PersonalGroup(long).encode())
        press(Key.DirectionLeft)
        holdOk()
        choose("Renommer")
        assertEquals(long, typed())
        type("y")
        assertEquals(long, typed())
        // As it was: there is nothing to write.
        pressInDialog(Key.DirectionDown, Key.DirectionCenter)
        assertTrue(!isAsking())
        assertEquals(emptyList<Any>(), gestures)
    }

    @Test
    fun cancelAndBackAskForNothing() {
        show()
        for (leave in listOf({ pressInDialog(Key.DirectionDown, Key.DirectionRight).also { assertFocused("Annuler") }; pressInDialog(Key.DirectionCenter) }, { backInDialog() })) {
            holdOk()
            choose("Nouveau groupe avec cette chaîne")
            assertTrue(isAsking())
            leave()
            assertTrue(!isAsking())
            compose.onNodeWithTag(CHANNEL_LIST_TAG).assertIsFocused()
            assertTrue("11 Hexa" in cursor())
        }
        assertEquals(emptyList<Any>(), gestures)
        assertEquals("the list was closed", emptyList<String>(), events)
    }

    @Test
    fun aGroupThatCouldNotBeMadeIsSaid() {
        show()
        holdOk()
        choose("Nouveau groupe avec cette chaîne")
        end = CompletableDeferred<GestureEnd>(GestureEnd.WrongTime)
        pressInDialog(Key.DirectionDown, Key.DirectionCenter)
        assertTold("Rien n’a été modifié", offersUndo = false)
    }

    /** The list on the screen does not show them: the group is elsewhere in it. */
    @Test
    fun whatGoesInAGroupOrOutOfItIsTold() {
        show()
        holdOk()
        choose("Ajouter à « Nuit »")
        assertTold("Ajouté à « Nuit » : Hexa", offersUndo = false)
        goToGroup("Soir")
        press(Key.DirectionRight)
        holdOk()
        choose("Retirer du groupe")
        assertTold("Retiré de « Soir » : Stade", offersUndo = false)
    }

    @Test
    fun aDeletedGroupIsToldAndBackTakesItBack() {
        show()
        goToGroup("Soir")
        holdOk()
        choose("Supprimer « Soir »")
        assertTold("Groupe supprimé : Soir", offersUndo = true)
        assertTrue("on the next one", "Nuit" in cursor())
        press(Key.Back)
        assertEquals(OrganizeGesture.DeleteGroup(evening).let { listOf(it, OrganizeGesture.Undo(it)) }, gestures)
        assertTold("Annulé", offersUndo = false)
        assertTrue("Soir" in cursor())
        assertEquals("the list was closed", emptyList<String>(), events)
    }
}
