package io.github.zimbrel.qorvel.tv.search

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.db.FoundProgramme
import io.github.zimbrel.qorvel.core.db.FoundProgrammes
import io.github.zimbrel.qorvel.core.db.HiddenItem
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.EffectivePlaylist
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.core.overlay.PlaylistChannel
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.tv.DeviceZone
import io.github.zimbrel.qorvel.tv.channels.ChannelLists
import io.github.zimbrel.qorvel.tv.channels.LIST_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.channels.withQualities
import io.github.zimbrel.qorvel.tv.guide.GUIDE_SHEET_TAG
import io.github.zimbrel.qorvel.tv.guide.listed
import io.github.zimbrel.qorvel.tv.live.SAMPLE_ZONE
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.Given
import io.github.zimbrel.qorvel.tv.organize.ListOrganizer
import io.github.zimbrel.qorvel.tv.organize.MENU_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.organize.MENU_TAG
import io.github.zimbrel.qorvel.tv.organize.MenuAction
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.profiles.PIN_FIELD_TAG
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** The menu of a channel that was found: that of its line in the list, what has a sense in the list alone aside. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp-mdpi")
@RunWith(RobolectricTestRunner::class)
class SearchChannelMenuTest {

    @get:Rule(order = 0)
    val zone = DeviceZone(SAMPLE_ZONE)

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val samples = listOf(
        ListedSample(1, "Info Un", "BE", "news"), ListedSample(2, "Info Deux", "BE", "news"), ListedSample(3, "Info Trois", "BE", "news"), ListedSample(4, "Arena", "FR", "sport"),
    )
    private val soir = mapOf("Soir" to listOf(4))
    private var lists by mutableStateOf(listsOf(samples, personal = soir))
    private val led = mutableListOf<String>()
    private val gestures = mutableListOf<OrganizeGesture<Channel>>()
    private var end: GestureEnd = GestureEnd.Done
    private val hidden = MutableStateFlow(emptyList<HiddenItem>())

    private fun show(text: String = "info") {
        val organizer = ListOrganizer(MenuAction.entries.toSet(), hidden) { gestures += it; CompletableDeferred(end) }
        val source = searchSource(samples = samples, organizer = organizer) { if (it.number in listOf(1, 4)) listOf(listed(-10, 30, "Le Match")) else emptyList() }
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent {
            InterfaceLanguage("fr") {
                QorvelTheme {
                    SearchScreen(lists, ChannelRanking.COUNTRY, source, onPlay = { led += "play ${it.key}" }, onReplay = { _, _ -> led += "replay" }, onTop = { led += "close" })
                }
            }
        }
        activity.windowFocusChanged(true)
        compose.waitForIdle()
        search(text)
    }

    private fun search(text: String) {
        compose.onNodeWithTag(SEARCH_TEXT_TAG).performTextReplacement(text)
        rest()
    }

    private fun rest() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }

    private fun change(lists: ChannelLists) {
        this.lists = lists
        rest()
    }

    private fun press(vararg keys: Any, millis: Long = 50) = keys.forEach {
        compose.onNode(isFocused()).performKeyInput { pressKey(it as Key, pressDurationMillis = millis) }
        compose.waitForIdle()
    }

    private fun holdOk() = press(Key.DirectionCenter, millis = 700)

    private fun textOf(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.Text].last().text

    private fun selected() = textOf(LIST_CURSOR_TAG)

    private fun isMenuShown() = compose.onAllNodesWithTag(MENU_TAG).fetchSemanticsNodes().isNotEmpty()

    private fun entries(): List<String> = buildList {
        while (lastOrNull() != textOf(MENU_CURSOR_TAG)) {
            add(textOf(MENU_CURSOR_TAG))
            press(Key.DirectionDown)
        }
    }

    private fun choose(entry: String) {
        holdOk()
        repeat(12) {
            val on = textOf(MENU_CURSOR_TAG)
            if (on != entry) press(if (on == "Masquer…" && entry.startsWith("Masquer ")) Key.DirectionCenter else Key.DirectionDown)
        }
        assertEquals(entry, textOf(MENU_CURSOR_TAG))
        press(Key.DirectionCenter)
    }

    private fun spoken() = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)).fetchSemanticsNodes()
        .mapNotNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.single() }

    private fun exists(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private val one = Channel("s", "1")

    /** The channels in the order they are found, the remote left on the first. */
    private fun found(): List<String> {
        press(Key.DirectionDown)
        return List(3) { selected().also { press(Key.DirectionDown) } }.also { press(Key.DirectionUp, Key.DirectionUp) }
    }

    private fun goTo(name: String) {
        press(Key.DirectionDown)
        repeat(3) { if (selected() != name) press(Key.DirectionDown) }
        assertEquals(name, selected())
    }

    /** Held, OK does not watch the channel first, nor chooses anything as it is let go. */
    @Test
    fun aLongOkOpensTheMenuOfTheList() {
        show()
        goTo("Info Un")
        assertTrue(exists("OK long : menu"))
        holdOk()
        assertTrue(isMenuShown())
        assertEquals("Ajouter aux favoris", textOf(MENU_CURSOR_TAG))
        assertTrue("as in the list", "Ajouter aux favoris" in spoken())
        assertTrue(exists("OK : choisir · Gauche ou Retour : fermer"))
        assertEquals(
            "its group is the one a number leads to, and nothing is moved, ticked nor shown again from here",
            listOf("Ajouter aux favoris", "Ajouter à une playlist…", "Ajouter à « Soir »", "Nouveau groupe avec cette chaîne", "Renommer", "Changer le logo", "Masquer…", "Moteur de lecture…"),
            entries(),
        )
        assertEquals(emptyList<Any>(), led + gestures)
    }

    @Test
    fun aShortOkStillWatchesTheChannel() {
        show()
        goTo("Info Un")
        press(Key.DirectionCenter)
        assertEquals(listOf("play 1"), led)
    }

    @Test
    fun backAndLeftCloseTheMenuAlone() {
        show()
        goTo("Info Un")
        for ((key, millis) in listOf(Key.Back to 50L, Key.DirectionLeft to 50L, Key.DirectionLeft to 1_500L)) {
            holdOk()
            press(Key.DirectionDown)
            press(key, millis = millis)
            assertEquals("$key", false, isMenuShown())
            assertEquals("$key", "Info Un", selected())
        }
        holdOk()
        press(Key.DirectionRight)
        assertTrue("nothing on that side", isMenuShown())
        assertEquals(emptyList<Any>(), led + gestures)
    }

    /** The OK of some remotes, which ends the text too: held in the menu, or let go after the text was ended, it is for no channel. */
    @Test
    fun anOkThatWentDownElsewhereIsForNoChannel() {
        show()
        goTo("Info Un")
        holdOk()
        press(Key.Enter, millis = 700)
        assertTrue("held in the menu, it chooses nothing", isMenuShown())
        press(Key.Back, Key.DirectionUp, Key.DirectionUp, Key.DirectionUp)
        compose.onNodeWithTag(SEARCH_TEXT_TAG).assertIsFocused()
        press(Key.Enter)
        val first = selected()
        press(Key.DirectionUp)
        press(Key.Enter, millis = 700)
        assertEquals(first, selected())
        assertEquals(false, isMenuShown())
        assertEquals(emptyList<Any>(), led + gestures)
    }

    /** Gone from the list, its channel leaves no menu: the next key is for what was found, and the menu does not come back with it. */
    @Test
    fun aMenuGoesWithItsChannel() {
        show()
        goTo("Info Un")
        holdOk()
        change(listsOf(samples.drop(1), personal = soir))
        assertEquals(false, isMenuShown())
        press(Key.DirectionDown)
        change(listsOf(samples, personal = soir))
        assertEquals(false, isMenuShown())
        assertEquals(emptyList<Any>(), led + gestures)
    }

    /** The channels alone have a menu here: elsewhere, held, OK is only a press. */
    @Test
    fun aLongOkOpensNoMenuElsewhere() {
        show("match")
        holdOk()
        compose.onNodeWithTag(SEARCH_TEXT_TAG).assertIsFocused()
        press(Key.DirectionDown, Key.DirectionDown)
        holdOk()
        compose.onNodeWithTag(GUIDE_SHEET_TAG).assertExists()
        assertEquals(false, isMenuShown())
        assertEquals(emptyList<Any>(), led + gestures)
    }

    @Test
    fun theEntriesDoWhatTheyDoInTheList() {
        show()
        goTo("Info Un")
        choose("Ajouter aux favoris")
        assertTrue(exists("Info Un"))
        assertEquals(false, isMenuShown())
        change(listsOf(samples, favourites = listOf(1), personal = soir))
        choose("Retirer des favoris")
        choose("Ajouter à « Soir »")
        choose("Masquer le groupe « Belgique »")
        val group = PersonalGroup("Soir").encode()
        assertEquals(listOf(OrganizeGesture.AddFavourite(one), OrganizeGesture.RemoveFavourite(one), OrganizeGesture.AddToGroup(group, one), OrganizeGesture.HideGroup(Country("BE").encode())), gestures)
        assertEquals(emptyList<String>(), led)
    }

    /** What may be hidden is behind one line, which Left and Back go back to. */
    @Test
    fun whatMayBeHiddenIsBehindOneLine() {
        show()
        goTo("Info Un")
        for (back in listOf(Key.Back, Key.DirectionLeft)) {
            choose("Masquer…")
            assertTrue(exists("OK : masquer · Gauche ou Retour : menu"))
            assertEquals(listOf("Masquer Info Un", "Masquer le groupe « Belgique »", "Masquer le thème « Infos »"), entries())
            press(back)
            assertEquals("Masquer…", textOf(MENU_CURSOR_TAG))
            press(back)
            assertFalse(isMenuShown())
        }
        assertEquals(emptyList<Any>(), led + gestures)
    }

    /** Another name makes another line of it, not another channel. */
    @Test
    fun aChannelRenamedKeepsTheRemote() {
        show()
        goTo("Info Trois")
        choose("Renommer")
        compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextReplacement("Info Mine")
        compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performImeAction()
        compose.waitForIdle()
        val three = Channel("s", "3")
        assertEquals(listOf(Given(OrganizeGesture.RenameChannel(three), "Info Mine")), gestures)
        change(listsOf(samples, personal = soir) { all -> all + (three to all.getValue(three).copy(name = "Info Mine")) })
        assertEquals("Info Mine", selected())
    }

    /** What is hidden leaves what was found; the remote goes to the channel after it, or before the last, and comes back with Back. */
    @Test
    fun aChannelHiddenGivesTheRemoteToItsNeighbourAndBackTakesItBack() {
        show()
        val found = found()
        press(Key.DirectionDown)
        assertEquals(found[1], selected())
        for ((hidden, neighbour) in listOf(found[1] to found[2], found[2] to found[1])) {
            goToFrom(hidden)
            choose("Masquer $hidden")
            change(listsOf(samples.filter { it.name != hidden }, personal = soir))
            assertEquals(0, compose.onAllNodesWithText(hidden).fetchSemanticsNodes().size)
            assertEquals(neighbour, selected())
            assertTrue(exists("Retour : annuler"))
            press(Key.Back)
            assertTrue(gestures.last() is OrganizeGesture.Undo)
            change(listsOf(samples, personal = soir))
            assertEquals(hidden, selected())
        }
        assertEquals("Back went up no level", emptyList<String>(), led)
        press(Key.DirectionUp, Key.Back)
        compose.onNodeWithTag(SEARCH_TEXT_TAG).assertIsFocused()
    }

    private fun hide(vararg items: ListItem) {
        hidden.value = items.map { HiddenItem(it) }
        rest()
    }

    private fun shown() = samples.map { it.name }.filter { compose.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() }

    /** The list takes a while to be made again: what was hidden meanwhile is found no more, neither what was found already nor by another text. */
    @Test
    fun whatWasJustHiddenIsNotFoundBeforeTheListIsMadeAgain() {
        show("info")
        assertEquals(listOf("Info Un", "Info Deux", "Info Trois"), shown())
        for (item in listOf(Country("BE"), Theme("news"), CountryTheme("BE", "news"), ProviderGroup("s", "all"))) {
            hide(item)
            assertEquals("$item", emptyList<String>(), shown())
            assertTrue(exists("Aucun résultat"))
            search("inf")
            assertEquals("$item", emptyList<String>(), shown())
            hide()
            assertEquals("$item shown again", 3, shown().size)
            search("info")
        }
        hide(Channel("s", "2"))
        assertEquals(listOf("Info Un", "Info Trois"), shown())
        change(listsOf(samples.filter { it.number != 2 }, personal = soir))
        assertEquals("made again", listOf("Info Un", "Info Trois"), shown())
    }

    /** Where the user put it one by one, a channel is still found; another channel that shows the same programme takes the place of the first. */
    @Test
    fun theProgrammesOfWhatWasJustHiddenGoToTheChannelsThatStay() {
        show("match")
        assertTrue(exists("· 1"))
        hide(ProviderGroup("s", "all"))
        assertTrue("in a group of the user", exists("Le Match") && exists("· 4"))
        hide(ProviderGroup("s", "all"), Channel("s", "4"))
        assertEquals(false, exists("Le Match"))
    }

    /** The user put it in a playlist: it stays when its group is hidden, before the list is made again as after; hidden itself, it goes. */
    @Test
    fun aChannelOfAPlaylistStaysWhenItsGroupIsHidden() {
        val mine = EffectivePlaylist("mine", "Mine", listOf(PlaylistChannel(Channel("s", "2"), 40, "Info Deux", listOf(Channel("s", "2")))))
        lists = listsOf(samples, personal = soir, playlists = listOf(mine))
        show("info")
        hide(Country("BE"))
        assertEquals(listOf("Info Deux"), shown())
        hide(Country("BE"), Channel("s", "2"))
        assertEquals(emptyList<String>(), shown())
    }

    /** A programme goes to a channel of the groups before one that a playlist alone shows, whatever their numbers. */
    @Test
    fun aProgrammeGoesToAPlaylistOnlyWithoutAnyOtherChannel() {
        val alone = Channel("s", "0")
        val start = Instant.parse("2026-07-10T18:00:00Z")
        val mine = EffectivePlaylist("mine", "Mine", listOf(PlaylistChannel(alone, 40, "Info Zéro", listOf(alone))))
        lists = listsOf(samples, playlists = listOf(mine)) { all -> all + (alone to all.getValue(one).copy(name = "Info Zéro", number = 0)) }
        fun shownOn(vararg channels: Channel) = findsIn(lists, FoundProgrammes(listOf(FoundProgramme(channels.toList(), start, start + 1.hours, "Le Match")), emptyList(), emptyList()), emptyList())
            .programmes.single().let { it.channel to it.details.number }
        assertEquals(one to 1, shownOn(alone, one))
        assertEquals("under its number there", alone to 40, shownOn(alone))
    }

    /** A line goes with all of its qualities, which are hidden as one; one of them alone leaves the others. */
    @Test
    fun aLineHiddenGoesWithItsQualities() {
        lists = listsOf(samples, personal = soir) { withQualities(it, 1) }
        show("info un")
        hide(Channel("s", "1-HD"))
        assertEquals(listOf("Info Un"), shown())
        hidden.value = listOf(HiddenItem(Channel("s", "1-HD"), qualities = 3))
        rest()
        assertEquals(emptyList<String>(), shown())
    }

    private fun goToFrom(name: String) {
        press(Key.DirectionUp, Key.DirectionUp)
        goTo(name)
    }

    /** A key, any one, and Back goes up again. */
    @Test
    fun anotherKeyDropsTheOfferToTakeBack() {
        show()
        goTo("Info Un")
        choose("Masquer Info Un")
        press(Key.DirectionDown, Key.Back)
        assertEquals(listOf(OrganizeGesture.HideChannel(one)), gestures)
        compose.onNodeWithTag(SEARCH_TEXT_TAG).assertIsFocused()
    }

    /** Nothing found is left: the remote is on the text, from which Back still takes back. */
    @Test
    fun theLastChannelHiddenLeavesTheRemoteOnTheText() {
        show("info un")
        goTo("Info Un")
        choose("Masquer Info Un")
        change(listsOf(samples.drop(1), personal = soir))
        compose.onNodeWithTag(SEARCH_TEXT_TAG).assertIsFocused()
        press(Key.Back)
        assertEquals(OrganizeGesture.Undo(OrganizeGesture.HideChannel(one)), gestures.last())
        change(listsOf(samples, personal = soir))
        assertEquals("Info Un", selected())
        assertEquals(emptyList<String>(), led)
    }

    /** The profile of a child: the PIN is asked for, over what was found. */
    @Test
    fun whatIsLockedAsksForThePin() {
        end = GestureEnd.Locked
        show()
        goTo("Info Un")
        choose("Masquer Info Un")
        compose.onNodeWithTag(PIN_FIELD_TAG).assertExists()
    }

    /** The channels watched last do not hold it: they are not its group. */
    @Test
    fun theChannelsWatchedLastAreNotItsGroup() {
        lists = listsOf(samples, personal = soir).withRecent(listOf(one))
        show()
        goTo("Info Un")
        choose("Masquer le groupe « Belgique »")
        assertEquals(listOf<Any>(OrganizeGesture.HideGroup(Country("BE").encode())), gestures)
    }
}
