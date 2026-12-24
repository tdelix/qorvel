package io.github.zimbrel.qorvel.tv.organize

import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.tv.channels.ChannelGroup
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus.CHANNELS
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus.GROUPS
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.BACK
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.DOWN
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.MENU
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.OK
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.RIGHT
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.UP
import io.github.zimbrel.qorvel.tv.channels.ChannelListOutcome
import io.github.zimbrel.qorvel.tv.channels.ChannelListState
import io.github.zimbrel.qorvel.tv.channels.ChannelProgrammes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The menus of the playlists and of their channels, wherever these groups are shown, and the choice of the playlist a channel goes to. */
class PlaylistMenuTest {

    private val evening = ChannelGroup("P1", listOf("hexa", "gone", "stade"), playlist = true, missing = setOf("gone"))
    private val sport = ChannelGroup("P2", listOf("stade"), playlist = true)
    private val mine = ChannelGroup("M1", listOf("arena"), personal = true)
    private val france = ChannelGroup("FR", listOf("hexa", "stade", "arena"))
    private val belgium = ChannelGroup("BE", listOf("meuse"))

    private inner class Screen(val state: OrganizeState<String>, val step: OrganizeStep<String>? = null, val playlists: List<ChannelGroup<String>> = listOf(evening, sport), val actions: Set<MenuAction> = MenuAction.entries.toSet()) {
        val groups = listOf(evening, sport, mine, france, belgium)
        val content = OrganizedList(groups, emptyList(), { CountryTheme("FR", null) }, { ChannelProgrammes(emptyList(), null).takeIf { false } }, actions, playlists = playlists)
        val menu get() = state.menuIn(content)
        val shown get() = state.shown(groups)

        fun press(vararg keys: ChannelListKey) = keys.fold(this) { screen, key -> stepOrganize(screen.content, screen.state, key, now = 0).let { Screen(it.state, it, playlists, actions) } }

        fun choose(entry: MenuEntry): Screen {
            val open = press(MENU)
            val index = checkNotNull(open.menu).entries.indexOf(entry)
            check(index >= 0) { "no $entry in ${open.menu}" }
            return open.press(*Array(index) { DOWN }, OK)
        }
    }

    private fun on(channel: String, group: String, playlists: List<ChannelGroup<String>> = listOf(evening, sport), actions: Set<MenuAction> = MenuAction.entries.toSet()) =
        Screen(OrganizeState(ChannelListState(ChannelRanking.COUNTRY, CHANNELS, channel, group)), playlists = playlists, actions = actions)

    private fun onGroup(group: String) = Screen(OrganizeState(ChannelListState<String>(ChannelRanking.COUNTRY, GROUPS, null, group)))

    // Adding a channel.

    @Test
    fun aChannelIsAddedToThePlaylistChosen() {
        val choice = on("hexa", "FR").choose(MenuAction.ADD_TO_PLAYLIST)
        assertNull("nothing is written before the choice", choice.step?.gesture)
        assertEquals(listOf(AddToPlaylist("P1"), AddToPlaylist("P2"), MenuAction.NEW_PLAYLIST), choice.menu?.entries)
        assertTrue(checkNotNull(choice.menu).isOfPlaylists)
        assertEquals(AddToPlaylist("P1"), choice.menu?.selected)

        val added = choice.press(DOWN, OK)
        assertEquals(PlaylistGesture.Add("P2", "hexa"), added.step?.gesture)
        assertNull(added.menu)
        assertEquals("hexa", added.state.list.channel)
        assertNull(choice.press(BACK).menu)
        assertNull(choice.press(BACK).step?.gesture)
    }

    @Test
    fun aChannelMakesAPlaylistOfItsOwn() {
        assertEquals(PlaylistGesture.Make("hexa"), on("hexa", "FR").choose(MenuAction.ADD_TO_PLAYLIST).press(DOWN, DOWN, DOWN, OK).step?.gesture)
        val first = on("hexa", "FR", playlists = emptyList()).choose(MenuAction.ADD_TO_PLAYLIST)
        assertEquals("without any yet", listOf(MenuAction.NEW_PLAYLIST), first.menu?.entries)
        assertEquals(PlaylistGesture.Make("hexa"), first.press(OK).step?.gesture)
    }

    /** One deleted meanwhile, from another device: OK must not add to the one that took its line. */
    @Test
    fun theChoiceOfAPlaylistThatIsGoneClosesTheMenu() {
        val choice = on("hexa", "FR").choose(MenuAction.ADD_TO_PLAYLIST)
        val since = Screen(choice.state, playlists = listOf(sport))
        assertNull(since.menu)
        assertNull(since.press(OK).step?.gesture)
    }

    @Test
    fun aPlaylistIsMadeEmptyFromTheMenuOfAGroup() {
        assertEquals(PlaylistGesture.Make<String>(null), onGroup("FR").choose(MenuAction.NEW_PLAYLIST).step?.gesture)
        assertEquals(PlaylistGesture.Make<String>(null), onGroup("M1").choose(MenuAction.NEW_PLAYLIST).step?.gesture)
    }

    @Test
    fun nothingIsOfferedWhereItCannotBeWritten() {
        val entries = checkNotNull(on("hexa", "FR", actions = setOf(MenuAction.RENAME)).press(MENU).menu).entries
        assertEquals(listOf(MenuAction.RENAME, AddToGroup("M1")).toSet(), entries.toSet())
    }

    // In a playlist.

    @Test
    fun aChannelOfAPlaylistIsTakenOutOfItAndPutBack() {
        val inside = on("hexa", "P1")
        assertEquals(listOf(MenuAction.REMOVE_FROM_PLAYLIST, MenuAction.MOVE, MenuAction.ADD_FAVOURITE, MenuAction.ADD_TO_PLAYLIST), inside.press(MENU).menu?.entries)
        val removed = inside.choose(MenuAction.REMOVE_FROM_PLAYLIST)
        val gesture = PlaylistGesture.Remove("P1", "hexa")
        assertEquals(gesture, removed.step?.gesture)
        assertEquals("on the next one", "gone", removed.state.list.channel)
        val back = removed.press(BACK)
        assertEquals(OrganizeGesture.Undo(gesture), back.step?.gesture)
        assertEquals("hexa", back.state.list.channel)
    }

    /** Neither a favourite nor of another playlist: there is no channel left to add. */
    @Test
    fun aChannelThatIsGoneIsTakenOutOrMovedAlone() {
        assertEquals(listOf(MenuAction.REMOVE_FROM_PLAYLIST, MenuAction.MOVE), on("gone", "P1").press(MENU).menu?.entries)
        assertEquals(PlaylistGesture.Remove("P1", "gone"), on("gone", "P1").choose(MenuAction.REMOVE_FROM_PLAYLIST).step?.gesture)
    }

    @Test
    fun okOnAChannelThatIsGoneSaysWhyRatherThanPlaysIt() {
        val pressed = on("gone", "P1").press(OK)
        assertEquals(ChannelListOutcome.Missing("gone"), pressed.step?.outcome)
        assertEquals("gone", pressed.state.list.channel)
        assertEquals("it has no programmes either", CHANNELS, on("gone", "P1").press(RIGHT).state.list.focus)
        assertEquals(ChannelListOutcome.Play("hexa"), on("hexa", "P1").press(OK).step?.outcome)
    }

    @Test
    fun aChannelIsMovedInItsPlaylistPastOneThatIsGone() {
        val moving = on("hexa", "P1").choose(MenuAction.MOVE).press(DOWN, DOWN)
        assertEquals(listOf("gone", "stade", "hexa"), moving.shown.first { it.key == "P1" }.channels.toList())
        assertEquals(OrganizeGesture.MoveChannel("P1", "hexa", after = "stade", before = null), moving.press(OK).step?.gesture)
        assertNull(moving.press(BACK).step?.gesture)
    }

    // The playlists.

    @Test
    fun aPlaylistIsRenamedMovedAndDeletedFromItsMenu() {
        val playlist = onGroup("P1")
        assertEquals(listOf(MenuAction.RENAME_PLAYLIST, MenuAction.FIRST_NUMBER, MenuAction.MOVE, MenuAction.DELETE_PLAYLIST, MenuAction.NEW_PLAYLIST, MenuAction.HIDDEN_ITEMS), playlist.press(MENU).menu?.entries)
        assertEquals(PlaylistGesture.Rename("P1"), playlist.choose(MenuAction.RENAME_PLAYLIST).step?.gesture)
        assertEquals(PlaylistGesture.Renumber("P1"), playlist.choose(MenuAction.FIRST_NUMBER).step?.gesture)
        val deleted = playlist.choose(MenuAction.DELETE_PLAYLIST)
        assertEquals(PlaylistGesture.Delete("P1"), deleted.step?.gesture)
        assertEquals("P2", deleted.state.list.group)
        val back = deleted.press(BACK)
        assertEquals(OrganizeGesture.Undo(PlaylistGesture.Delete("P1")), back.step?.gesture)
        assertEquals("P1", back.state.list.group)
    }

    @Test
    fun aPlaylistMovesAmongThePlaylistsAlone() {
        val moving = onGroup("P1").choose(MenuAction.MOVE).press(DOWN, DOWN, DOWN)
        assertEquals(listOf("P2", "P1", "M1", "FR", "BE"), moving.shown.map { it.key })
        assertEquals(OrganizeGesture.MoveGroup("P1", after = "P2", before = null), moving.press(OK).step?.gesture)
        assertEquals("nor do the others among them", listOf("P1", "P2", "M1", "BE", "FR"), onGroup("BE").choose(MenuAction.MOVE).press(UP, UP, UP).shown.map { it.key })
    }

    /** What is ticked has actions that no playlist takes. */
    @Test
    fun aPlaylistIsNotTickedNorWhatIsTickedMovedInIt() {
        val selecting = Screen(OrganizeState(ChannelListState<String>(ChannelRanking.COUNTRY, GROUPS, null, "P1"), OrganizeMode.Selecting()))
        assertTrue(selecting.press(OK).state.ticked.groups.isEmpty())
        val groups = selecting.groups
        assertFalse(BatchAction.MOVE in batchActions(Selection(channels = setOf("hexa")), groups, evening))
        assertTrue(BatchAction.MOVE in batchActions(Selection(channels = setOf("hexa")), groups, france))
    }

    // What is ticked, put in a playlist at once.

    /** Opens the panel of the actions and chooses [entry]. */
    private fun Screen.inPanel(entry: MenuEntry): Screen = press(MENU).let { open ->
        val index = checkNotNull(open.state.selectionPanelIn(open.content)) { "no panel" }.entries.indexOf(entry)
        check(index >= 0) { "no $entry" }
        open.press(*Array(index) { DOWN }, OK)
    }

    private val Screen.panel get() = state.selectionPanelIn(content)

    /** Hexa then Stade, of France. */
    private fun ticked() = on("hexa", "FR").choose(MenuAction.SELECT_MANY).press(DOWN, OK)

    @Test
    fun whatIsTickedGoesToThePlaylistChosenAndBackGivesTheTicksBack() {
        val ticked = ticked()
        val choosing = ticked.inPanel(BatchAction.ADD_TO_PLAYLIST)
        assertNull("nothing is written before the choice", choosing.step?.gesture)
        assertEquals(SelectionPanel(listOf(AddToPlaylist("P1"), AddToPlaylist("P2"), MenuAction.NEW_PLAYLIST), AddToPlaylist("P1")), choosing.panel)
        for (key in listOf(BACK, ChannelListKey.LEFT)) {
            val closed = choosing.press(DOWN, key)
            assertNull(closed.step?.gesture)
            assertEquals("$key", ticked.state, closed.state)
        }

        val added = choosing.press(DOWN, OK)
        val gesture = PlaylistGesture.AddAll("P2", listOf("hexa", "stade"))
        assertEquals(gesture, added.step?.gesture)
        assertEquals(OrganizeMode.Browsing, added.state.mode)
        assertEquals("the remote stays", ticked.state.list, added.state.list)
        val back = added.press(BACK)
        assertEquals(OrganizeGesture.Undo(gesture), back.step?.gesture)
        assertEquals(ticked.state, back.state)
    }

    @Test
    fun whatIsTickedMakesAPlaylist() {
        val made = ticked().inPanel(BatchAction.ADD_TO_PLAYLIST).press(DOWN, DOWN, DOWN, OK)
        assertEquals(PlaylistGesture.MakeOf(listOf("hexa", "stade")), made.step?.gesture)
        assertEquals(OrganizeMode.Browsing, made.state.mode)
        val first = on("hexa", "FR", playlists = emptyList()).choose(MenuAction.SELECT_MANY).inPanel(BatchAction.ADD_TO_PLAYLIST)
        assertEquals("without any yet", listOf(MenuAction.NEW_PLAYLIST), first.panel?.entries)
    }

    /** Whatever the order they were ticked in, and whatever other playlists have: those show above the groups. */
    @Test
    fun theyGoInTheOrderOfTheGroupsEachOnce() {
        val selecting = on("meuse", "BE").choose(MenuAction.SELECT_MANY)
        val all = selecting.copy(ticked = Selection(channels = linkedSetOf("meuse", "stade", "hexa", "arena", "not listed")))
        assertEquals(PlaylistGesture.AddAll("P1", listOf("arena", "hexa", "stade", "meuse")), all.inPanel(BatchAction.ADD_TO_PLAYLIST).press(OK).step?.gesture)
    }

    private fun Screen.copy(ticked: Selection<String>) = Screen(state.copy(ticked = ticked), playlists = playlists, actions = actions)

    /** A favourite stays in the list once its country is hidden: it is in no other group, and is not to be left out. */
    @Test
    fun aFavouriteOfACountryHiddenGoesToo() {
        val favourites = ChannelGroup("FAV", listOf("stade", "hidden", "hexa"), favourites = true)
        val content = OrganizedList(listOf(sport, favourites, france), emptyList(), { CountryTheme("FR", null) }, { null }, playlists = listOf(sport))
        fun addedFrom(channel: String, group: String): OrganizeGesture<String>? {
            val ticked = OrganizeState(ChannelListState(ChannelRanking.COUNTRY, CHANNELS, channel, group), OrganizeMode.Selecting(), ticked = Selection(favourites.channels.toSet()))
            val index = checkNotNull(ticked.copy(mode = OrganizeMode.Selecting(panel = BatchAction.HIDE)).selectionPanelIn(content)).entries.indexOf(BatchAction.ADD_TO_PLAYLIST)
            return (listOf(MENU) + List(index) { DOWN } + listOf(OK, OK)).fold(OrganizeStep(ticked)) { step, key -> stepOrganize(content, step.state, key, now = 0) }.gesture
        }
        assertEquals("the group under the remote has them all: in its order", PlaylistGesture.AddAll("P2", listOf("stade", "hidden", "hexa")), addedFrom("stade", "FAV"))
        assertEquals("after those of the groups", PlaylistGesture.AddAll("P2", listOf("hexa", "stade", "hidden")), addedFrom("hexa", "FR"))
    }

    /** Deleted from another device while the panel is open: OK must not fill the one that took its line. */
    @Test
    fun aPlaylistGoneMeanwhileClosesThePanelAndKeepsTheTicks() {
        val ticked = ticked()
        val choosing = ticked.inPanel(BatchAction.ADD_TO_PLAYLIST)
        val since = Screen(choosing.state, playlists = listOf(sport))
        assertNull(since.panel)
        val pressed = since.press(OK)
        assertNull(pressed.step?.gesture)
        assertEquals(ticked.state, pressed.state)
    }
}
