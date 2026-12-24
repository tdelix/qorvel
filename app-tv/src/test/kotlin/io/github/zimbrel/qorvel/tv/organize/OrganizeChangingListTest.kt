package io.github.zimbrel.qorvel.tv.organize

import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.model.ChannelRanking.COUNTRY
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.core.overlay.TitleCategory
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.tv.channels.ChannelGroup
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus.CHANNELS
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus.COUNTRIES
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus.GROUPS
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.BACK
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.DOWN
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.LEFT
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.MENU
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.OK
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.UP
import io.github.zimbrel.qorvel.tv.channels.ChannelListState
import io.github.zimbrel.qorvel.tv.channels.openChannelList
import io.github.zimbrel.qorvel.tv.channels.positionIn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A gesture takes time to be written, and a refresh may change the list under a menu: no key may act on another channel. */
class OrganizeChangingListTest {

    private val favourites = ChannelGroup("FAV", listOf("news", "sport"), favourites = true)
    private val belgium = ChannelGroup("BE", listOf("one", "news", "two"))
    private val france = ChannelGroup("FR", listOf("sport", "three"))
    private val groups = listOf(favourites, belgium, france)

    private fun content(groups: List<ChannelGroup<String>>, hidden: List<ListItem> = emptyList()) =
        OrganizedList(groups, hidden, { CountryTheme(null, null) }, { null })

    private fun step(
        state: OrganizeState<String>, key: ChannelListKey, on: List<ChannelGroup<String>> = groups, hidden: List<ListItem> = emptyList(),
    ) = stepOrganize(content(on, hidden), state, key, now = 0)

    private fun OrganizeState<String>.press(vararg keys: ChannelListKey, on: List<ChannelGroup<String>> = groups) =
        keys.fold(this) { state, key -> step(state, key, on).state }

    private fun OrganizeState<String>.row(on: List<ChannelGroup<String>> = groups): Pair<String, String?>? =
        list.positionIn(on)?.let { on[it.group].key to it.channel?.let { channel -> on[it.group].channels[channel] } }

    private fun opened(channel: String = "news") = OrganizeState(openChannelList(channel, COUNTRY))

    /** Opens the menu and goes to [entry]: what hides, from a channel, is behind the one line for it. */
    private fun OrganizeState<String>.to(entry: MenuEntry): OrganizeState<String> = press(MENU).let { open ->
        val isBehind = entry in HIDINGS && MenuAction.HIDE in open.entries()
        val menu = if (isBehind) open.press(*Array(open.entries().indexOf(MenuAction.HIDE)) { DOWN }, OK) else open
        menu.press(*Array(menu.entries().indexOf(entry)) { DOWN })
    }

    private fun OrganizeState<String>.entries() = checkNotNull(menuIn(content(groups))).entries

    @Test
    fun aMenuWhoseChannelIsGoneClosesWithoutActingOnTheRowThatTookItsPlace() {
        val menu = opened("one").to(MenuAction.HIDE_CHANNEL)
        assertEquals(MenuAction.HIDE_CHANNEL, menu.menuIn(content(groups))?.selected)
        val refreshed = listOf(favourites, belgium.copy(channels = listOf("news", "two")), france)
        assertNull(menu.menuIn(content(refreshed)))
        val step = step(menu, OK, refreshed)
        assertNull(step.gesture)
        assertEquals(OrganizeMode.Browsing, step.state.mode)
    }

    @Test
    fun theMenuOfAGroupThatIsGoneCloses() {
        val menu = opened("three").press(LEFT).to(MenuAction.HIDE_GROUP)
        val step = step(menu, OK, listOf(favourites, belgium))
        assertNull(step.gesture)
        assertEquals(OrganizeMode.Browsing, step.state.mode)
        // Its channels may all have changed meanwhile: it is still the same group.
        val other = listOf(favourites, belgium, france.copy(channels = listOf("four")))
        assertEquals(OrganizeGesture.HideGroup("FR"), step(menu, OK, other).gesture)
    }

    @Test
    fun theSelectedEntryStaysWhenOthersArriveAboveIt() {
        val menu = opened().to(MenuAction.HIDE_CHANNEL)
        val mine = listOf(favourites, ChannelGroup("M1", listOf("two"), personal = true), belgium, france)
        assertEquals(MenuAction.HIDE_CHANNEL, menu.menuIn(content(mine))?.selected)
        assertEquals(OrganizeGesture.HideChannel("news"), step(menu, OK, mine).gesture)
        val adding = opened().press(MENU, on = mine).press(DOWN, DOWN, on = mine)
        assertEquals(AddToGroup("M1"), adding.menuIn(content(mine))?.selected)
        // Gone, it does not give way to another: OK would do what was not chosen.
        assertNull(adding.menuIn(content(groups)))
        assertNull(step(adding, OK, groups).gesture)
    }

    /** The menu is opened again before the list has the favourite just added, or no longer has the one just removed. */
    @Test
    fun theMenuStaysOnTheFavouriteThatWasAddedOrRemovedMeanwhile() {
        val added = listOf(favourites.copy(channels = listOf("news", "sport", "one")), belgium, france)
        val adding = opened("one").to(MenuAction.ADD_FAVOURITE)
        assertEquals(MenuAction.REMOVE_FAVOURITE, adding.menuIn(content(added))?.selected)
        assertEquals(OrganizeGesture.RemoveFavourite("one"), step(adding, OK, added).gesture)
        val next = checkNotNull(adding.menuIn(content(added))).entries[1]
        assertEquals(next, adding.press(DOWN, on = added).menuIn(content(added))?.selected)

        val removing = adding.press(BACK).press(MENU, on = added)
        assertEquals(MenuAction.REMOVE_FAVOURITE, removing.menuIn(content(added))?.selected)
        assertEquals(MenuAction.ADD_FAVOURITE, removing.menuIn(content(groups))?.selected)
        assertEquals(OrganizeGesture.AddFavourite("one"), step(removing, OK, groups).gesture)
    }

    @Test
    fun anyOtherEntryThatIsGoneStillClosesTheMenuWhenTheFavouriteChangesToo() {
        val mine = listOf(favourites, ChannelGroup("M1", listOf("two"), personal = true), belgium, france)
        val joining = opened("one").press(MENU, on = mine).press(DOWN, DOWN, on = mine)
        assertEquals(AddToGroup("M1"), joining.menuIn(content(mine))?.selected)
        val changed = listOf(favourites.copy(channels = listOf("news", "sport", "one")), belgium, france)
        assertNull(joining.menuIn(content(changed)))
        val step = step(joining, OK, changed)
        assertNull(step.gesture)
        assertEquals(OrganizeMode.Browsing, step.state.mode)
    }

    @Test
    fun aMoveWhoseChannelIsGoneStops() {
        val moving = opened("one").to(MenuAction.MOVE).press(OK, DOWN)
        assertEquals(listOf("news", "one", "two"), moving.shown(groups)[1].channels)
        val refreshed = listOf(favourites, belgium.copy(channels = listOf("news", "two")), france)
        assertEquals(refreshed, moving.shown(refreshed))
        val step = step(moving, OK, refreshed)
        assertNull(step.gesture)
        assertEquals(OrganizeMode.Browsing, step.state.mode)
    }

    @Test
    fun aMoveStaysInAGroupThatGotShorter() {
        val moving = opened("one").to(MenuAction.MOVE).press(OK, DOWN, DOWN)
        val shorter = listOf(favourites, belgium.copy(channels = listOf("one", "two")), france)
        assertEquals(listOf("two", "one"), moving.shown(shorter)[1].channels)
        assertEquals(OrganizeGesture.MoveChannel("BE", "one", after = "two", before = null), step(moving, OK, shorter).gesture)
    }

    @Test
    fun channelsThatComeOrGoAboveDoNotMoveTheOneBeingMoved() {
        val longer = listOf(favourites, belgium.copy(channels = listOf("zero") + belgium.channels), france)
        val still = opened("one").to(MenuAction.MOVE).press(OK)
        assertEquals(longer, still.shown(longer))
        assertNull("it was not moved", step(still, OK, longer).gesture)
        assertEquals(OrganizeGesture.MoveChannel("BE", "one", after = "news", before = "two"), step(still.press(DOWN), OK, longer).gesture)
        val shorter = listOf(favourites, belgium.copy(channels = listOf("news", "two")), france)
        assertNull(step(opened("two").to(MenuAction.MOVE).press(OK), OK, shorter).gesture)
        assertEquals(listOf("zero", "news", "one", "two"), still.press(DOWN).shown(longer)[1].channels)
    }

    @Test
    fun aGroupMadeWhileAMenuOrAMoveIsOpenDoesNotTakeItsPlace() {
        val mine = listOf(favourites, ChannelGroup<String>("M1", emptyList(), personal = true), belgium, france)
        for (entry in listOf(MenuAction.HIDE_CHANNEL, MenuAction.MOVE)) {
            val open = opened().to(entry).let { if (entry == MenuAction.MOVE) it.press(OK, DOWN) else it }
            val made = open.onGroupMade("M1")
            assertEquals("BE" to "news", made.row(mine))
            assertEquals(step(open, OK, mine).gesture, step(made, OK, mine).gesture)
            made.shown(mine)
        }
    }

    @Test
    fun theCursorLeavesWhatIsHiddenBeforeItIsWritten() {
        val hidden = step(opened().to(MenuAction.HIDE_CHANNEL), OK).state
        assertEquals("BE" to "two", hidden.row())
        // Once written, the channel is gone from the favourites too, above: the cursor does not slip by a row.
        val written = listOf(favourites.copy(channels = listOf("sport")), belgium.copy(channels = listOf("one", "two")), france)
        assertEquals("BE" to "two", hidden.row(written))
        assertEquals("not written yet once undone", "BE" to "news", step(hidden, BACK, written).state.row())
    }

    @Test
    fun theLastChannelHiddenLeavesAnEmptyList() {
        val only = listOf(ChannelGroup("BE", listOf("news")))
        val step = step(OrganizeState(openChannelList("news", COUNTRY)).press(MENU, DOWN, DOWN, DOWN, DOWN, DOWN, DOWN, OK, on = only), OK, only)
        assertEquals(OrganizeGesture.HideChannel("news"), step.gesture)
        assertNull(step.state.row(emptyList()))
        assertEquals(OrganizeGesture.Undo(OrganizeGesture.HideChannel("news")), step(step.state, BACK, emptyList()).gesture)
        for (key in ChannelListKey.entries) assertNull("$key", step(step.state.copy(undo = null), key, emptyList()).gesture)
        assertEquals(OrganizeMode.Browsing, step(step.state, MENU, emptyList()).state.mode)
    }

    @Test
    fun aThemeOfACountryMovesUnderIt() {
        val themes = listOf("FR" to "sport", "BE" to "sport", "BE" to "news", "DE" to "news")
            .map { (country, theme) -> ChannelGroup("$country/$theme", listOf("$country $theme"), country = Country(country)) }
        fun gesture(channel: String, vararg keys: ChannelListKey): OrganizeGesture<String>? {
            val menu = OrganizeState(openChannelList(channel, ChannelRanking.COUNTRY_THEME)).press(LEFT, MENU, on = themes)
            return step(menu.copy(mode = OrganizeMode.Menu(MenuAction.MOVE)).press(OK, *keys, on = themes), OK, themes).gesture
        }
        assertEquals(OrganizeGesture.MoveGroup("BE/news", after = null, before = "BE/sport"), gesture("BE news", UP, UP))
        assertNull(gesture("BE news", DOWN))
        assertNull(gesture("BE sport", UP))
        assertNull(gesture("FR sport", DOWN))
    }

    private val themes = listOf("FR" to "sport", "FR" to "news", "BE" to "sport")
        .map { (country, theme) -> ChannelGroup("$country/$theme", listOf("$country $theme"), country = Country(country)) }

    private fun OrganizeState<String>.hidingTheGroup(): OrganizeState<String> {
        val menu = press(MENU, on = themes)
        val entries = checkNotNull(menu.menuIn(content(themes))).entries
        return step(menu.press(*Array(entries.indexOf(MenuAction.HIDE_GROUP)) { DOWN }, on = themes), OK, themes).state
    }

    /** A theme hidden in a country open leaves the remote on its neighbour there; the last one of its country folds it, the remote on the next country. */
    @Test
    fun aThemeHiddenLeavesTheRemoteInItsCountryElseOnTheNextCountry() {
        val sport = OrganizeState(openChannelList("FR sport", ChannelRanking.COUNTRY_THEME)).press(LEFT, on = themes)
        val hidden = sport.hidingTheGroup()
        assertEquals("FR/news" to "FR news", hidden.row(themes))
        assertEquals(GROUPS, hidden.list.focus)
        val belgium = OrganizeState(openChannelList("BE sport", ChannelRanking.COUNTRY_THEME)).press(LEFT, on = themes).hidingTheGroup()
        assertEquals("the country before, none being after", "FR/sport" to "FR sport", belgium.row(themes))
        assertEquals(COUNTRIES, belgium.list.focus)
        val news = OrganizeState(openChannelList("FR news", ChannelRanking.COUNTRY_THEME)).press(LEFT, on = themes)
        val france = listOf(themes[1], themes[2])
        val alone = step(news.press(MENU, on = france).let { menu ->
            menu.press(*Array(checkNotNull(menu.menuIn(content(france))).entries.indexOf(MenuAction.HIDE_GROUP)) { DOWN }, on = france)
        }, OK, france).state
        assertEquals("the next country", "BE/sport" to "BE sport", alone.row(france))
        assertEquals(COUNTRIES, alone.list.focus)
    }

    /** On the country of [channel], folded, its menu open on what hides it. */
    private fun hidingTheCountryOf(channel: String, on: List<ChannelGroup<String>> = themes): OrganizeState<String> {
        val menu = OrganizeState(openChannelList(channel, ChannelRanking.COUNTRY_THEME)).press(LEFT, LEFT, MENU, on = on)
        val entries = checkNotNull(menu.menuIn(content(on))) { "no menu" }.entries
        return menu.press(*Array(entries.indexOf(MenuAction.HIDE_COUNTRY)) { DOWN }, on = on)
    }

    /** The themes all go at once: the remote goes on to the next country, else to the one before, else to what is above them. */
    @Test
    fun aCountryHiddenLeavesTheRemoteOnTheNextLineOfTheColumn() {
        val france = step(hidingTheCountryOf("FR news"), OK, themes)
        assertEquals(OrganizeGesture.HideCountry("FR"), france.gesture)
        assertEquals("BE/sport" to "BE sport", france.state.row(themes))
        assertEquals(COUNTRIES, france.state.list.focus)
        val belgium = step(hidingTheCountryOf("BE sport"), OK, themes)
        assertEquals("the country before, none being after", "FR/sport" to "FR sport", belgium.state.row(themes))
        assertEquals(COUNTRIES, belgium.state.list.focus)
        val alone = listOf(favourites, themes[0], themes[1])
        val last = step(hidingTheCountryOf("FR news", alone), OK, alone)
        assertEquals("no country is left", "FAV" to "news", last.state.row(alone))
        assertEquals(GROUPS, last.state.list.focus)
    }

    /** The theme the country would open on went away under its menu: another country may have taken its place. */
    @Test
    fun theMenuOfACountryThatIsGoneCloses() {
        val menu = hidingTheCountryOf("FR news")
        val step = step(menu, OK, listOf(themes[2]))
        assertNull(step.gesture)
        assertEquals(OrganizeMode.Browsing, step.state.mode)
        val other = listOf(themes[0], themes[1].copy(channels = listOf("FR other")), themes[2])
        assertEquals("its channels alone changed", OrganizeGesture.HideCountry("FR"), step(menu, OK, other).gesture)
    }

    /** The menu was opened on the theme the country would open on: without it, the menu closes though the country has others. */
    @Test
    fun theMenuOfACountryClosesOnceTheThemeItWasOpenedOnIsGone() {
        val menu = hidingTheCountryOf("FR news")
        val refreshed = listOf(themes[0], themes[2])
        assertNull(menu.menuIn(content(refreshed)))
        val step = step(menu, OK, refreshed)
        assertNull(step.gesture)
        assertEquals(OrganizeMode.Browsing, step.state.mode)
    }

    /** Hides the group of [channel] from the column of the groups. */
    private fun hidingTheGroupOf(channel: String, on: List<ChannelGroup<String>>): OrganizeStep<String> {
        val menu = opened(channel).press(LEFT, MENU, on = on)
        val entries = checkNotNull(menu.menuIn(content(on))) { "no menu" }.entries
        return step(menu.press(*Array(entries.indexOf(MenuAction.HIDE_GROUP)) { DOWN }, on = on), OK, on)
    }

    /** The channels watched last go with the country, or the group, that they were all of: the remote passes their line. */
    @Test
    fun theRemoteDoesNotGoToTheChannelsWatchedLastWhenTheyGoToo() {
        val recent = ChannelGroup("recent", listOf("FR news", "FR sport"), recent = true)
        val country = listOf(favourites, recent, themes[0], themes[1])
        val ofCountry = step(hidingTheCountryOf("FR news", country), OK, country)
        assertEquals(OrganizeGesture.HideCountry("FR"), ofCountry.gesture)
        assertEquals("FAV" to "news", ofCountry.state.row(country))
        assertEquals(GROUPS, ofCountry.state.list.focus)
        val group = listOf(favourites, recent.copy(channels = listOf("three")), france)
        val ofGroup = hidingTheGroupOf("three", group)
        assertEquals(OrganizeGesture.HideGroup("FR"), ofGroup.gesture)
        assertEquals("FAV" to "news", ofGroup.state.row(group))
        assertEquals(GROUPS, ofGroup.state.list.focus)
    }

    /** One of them is elsewhere in the list too, in the favourites or in a playlist: their line stays. */
    @Test
    fun theRemoteGoesToTheChannelsWatchedLastWhenOneOfThemStays() {
        val recent = ChannelGroup("recent", listOf("three", "sport"), recent = true)
        val kept = listOf(favourites, recent, france)
        assertEquals("recent" to "three", hidingTheGroupOf("three", kept).state.row(kept))
        val listed = listOf(ChannelGroup("P", listOf("three"), playlist = true), recent.copy(channels = listOf("three")), france)
        assertEquals("recent" to "three", hidingTheGroupOf("three", listed).state.row(listed))
    }

    /** What [ticked] tells is hidden at once, the remote being on the line of [group] in the column of the groups. */
    private fun hidingTicked(
        ticked: Selection<String>, on: List<ChannelGroup<String>>, group: String, focus: ChannelListFocus = GROUPS, placeOf: (String) -> CountryTheme = { CountryTheme(null, null) },
    ): OrganizeState<String> {
        val list = ChannelListState(if (focus == COUNTRIES) ChannelRanking.COUNTRY_THEME else COUNTRY, focus, on.first { it.key == group }.channels.first(), group)
        val asked = OrganizeState(list, OrganizeMode.Selecting(panel = BatchAction.HIDE), ticked = ticked)
        val step = stepOrganize(OrganizedList(on, emptyList(), placeOf, { null }), asked, OK, now = 0)
        assertTrue("${step.gesture}", step.gesture is OrganizeGesture.HideAll)
        return step.state
    }

    /** The line the remote is on, or would go to, is gone once all its channels are: it goes on to one that has some left. */
    @Test
    fun channelsHiddenAtOnceLeaveTheRemoteOnALineThatStays() {
        val on = listOf(favourites.copy(channels = listOf("news")), ChannelGroup("recent", listOf("three"), recent = true), france)
        val fromRecent = hidingTicked(Selection(channels = setOf("three")), on, "recent")
        assertEquals("the next line, with what is left of it", "FR", fromRecent.list.group)
        assertEquals(GROUPS, fromRecent.list.focus)
        val fromFrance = hidingTicked(Selection(channels = setOf("sport", "three")), on, "FR")
        assertEquals("neither its own line nor those watched last", "FAV" to "news", fromFrance.row(on))
        assertEquals(GROUPS, fromFrance.list.focus)
    }

    @Test
    fun aCountryTickedAndHiddenLeavesTheRemoteOnALineThatStays() {
        val recent = ChannelGroup("recent", listOf("FR news"), recent = true)
        val ticked = Selection<String>(countries = setOf(Country("FR")))
        val on = listOf(favourites, recent, themes[0], themes[1])
        val gone = hidingTicked(ticked, on, "FR/news", COUNTRIES)
        assertEquals("FAV" to "news", gone.row(on))
        assertEquals("no country is left", GROUPS, gone.list.focus)
        val listed = listOf(ChannelGroup("P", listOf("FR news"), playlist = true), recent, themes[0], themes[1])
        val kept = hidingTicked(ticked, listed, "FR/news", COUNTRIES) { CountryTheme(it.substringBefore(' '), it.substringAfter(' ')) }
        assertEquals("a playlist keeps it in the list", "recent" to "FR news", kept.row(listed))
        assertEquals(GROUPS, kept.list.focus)
    }

    /** The line of the favourites goes with the last of them, though each is in its own group still. */
    @Test
    fun allTheFavouritesTakenOutFromTheirLineLeaveTheRemoteOnTheNextOne() {
        fun onTheirLine(vararg ticked: String, mode: OrganizeMode) =
            OrganizeState(ChannelListState(COUNTRY, GROUPS, "news", "FAV"), mode, ticked = Selection(channels = ticked.toSet()))
        val panel = OrganizeMode.Selecting(panel = BatchAction.REMOVE_FAVOURITES)
        val some = step(onTheirLine("news", mode = panel), OK)
        assertEquals(OrganizeGesture.RemoveFavourites(setOf("news")), some.gesture)
        assertEquals("one is left", "FAV" to GROUPS, some.state.list.group to some.state.list.focus)
        val all = step(onTheirLine("news", "sport", mode = panel), OK)
        val removal = OrganizeGesture.RemoveFavourites(setOf("news", "sport"))
        assertEquals(removal, all.gesture)
        assertEquals("BE" to GROUPS, all.state.list.group to all.state.list.focus)
        val back = step(all.state, BACK)
        assertEquals(OrganizeGesture.Undo(removal), back.gesture)
        assertEquals(onTheirLine("news", "sport", mode = OrganizeMode.Selecting()), back.state)
    }

    @Test
    fun aMoveWhoseGroupIsGoneStops() {
        val moving = opened("three").press(LEFT).to(MenuAction.MOVE).press(OK, UP)
        assertEquals(listOf("FAV", "FR", "BE"), moving.shown(groups).map { it.key })
        val refreshed = listOf(favourites, belgium)
        assertEquals(refreshed, moving.shown(refreshed))
        val step = step(moving, OK, refreshed)
        assertNull(step.gesture)
        assertEquals(OrganizeMode.Browsing, step.state.mode)
    }

    /** It moves as far as it was asked to, wherever the others are by then. */
    @Test
    fun groupsThatComeOrGoDoNotMoveTheOneBeingMoved() {
        val spain = ChannelGroup("ES", listOf("four"))
        val more = listOf(favourites, spain, belgium, france)
        val still = opened("one").press(LEFT).to(MenuAction.MOVE).press(OK)
        assertEquals(more, still.shown(more))
        assertNull("it was not moved", step(still, OK, more).gesture)
        assertEquals(OrganizeGesture.MoveGroup("BE", after = "FR", before = null), step(still.press(DOWN), OK, more).gesture)
        assertNull("alone, it stays", step(still.press(DOWN), OK, listOf(favourites, belgium)).gesture)
    }

    /** No row has a menu any more: the menu key leads to what is hidden itself. */
    @Test
    fun onceEverythingIsHiddenTheMenuKeyOpensTheHiddenItems() {
        val items = listOf(Country("BE"), Country("FR"))
        val empty = OrganizeState(openChannelList("news", COUNTRY))
        val opened = step(empty, MENU, emptyList(), items)
        assertEquals(OrganizeMode.HiddenItems(Country("BE")), opened.state.mode)
        val shown = step(opened.state, OK, emptyList(), items)
        assertEquals(OrganizeGesture.Show(Country("BE")), shown.gesture)
        assertEquals(OrganizeMode.Browsing, step(shown.state, BACK, hidden = items.drop(1)).state.mode)
        val content = OrganizedList<String>(emptyList(), items, placeOf = { CountryTheme(null, null) }, programmesOf = { null }, actions = setOf(MenuAction.HIDE_COUNTRY))
        assertEquals("not offered", OrganizeMode.Browsing, stepOrganize(content, empty, MENU, now = 0).state.mode)
    }

    /** A list without a channel, of a source of movies alone or not read yet: what is hidden elsewhere says nothing of it. */
    @Test
    fun theCategoriesHiddenDoNotTellThatEveryChannelIs() {
        val empty = OrganizeState(openChannelList("news", COUNTRY))
        val categories = TitleKind.entries.map { TitleCategory(it, "s", "1") }
        fun isAllHidden(hidden: List<ListItem>) =
            empty.isAllHidden(OrganizedList<String>(emptyList(), hidden, placeOf = { CountryTheme(null, null) }, programmesOf = { null }))
        assertFalse(isAllHidden(categories))
        assertEquals(OrganizeMode.Browsing, step(empty, MENU, emptyList(), categories).state.mode)
        assertTrue(isAllHidden(categories + Country("BE")))
    }

    @Test
    fun channelsWithoutACountryNorAThemeAreHiddenTogether() {
        val step = step(opened("one").to(MenuAction.HIDE_THEME), OK)
        assertEquals(OrganizeGesture.HideTheme(null), step.gesture)
        assertEquals("the favourites alone stay, from their first row", "FAV" to "news", step.state.row())
        val groups = listOf(belgium, france)
        assertEquals("nothing stays", "BE" to "one", step(opened("one").to(MenuAction.HIDE_THEME), OK, groups).state.row(groups))
    }

    @Test
    fun okOnAHiddenItemThatIsBeingShownAsksForItAgainRatherThanForAnother() {
        val items = listOf(Theme("kids"), Theme("film"))
        val panel = step(opened().to(MenuAction.HIDDEN_ITEMS).press(OK), DOWN, hidden = items).state
        val asked = step(panel, OK, hidden = items)
        assertEquals(OrganizeGesture.Show(Theme("film")), asked.gesture)
        assertEquals(asked.gesture, step(asked.state, OK, hidden = items).gesture)
        assertEquals(OrganizeGesture.Show(Theme("kids")), step(asked.state, OK, hidden = items.take(1)).gesture)
        assertEquals(CHANNELS, step(asked.state, BACK, hidden = items).state.list.focus)
    }

    @Test
    fun theHiddenItemReachedStaysSelectedWhenAnotherIsShownAgain() {
        val items = listOf("kids", "film", "doc", "music").map(::Theme)
        val opened = step(opened().to(MenuAction.HIDDEN_ITEMS), OK, hidden = items).state
        val second = step(opened, DOWN, hidden = items).state
        val next = step(step(second, OK, hidden = items).state, DOWN, hidden = items).state
        val written = items - Theme("film")
        assertEquals(OrganizeGesture.Show(Theme("doc")), step(next, OK, hidden = written).gesture)
        assertEquals("the next one takes its place", OrganizeGesture.Show(Theme("doc")), step(second, OK, hidden = written).gesture)
    }

    /** The selection keeps what leaves the list: it no longer counts, and counts again once back; nothing acts on it meanwhile. */
    @Test
    fun whatIsTickedOutlivesANewList() {
        val selecting = opened("one").to(MenuAction.SELECT_MANY).press(OK).press(DOWN, OK).press(LEFT, DOWN, OK)
        assertEquals(Selection(channels = setOf("one", "news"), groups = setOf("FR")), selecting.ticked)
        assertEquals(SelectionCount(2, 1), selecting.ticked.presentIn(groups))
        val refreshed = listOf(favourites, belgium.copy(channels = listOf("one", "two")))
        val after = selecting.press(UP, on = refreshed)
        assertEquals(selecting.ticked, after.ticked)
        assertEquals("news, in the favourites still", SelectionCount(2, 0), after.ticked.presentIn(refreshed))
        val gone = listOf(favourites.copy(channels = listOf("sport")), belgium.copy(channels = listOf("one", "two")))
        assertEquals(SelectionCount(1, 0), after.ticked.presentIn(gone))
        assertEquals(listOf(BatchAction.HIDE, BatchAction.MOVE, BatchAction.ADD_TO_GROUP, BatchAction.ADD_TO_PLAYLIST, BatchAction.ADD_FAVOURITES), batchActions(after.ticked, gone, gone[1]))
        assertEquals(SelectionCount(2, 1), after.ticked.presentIn(groups))
    }

    /** Everything hidden meanwhile, the mode ends at the next key, as a menu whose row is gone. */
    @Test
    fun theSelectionEndsWithTheListOnceNothingIsLeft() {
        val selecting = opened("one").to(MenuAction.SELECT_MANY).press(OK)
        val step = step(selecting, DOWN, on = listOf(favourites.copy(channels = emptyList())), hidden = listOf(Country("BE")))
        assertEquals(OrganizeMode.Browsing, step.state.mode)
        assertEquals(Selection<String>(), step.state.ticked)
    }
}
