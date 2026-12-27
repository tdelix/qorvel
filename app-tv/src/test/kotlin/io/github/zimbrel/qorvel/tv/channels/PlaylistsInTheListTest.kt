package io.github.zimbrel.qorvel.tv.channels

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performImeAction
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectivePlaylist
import io.github.zimbrel.qorvel.core.overlay.PlaylistChannel
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.Given
import io.github.zimbrel.qorvel.tv.organize.MenuAction
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.organize.PlaylistGesture
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The playlists among the groups of the list: where they are, what a line says there, and what the remote does with them. */
@OptIn(ExperimentalTestApi::class)
internal class PlaylistsInTheListTest : OrganizedListTest() {

    private val gone = Channel("s", "gone")

    private fun line(number: Int, channel: Channel, name: String?, isMissing: Boolean = false) = PlaylistChannel(channel, number, name, listOf(channel), isMissing)

    /** Hexa, one that is gone, then Canal Meuse, numbered from 1. */
    private val evening = EffectivePlaylist("evening", "Soirée", listOf(line(1, channel(11), "Hexa"), line(2, gone, "Mosane", isMissing = true), line(3, channel(1), "Canal Meuse")))
    private val sport = EffectivePlaylist("sport", "Sport", emptyList())

    private fun read(vararg playlists: EffectivePlaylist) = listsOf(
        samples, favourites = listOf(12), personal = mapOf("Soir" to listOf(12)), playlists = playlists.asList(), channels = { all -> all.mapValues { it.value.copy(isProviderNumber = true) } },
    )

    init {
        lists = read(evening, sport)
    }

    private fun cursor(): String = textsOf(LIST_CURSOR_TAG).single()

    private fun type(vararg digits: Int) {
        digits.forEach { press(Key(RemoteKeys.DIGITS[it])) }
        compose.mainClock.advanceTimeBy(2_100)
        compose.waitForIdle()
    }

    /** The lines of the column, from the one under the remote down to it again. */
    private fun column(): List<String> = buildList {
        do {
            add(cursor())
            press(Key.DirectionDown)
        } while (cursor() != first())
    }

    /** Neither the window nor the help offers to watch. */
    private fun assertNothingToWatch() = compose.onAllNodesWithText("OK : regarder ici", substring = true).assertCountEquals(0)

    /** From the column of the groups. */
    private fun goTo(group: String) {
        repeat(9) { if (group !in cursor()) press(Key.DirectionDown) }
        assertTrue(cursor(), group in cursor())
    }

    @Test
    fun theyComeBeforeTheGroupsInEveryRanking() {
        show()
        press(Key.DirectionLeft)
        assertEquals(listOf("France 2", "Soirée 3", "Sport 0", NEW, "Favoris 1", "Soir 1", "Belgique 2"), column())
    }

    /** A channel opened, found or typed without its group goes with its own one, not with a list that also has it. */
    @Test
    fun aChannelWithoutAGroupGoesWithItsOwn() {
        show()
        assertTrue(cursor(), "11 Hexa" in cursor())
        type(1)
        assertTrue(cursor(), "1 Canal Meuse" in cursor())
        press(Key.DirectionLeft)
        assertTrue(cursor(), "Belgique" in cursor())
    }

    @Test
    fun aLineHasItsNumberInThePlaylistAndThatOfItsProvider() {
        show(group = evening.key)
        assertEquals("over its channels and among the groups", 2, compose.onAllNodesWithText("Soirée").fetchSemanticsNodes().size)
        compose.onNodeWithText("3 chaînes · 1 absente").assertIsDisplayed()
        assertTrue(cursor(), "1 Hexa" in cursor())
        assertTrue(cursor(), "origine : 11" in cursor())
        compose.onNodeWithText("1 · Hexa").assertIsDisplayed()
        press(Key.DirectionUp)
        assertTrue(cursor(), "3 Canal Meuse" in cursor())
        press(Key.DirectionLeft)
        assertTrue(cursor(), "Soirée" in cursor())
    }

    @Test
    fun aChannelThatIsGoneKeepsItsLineAndSaysWhy() {
        show(group = evening.key, hasEmptyWindow = true)
        press(Key.DirectionDown)
        assertEquals(listOf("2 Mosane, Plus chez son fournisseur"), described(LIST_CURSOR_TAG))
        compose.onNodeWithText("« Mosane » n’est plus chez son fournisseur.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("OK long : menu · Gauche : groupes").assertIsDisplayed()
        assertNothingToWatch()
        press(Key.DirectionCenter)
        assertEquals("nothing plays", emptyList<String>(), events)
        holdOk()
        assertEquals(listOf("Retirer de la playlist", "Déplacer dans la playlist"), entries())
    }

    /** Only a playlist of several sources says which one each of its channels is from. */
    @Test
    fun aPlaylistOfSeveralSourcesNamesThem() {
        val tiers = ListedSample(5, "Tiers Cinq", "FR", null, source = "t")
        val mixed = EffectivePlaylist("mixed", "Mélange", listOf(line(1, channel(11), "Hexa"), line(2, tiers.channel, "Tiers Cinq"), line(3, Channel("t", "gone"), "Mosane", isMissing = true)))
        lists = listsOf(samples + tiers, playlists = listOf(mixed, evening))
        show(group = mixed.key)
        assertTrue(cursor(), "Lumen" in cursor())
        assertFalse("not a number its provider gave", "origine : " in cursor())
        compose.onNode(hasContentDescription("1 Hexa, Lumen")).assertExists()
        press(Key.DirectionDown)
        assertTrue(cursor(), "Orage" in cursor())
        press(Key.DirectionDown)
        assertEquals(listOf("3 Mosane, Plus chez son fournisseur, Orage"), described(LIST_CURSOR_TAG))
        press(Key.DirectionLeft, Key.DirectionDown, Key.DirectionRight)
        assertTrue(cursor(), "1 Hexa" in cursor())
        assertEquals("all of one source", 0, compose.onAllNodesWithText("Lumen").fetchSemanticsNodes().size)
    }

    private fun described(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().flatMap { it.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() } }

    @Test
    fun aNumberTypedInAPlaylistIsOneOfItsOwn() {
        show(group = evening.key)
        type(3)
        assertTrue(cursor(), "3 Canal Meuse" in cursor())
        type(1, 2)
        assertTrue("12 is a number of the list, not of the playlist", "3 Canal Meuse" in cursor())
        type(2)
        assertTrue("nothing plays under that of one that is gone", "3 Canal Meuse" in cursor())
        type(1)
        assertTrue(cursor(), "1 Hexa" in cursor())
        assertEquals(emptyList<String>(), events)
    }

    /** The numbers are those of the places: they stay while a channel goes from one to another. */
    @Test
    fun aChannelMovedTakesTheNumberOfItsPlace() {
        show(group = evening.key)
        holdOk()
        choose("Déplacer dans la playlist")
        press(Key.DirectionDown, Key.DirectionDown)
        assertTrue(cursor(), "3 Hexa" in cursor())
        press(Key.DirectionCenter)
        assertEquals(listOf(OrganizeGesture.MoveChannel(evening.key, channel(11), after = channel(1), before = null)), gestures)
        assertTrue("until the list has it there", "3 Hexa" in cursor())
    }

    @Test
    fun aPlaylistMovesAmongThePlaylists() {
        show()
        press(Key.DirectionLeft)
        goTo("Soirée")
        holdOk()
        choose("Déplacer la playlist")
        press(Key.DirectionDown, Key.DirectionDown, Key.DirectionDown, Key.DirectionCenter)
        assertEquals(listOf(OrganizeGesture.MoveGroup(evening.key, after = sport.key, before = null)), gestures)
        assertEquals(listOf("Soirée 3", NEW, "Favoris 1"), column().take(3))
    }

    @Test
    fun anEmptyPlaylistSaysHowToFillIt() {
        show(hasEmptyWindow = true)
        press(Key.DirectionLeft)
        goTo("Sport")
        compose.onNodeWithText("Aucune chaîne dans cette playlist").assertIsDisplayed()
        compose.onNodeWithText("OK long : menu · Pour la remplir : OK long sur une chaîne").assertIsDisplayed()
        assertNothingToWatch()
        compose.onNode(hasContentDescription("Playlist Sport. Aucune chaîne dans cette playlist. OK long : menu · Pour la remplir : OK long sur une chaîne")).assertExists()
        press(Key.DirectionRight)
        assertTrue("there is nothing to go to", "Sport" in cursor())
        goTo("Soirée")
        compose.onNode(hasContentDescription("Playlist Soirée")).assertExists()
    }

    /** What says that there is none is clear of the column, and leaves its place to a menu. */
    @Test
    fun nothingHidesWhatAnEmptyGroupSays() {
        lists = listsOf(samples, personal = mapOf("Soir" to emptyList()), playlists = listOf(evening, sport))
        show()
        press(Key.DirectionLeft)
        for ((group, said) in listOf("Sport" to "Aucune chaîne dans cette playlist", "Soir" to "Aucune chaîne dans ce groupe")) {
            repeat(9) { if (cursor() != "$group 0") press(Key.DirectionDown) }
            assertEquals("$group 0", cursor())
            val column = compose.onNodeWithTag(LIST_GROUPS_TAG).fetchSemanticsNode().boundsInRoot
            val text = compose.onNodeWithText(said).fetchSemanticsNode().boundsInRoot
            assertTrue("$text under $column", text.left > column.right)
            assertTrue("$text over the window", text.right <= 960f - LIST_INSET.end.value - LIST_INSET.width.value)
            holdOk()
            compose.onNodeWithText(said).assertDoesNotExist()
            press(Key.Back)
            compose.onNodeWithText(said).assertIsDisplayed()
        }
    }

    /** In the column of the groups, the long OK opens the menu of the playlist, which can delete it. */
    @Test
    fun howToRemoveAChannelThatIsGoneIsSaidOnItsLineAlone() {
        show(group = evening.key)
        press(Key.DirectionDown)
        compose.onNodeWithText("« Mosane » n’est plus chez son fournisseur. Sa place est gardée. Pour la retirer : OK long ouvre le menu.").assertIsDisplayed()
        press(Key.DirectionLeft)
        compose.onNodeWithText("« Mosane » n’est plus chez son fournisseur. Sa place est gardée.").assertIsDisplayed()
        compose.onNodeWithText("Pour la retirer", substring = true).assertDoesNotExist()
        holdOk()
        compose.onNodeWithText("Pour la retirer", substring = true).assertDoesNotExist()
    }

    @Test
    fun theRemoteGoesToAnEmptyPlaylistJustMade() {
        show()
        press(Key.DirectionLeft)
        holdOk()
        choose("Nouvelle playlist")
        val made = EffectivePlaylist("made", "Playlist 1", emptyList())
        end = CompletableDeferred<GestureEnd>(GestureEnd.GroupMade(made.key))
        field.performImeAction()
        compose.waitForIdle()
        assertEquals(listOf(Given(PlaylistGesture.Make(null), "Playlist 1")), gestures)
        lists = read(evening, sport, made)
        compose.waitForIdle()
        assertTrue(cursor(), "Playlist 1" in cursor())
    }

    /** Before the groups when there is no playlist yet, but those that the app makes. */
    @Test
    fun theFirstPlaylistIsMadeFromTheColumn() {
        lists = read().withRecent(listOf(channel(11)))
        show()
        press(Key.DirectionLeft)
        assertEquals(listOf("France 2", "Favoris 1", "Récent 1", NEW, "Soir 1", "Belgique 2"), column())
        goTo(NEW)
        compose.onNodeWithText("OK : la nommer et la créer · Gauche : menu principal").assertIsDisplayed()
        compose.onNode(hasContentDescription("Nouvelle playlist")).assertExists()
        press(Key.DirectionRight)
        holdOk()
        assertFalse(isMenuShown() || isAsking())
        assertTrue(cursor(), NEW in cursor())
        press(Key.DirectionCenter)
        assertTrue(isAsking())
        val made = EffectivePlaylist("made", "Playlist 1", emptyList())
        end = CompletableDeferred<GestureEnd>(GestureEnd.GroupMade(made.key))
        field.performImeAction()
        compose.waitForIdle()
        assertEquals(listOf(Given(PlaylistGesture.Make(null), "Playlist 1")), gestures)
        lists = read(made)
        compose.waitForIdle()
        assertTrue(cursor(), "Playlist 1" in cursor())
        compose.onNodeWithText("Pour la remplir : OK long sur une chaîne", substring = true).assertIsDisplayed()
        press(Key.DirectionDown)
        assertTrue("then right after it", NEW in cursor())
    }

    @Test
    fun givingUpTheNameLeavesTheRemoteThere() {
        show()
        press(Key.DirectionLeft)
        goTo(NEW)
        press(Key.DirectionCenter)
        backInDialog()
        assertFalse(isAsking())
        assertTrue(cursor(), NEW in cursor())
        assertEquals(emptyList<Any>(), gestures)
        press(Key.DirectionLeft)
        assertEquals("up from there is what is above the list", listOf("close"), events)
    }

    /** It is no group: neither to go to by Channel + and −, nor to tick. */
    @Test
    fun whatMakesAPlaylistIsNoGroup() {
        show(group = evening.key)
        press(Key.ChannelUp)
        assertTrue(cursor(), "12" in cursor())
        press(Key.ChannelDown)
        assertTrue(cursor(), "1 Hexa" in cursor())
        press(Key.DirectionLeft)
        goTo(NEW)
        press(Key.ChannelUp)
        assertTrue("on from the group that shows", "12" in cursor())
        holdOk()
        choose("Sélectionner plusieurs")
        press(Key.DirectionLeft)
        assertFalse(NEW in column())
        compose.onNodeWithText(NEW).assertDoesNotExist()
    }

    /** Where nothing can be made, nothing offers it. */
    @Test
    fun withoutPlaylistsToMakeTheLineIsNotThere() {
        show(actions = MenuAction.entries.toSet() - MenuAction.NEW_PLAYLIST)
        press(Key.DirectionLeft)
        assertEquals(listOf("France 2", "Soirée 3", "Sport 0", "Favoris 1", "Soir 1", "Belgique 2"), column())
    }

    @Test
    fun aPlaylistIsDeletedFromItsMenuOnceConfirmed() {
        show()
        press(Key.DirectionLeft)
        goTo("Soirée")
        holdOk()
        assertEquals(listOf("Renommer la playlist", "Premier numéro : 1", "Déplacer la playlist", "Supprimer la playlist", "Nouvelle playlist", "Éléments masqués…"), entries())
        repeat(6) { press(Key.DirectionUp) }
        choose("Supprimer la playlist")
        assertTrue(isAsking())
        assertEquals(emptyList<Any>(), gestures)
        pressInDialog(Key.DirectionLeft, Key.DirectionCenter)
        assertEquals(listOf(PlaylistGesture.Delete(evening.key)), gestures)
        assertTold("Playlist supprimée : Soirée", offersUndo = true)
    }

    /** What is ticked is of the list: neither a playlist, nor a channel that is not there. */
    @Test
    fun whatIsGoneIsNotTicked() {
        show()
        holdOk()
        choose("Sélectionner plusieurs")
        press(Key.DirectionLeft)
        goTo("Soirée")
        press(Key.DirectionCenter, Key.DirectionRight, Key.DirectionDown, Key.DirectionCenter)
        compose.onNode(hasText("1 chaîne", substring = true)).assertExists()
        assertFalse(isMenuShown())
        assertEquals(emptyList<String>(), events)
    }

    /** Only for who has just opened the list: elsewhere in it, the column is where the remote was. */
    @Test
    fun theColumnOpensOnThePlaylistWatchedLast() {
        lists = read(sport, evening)
        show(lastPlaylist = evening.key)
        press(Key.DirectionLeft)
        assertTrue(cursor(), "Soirée" in cursor())
        press(Key.DirectionRight, Key.DirectionCenter)
        assertEquals(listOf("play 11"), events)
        press(Key.DirectionLeft)
        goTo("France")
        press(Key.DirectionRight, Key.DirectionLeft)
        assertTrue("once the remote went elsewhere: ${cursor()}", "France" in cursor())
    }

    @Test
    fun theColumnOpensOnTheGroupOfAChannelTheRemoteWentTo() {
        show(lastPlaylist = evening.key)
        press(Key.DirectionDown, Key.DirectionLeft)
        assertTrue(cursor(), "France" in cursor())
    }

    @Test
    fun aPlaylistDeletedSinceOpensNothing() {
        show(lastPlaylist = EffectivePlaylist.keyOf("deleted"))
        press(Key.Back)
        assertTrue(cursor(), "France" in cursor())
    }

    /** Several themes under a country: the playlists stay before them all. */
    @Test
    fun theyAreNotFoldedWithTheCountries() {
        show(ranking = ChannelRanking.COUNTRY_THEME)
        press(Key.DirectionLeft, Key.DirectionLeft)
        assertEquals(listOf("Soirée 3", "Sport 0", NEW, "Favoris 1", "Soir 1"), column().drop(1).take(5))
    }

    private companion object {
        const val NEW = "+ Nouvelle playlist"
    }
}
