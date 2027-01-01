package io.github.zimbrel.qorvel.tv.channels

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectivePlaylist
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.core.overlay.PlaylistChannel
import io.github.zimbrel.qorvel.tv.organize.ACTIONS
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.GestureWriter
import io.github.zimbrel.qorvel.tv.organize.Given
import io.github.zimbrel.qorvel.tv.live.passOf
import io.github.zimbrel.qorvel.tv.organize.MenuAction
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.organize.PlaylistGesture
import io.github.zimbrel.qorvel.tv.organize.SELECTION_COUNT_TAG
import io.github.zimbrel.qorvel.tv.organize.Unlocked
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

    /** As one alone is: they are no groups to the viewer. */
    @Test
    fun countriesHiddenAtOnceAreToldAsCountries() {
        show(ranking = ChannelRanking.COUNTRY_THEME, group = CountryTheme("FR", null).encode())
        press(Key.DirectionLeft, Key.DirectionLeft)
        startSelecting()
        press(Key.DirectionUp, Key.DirectionCenter)
        act("Masquer")
        val countries = setOf("FR", "BE").map { Country(it).encode() }.toSet()
        assertEquals(listOf(OrganizeGesture.HideAll(emptySet(), countries)), gestures)
        assertTold("2 pays masqués", offersUndo = true)
    }

    @Test
    fun theFavouritesAddedAreThoseThatWereNot() {
        show()
        startSelecting()
        press(Key.DirectionDown, Key.DirectionCenter)
        act("Ajouter aux favoris")
        assertEquals(listOf(OrganizeGesture.AddFavourites(listOf(channel(11)))), gestures)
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

    private fun playlist(name: String, vararg numbers: Int) =
        EffectivePlaylist(name, name, numbers.mapIndexed { rank, number -> PlaylistChannel(channel(number), rank + 1, "$number", listOf(channel(number))) })

    private val evening = playlist("Soirée", 1, 11, 12)
    private val sport = playlist("Sport", 12)

    /** Hexa and Stade ticked, the panel on the playlists. */
    private fun choosePlaylistForTwo() {
        lists = listsOf(samples, playlists = listOf(evening, sport))
        show()
        startSelecting()
        press(Key.DirectionDown, Key.DirectionCenter)
        act("Ajouter à une playlist…")
    }

    private val addedToSport get() = PlaylistGesture.AddAll(sport.key, listOf(channel(11), channel(12)))

    @Test
    fun theTickedGoIntoAPlaylist() {
        choosePlaylistForTwo()
        assertEquals(listOf("Soirée déjà dedans", "Sport 1 chaîne", "Nouvelle playlist"), entries())
        press(Key.Back)
        assertFalse(isMenuShown())
        assertEquals("2 chaînes cochées", count())
        assertEquals(emptyList<Any>(), gestures)

        act("Ajouter à une playlist…")
        choose("Sport 1 chaîne")
        assertEquals(listOf(addedToSport), gestures)
        assertEquals(null, count())
        assertTold("1 chaîne ajoutée à « Sport »", offersUndo = true)
        press(Key.Back)
        assertEquals(listOf(addedToSport, OrganizeGesture.Undo(addedToSport)), gestures)
        assertEquals("2 chaînes cochées", count())
    }

    @Test
    fun aPlaylistThatHasThemAllSaysSo() {
        choosePlaylistForTwo()
        choose("Soirée déjà dedans")
        assertTold("Tout est déjà dans « Soirée »", offersUndo = true)
    }

    @Test
    fun theTickedMakeAPlaylistOnceNamed() {
        choosePlaylistForTwo()
        choose("Nouvelle playlist")
        assertTrue(isAsking())
        compose.onNodeWithText("Nouvelle playlist avec 2 chaînes").assertIsDisplayed()
        assertEquals("Playlist 1", typed())
        backInDialog()
        assertEquals("nothing written", emptyList<Any>(), gestures)
        assertEquals("2 chaînes cochées", count())

        act("Ajouter à une playlist…")
        choose("Nouvelle playlist")
        field.performTextClearance()
        type("sport")
        field.performImeAction()
        compose.waitForIdle()
        compose.onNodeWithText("Une autre playlist porte déjà ce nom.").assertIsDisplayed()
        field.performTextClearance()
        type("Nuit")
        end = CompletableDeferred(GestureEnd.GroupMade("made"))
        field.performImeAction()
        compose.waitForIdle()
        assertEquals(listOf(Given(PlaylistGesture.MakeOf(listOf(channel(11), channel(12))), "Nuit")), gestures)
        assertTold("Playlist « Nuit » créée avec 2 chaînes", offersUndo = true)
        assertTrue("the remote stays", "12 Stade" in textsOf(LIST_CURSOR_TAG).single())
    }

    private fun givePin() {
        field.performTextInput("4711")
        field.performImeAction()
        compose.waitForIdle()
    }

    private fun unlocked(gesture: OrganizeGesture<Channel>) = Unlocked(gesture, passOf("child"))

    @Test
    fun aChildGivesItsPinOnceForAllOfThem() {
        choosePlaylistForTwo()
        end = CompletableDeferred(GestureEnd.Locked)
        choose("Sport 1 chaîne")
        assertTrue(isAsking())
        backInDialog()
        assertEquals("nothing but what was asked", listOf(addedToSport), gestures)
        assertEquals("2 chaînes cochées", count())

        act("Ajouter à une playlist…")
        choose("Sport 1 chaîne")
        end = CompletableDeferred(GestureEnd.Done)
        givePin()
        assertEquals(listOf(addedToSport, addedToSport, unlocked(addedToSport)), gestures)
        assertFalse(isAsking())
        assertEquals(null, count())
        assertTold("1 chaîne ajoutée à « Sport »", offersUndo = true)

        end = CompletableDeferred(GestureEnd.Locked)
        press(Key.Back)
        assertTrue("to take it back too", isAsking())
        end = CompletableDeferred(GestureEnd.Done)
        givePin()
        assertEquals(unlocked(OrganizeGesture.Undo(addedToSport)), gestures.last())
        assertEquals("2 chaînes cochées", count())
    }

    @Test
    fun aChildGivesItsPinOnceForAPlaylistOfThem() {
        choosePlaylistForTwo()
        choose("Nouvelle playlist")
        field.performTextClearance()
        type("Nuit")
        end = CompletableDeferred(GestureEnd.Locked)
        field.performImeAction()
        compose.waitForIdle()
        assertTrue(isAsking())
        end = CompletableDeferred(GestureEnd.GroupMade("made"))
        givePin()
        val made = PlaylistGesture.MakeOf(listOf(channel(11), channel(12)))
        assertEquals(listOf(Given(made, "Nuit"), unlocked(Given(made, "Nuit"))), gestures)
        assertFalse(isAsking())
        assertEquals(null, count())
        assertTold("Playlist « Nuit » créée avec 2 chaînes", offersUndo = true)

        end = CompletableDeferred(GestureEnd.Locked)
        press(Key.Back)
        assertTrue("to take it back too", isAsking())
        end = CompletableDeferred(GestureEnd.Done)
        givePin()
        assertEquals(unlocked(OrganizeGesture.Undo(made)), gestures.last())
        assertEquals("2 chaînes cochées", count())
    }

    /** A key pressed after the PIN, before a writing that fails: what was ticked is not lost. */
    @Test
    fun whatFailsAfterThePinGivesTheTicksBack() {
        choosePlaylistForTwo()
        end = CompletableDeferred(GestureEnd.Locked)
        choose("Sport 1 chaîne")
        end = CompletableDeferred()
        givePin()
        press(Key.DirectionDown)
        assertEquals(null, count())
        end.complete(GestureEnd.Failed)
        compose.waitForIdle()
        assertEquals("2 chaînes cochées", count())
    }

    /** A key pressed before the PIN is asked for: once given, all is as without that key. */
    @Test
    fun aKeyBeforeThePinDoesNotLeaveTheTicksBehind() {
        choosePlaylistForTwo()
        end = CompletableDeferred()
        choose("Sport 1 chaîne")
        press(Key.DirectionUp)
        end.complete(GestureEnd.Locked)
        compose.waitForIdle()
        end = CompletableDeferred(GestureEnd.Done)
        givePin()
        assertEquals(null, count())
        assertTold("1 chaîne ajoutée à « Sport »", offersUndo = true)
        press(Key.Back)
        assertEquals("2 chaînes cochées", count())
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
