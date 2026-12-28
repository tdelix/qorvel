package io.github.zimbrel.qorvel.tv.channels

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextClearance
import io.github.zimbrel.qorvel.core.overlay.EffectivePlaylist
import io.github.zimbrel.qorvel.core.overlay.PlaylistChannel
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.Given
import io.github.zimbrel.qorvel.tv.organize.MENU_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.organize.MENU_TAG
import io.github.zimbrel.qorvel.tv.organize.PlaylistGesture
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** From the menu of a channel to the playlist it goes to, or to the one it makes, with the remote alone. */
@OptIn(ExperimentalTestApi::class)
internal class PlaylistChoiceTest : OrganizedListTest() {

    private fun playlist(name: String, vararg numbers: Int) =
        EffectivePlaylist(name, name, numbers.mapIndexed { rank, number -> PlaylistChannel(channel(number), rank + 1, "$number", listOf(channel(number))) })

    private val evening = playlist("Soirée", 11, 1)
    private val sport = playlist("Sport", 12)

    private fun withPlaylists(vararg playlists: EffectivePlaylist) {
        lists = listsOf(samples, playlists = playlists.asList())
    }

    private fun openChoice() {
        holdOk()
        choose("Ajouter à une playlist…")
    }

    @Test
    fun theChoiceSaysWhatEachPlaylistHas() {
        withPlaylists(evening, sport)
        show()
        openChoice()
        compose.onNode(hasText("Ajouter « Hexa » à…") and hasAnyAncestor(hasTestTag(MENU_TAG))).assertIsDisplayed()
        compose.onNode(hasContentDescription("Soirée, déjà dedans")).assertExists()
        assertEquals(listOf("Soirée déjà dedans", "Sport 1 chaîne", "Nouvelle playlist"), entries())
        compose.onNode(hasContentDescription("Nouvelle playlist")).assertExists()
        press(Key.DirectionUp)
        compose.onNode(hasContentDescription("Sport, 1 chaîne")).assertExists()
        press(Key.DirectionCenter)
        assertEquals(listOf(PlaylistGesture.Add(sport.key, channel(11))), gestures)
        assertFalse(isMenuShown())
        assertTold("Ajouté à « Sport » : Hexa", offersUndo = false)
    }

    @Test
    fun aPlaylistThatHasItAlreadySaysSo() {
        withPlaylists(evening)
        show()
        openChoice()
        press(Key.DirectionCenter)
        assertTold("Déjà dans « Soirée » : Hexa", offersUndo = false)
    }

    @Test
    fun aPlaylistIsMadeWithTheChannelOnceNamed() {
        withPlaylists(playlist("playlist 1"), evening)
        show()
        openChoice()
        choose("Nouvelle playlist")
        assertTrue(isAsking())
        compose.onNodeWithText("Nouvelle playlist avec cette chaîne").assertIsDisplayed()
        compose.onNode(hasText("Hexa") and hasAnyAncestor(isDialog())).assertIsDisplayed()
        assertEquals("the first name that is free", "Playlist 2", typed())
        type(" Docs  du soir ")
        field.performImeAction()
        compose.waitForIdle()
        assertEquals(listOf(Given(PlaylistGesture.Make(channel(11)), "Docs du soir")), gestures)
        assertTold("Playlist créée : Docs du soir", offersUndo = false)
    }

    @Test
    fun aNameThatCannotBeKeptIsRefusedWithAWord() {
        withPlaylists(evening)
        show()
        openChoice()
        choose("Nouvelle playlist")
        for ((name, why) in listOf(
            "  " to "Écrivez un nom.", " soirée" to "Une autre playlist porte déjà ce nom.", "a".repeat(41) to "Ce nom est trop long : 40 caractères au plus.",
        )) {
            field.performTextClearance()
            type(name)
            field.performImeAction()
            compose.waitForIdle()
            compose.onNodeWithText(why).assertIsDisplayed()
            assertTrue(isAsking())
        }
        assertEquals(emptyList<Any>(), gestures)
        type("b")
        compose.onNodeWithText("Ce nom est trop long : 40 caractères au plus.").assertDoesNotExist()
        backInDialog()
        assertFalse(isAsking())
        assertEquals(emptyList<Any>(), gestures)
        assertTrue("11 Hexa" in textsOf(LIST_CURSOR_TAG).single())
    }

    @Test
    fun anEmptyPlaylistIsMadeFromTheMenuOfAGroup() {
        show()
        press(Key.DirectionLeft)
        holdOk()
        choose("Nouvelle playlist")
        assertEquals("Playlist 1", typed())
        end = CompletableDeferred(GestureEnd.Done)
        field.performImeAction()
        compose.waitForIdle()
        assertEquals(listOf(Given(PlaylistGesture.Make(null), "Playlist 1")), gestures)
    }

    /** Several playlists more than the menu has room for: the one under the remote stays on the screen. */
    @Test
    fun aLongChoiceFollowsTheRemote() {
        withPlaylists(*Array(30) { playlist("Liste ${it + 1}") })
        show()
        openChoice()
        repeat(30) { press(Key.DirectionDown) }
        assertEquals("Nouvelle playlist", textsOf(MENU_CURSOR_TAG).single())
        compose.onNode(hasTestTag(MENU_CURSOR_TAG)).assertIsDisplayed()
    }
}
