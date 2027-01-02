package io.github.zimbrel.qorvel.tv.organize

import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.model.ChannelRanking.COUNTRY
import io.github.zimbrel.qorvel.core.model.ChannelRanking.COUNTRY_THEME
import io.github.zimbrel.qorvel.core.model.ChannelRanking.THEME
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.tv.channels.ChannelGroup
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus
import io.github.zimbrel.qorvel.tv.channels.ChannelListState
import io.github.zimbrel.qorvel.tv.channels.InsetShows
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus.CHANNELS
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus.COUNTRIES
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus.GROUPS
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus.PROGRAMMES
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.BACK
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.DOWN
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.LEFT
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.MENU
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.NEXT_GROUP
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.OK
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.PREVIOUS_GROUP
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.RIGHT
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.UP
import io.github.zimbrel.qorvel.tv.channels.ChannelListOutcome
import io.github.zimbrel.qorvel.tv.channels.SampleChannels
import io.github.zimbrel.qorvel.tv.channels.SampleChannels.ARENA_2
import io.github.zimbrel.qorvel.tv.channels.SampleChannels.HEXA
import io.github.zimbrel.qorvel.tv.channels.SampleChannels.INFO_24
import io.github.zimbrel.qorvel.tv.channels.SampleChannels.LAGUNE_KIDS
import io.github.zimbrel.qorvel.tv.channels.SampleChannels.RITMO
import io.github.zimbrel.qorvel.tv.channels.SampleChannels.SOL_TV
import io.github.zimbrel.qorvel.tv.channels.openChannelList
import io.github.zimbrel.qorvel.tv.channels.positionIn
import io.github.zimbrel.qorvel.tv.channels.selectedBy
import io.github.zimbrel.qorvel.tv.guide.SampleGuide.NOW
import io.github.zimbrel.qorvel.tv.guide.SampleGuide.at
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The menus, the moves and the hidden items, over [SampleChannels] as [SampleOrganization] keeps them. */
class OrganizeReducerTest {

    /** The list with what its user made of it, the last gesture and how the list closed, if it did. */
    private data class Screen(
        val state: OrganizeState<Int>,
        val user: SampleOrganization = SampleOrganization(),
        val gesture: OrganizeGesture<Int>? = null,
        val outcome: ChannelListOutcome<Int>? = null,
        /** The qualities each channel stands for, and those given a line of their own. */
        val qualities: Map<Int, List<Int>> = emptyMap(),
        val alone: Set<Int> = emptySet(),
        val engine: EngineChoice = EngineChoice.AUTOMATIC,
        /** The other sources the channels are of. */
        val elsewhere: String? = null,
        val actions: Set<MenuAction> = MenuAction.entries.toSet(),
        /** What plays in the window over the list. */
        val inWindow: InsetShows<Int>? = null,
    ) {
        val ranking get() = state.list.ranking
        val kept get() = user.groups(ranking)
        val shown get() = state.shown(kept)
        val content get() = OrganizedList(
            kept, user.hiddenItems(), SampleChannels::placeOf, SampleChannels::programmes, actions, inWindow = inWindow,
            variantsOf = { qualities[it].orEmpty() }, isAlone = { it in alone }, engineOf = { engine }, alsoAt = { elsewhere },
        )
        val menu get() = state.menuIn(content)

        /** Group key and channel of the selected row. */
        val row: Pair<String, Int?> get() = shown.let { groups ->
            val position = checkNotNull(state.list.positionIn(groups))
            groups[position.group].key to position.channel?.let { groups[position.group].channels[it] }
        }

        fun channelsOf(group: String): List<Int> = shown.first { it.key == group }.channels

        fun press(vararg keys: ChannelListKey): Screen = keys.fold(this) { screen, key ->
            check(screen.outcome == null || screen.outcome is ChannelListOutcome.Remind) { "$key on a closed list" }
            val step = stepOrganize(screen.content, screen.state, key, NOW)
            val user = step.gesture?.let { screen.user.after(it, screen.ranking) } ?: screen.user
            val made = step.gesture == OrganizeGesture.NewGroup(null)
            val state = if (made) step.state.onGroupMade(user.groups(screen.ranking).last { it.personal }.key) else step.state
            screen.copy(state = state, user = user, gesture = step.gesture, outcome = step.outcome)
        }

        /** Opens the menu and chooses [entry]. */
        fun choose(entry: MenuEntry): Screen = press(MENU).to(entry).press(OK)

        /** In the open menu, goes to [entry]: what hides, from a channel, is behind the one line for it. */
        fun to(entry: MenuEntry): Screen {
            val open = checkNotNull(menu) { "no menu" }
            if (entry in HIDINGS && MenuAction.HIDE in open.entries) return to(MenuAction.HIDE).press(OK).to(entry)
            val offset = open.entries.indexOf(entry).also { check(it >= 0) { "no $entry in $open" } } - open.entries.indexOf(open.selected)
            return press(*Array(abs(offset)) { if (offset > 0) DOWN else UP })
        }
    }

    /** On [channel], in [group], or else in the group its number gives it. */
    private fun opened(
        channel: Int = HEXA,
        ranking: ChannelRanking = COUNTRY,
        user: SampleOrganization = SampleOrganization(),
        group: String? = null,
        actions: Set<MenuAction> = MenuAction.entries.toSet(),
    ) = Screen(OrganizeState(ChannelListState(ranking, CHANNELS, channel, group)), user, actions = actions)

    /** On the favourites, past what makes a playlist: channel 6, 3, 12 then 8. */
    private fun favourites(user: SampleOrganization = SampleOrganization()) = opened(user = user).press(LEFT, UP, UP, UP, RIGHT)

    // The menus.

    /** On the engine in use, for all the qualities of the line; a group has none. */
    @Test
    fun theMenuOfAChannelListsWhatMayReadIt() {
        val line = opened().copy(qualities = mapOf(HEXA to listOf(HEXA, 901)), engine = EngineChoice.MEDIA3)
        val listed = line.choose(MenuAction.CHOOSE_ENGINE)
        assertEquals(EngineChoice.entries.map(::UseEngine), listed.menu?.entries)
        assertEquals(UseEngine(EngineChoice.MEDIA3), listed.menu?.selected)
        val chosen = listed.press(DOWN, OK)
        assertEquals(OrganizeGesture.ChooseEngine(listOf(HEXA, 901), EngineChoice.LIBVLC), chosen.gesture)
        assertNull(chosen.menu)
        assertNull(listed.press(BACK).gesture)
        assertFalse(MenuAction.CHOOSE_ENGINE in checkNotNull(opened().press(LEFT, MENU).menu).entries)
    }

    /** What may be chosen ends while it is listed: a proxy came. OK keeps no choice then. */
    @Test
    fun whatMayReadAChannelIsListedNoMoreOnceItIsNoLongerOffered() {
        val listed = opened().choose(MenuAction.CHOOSE_ENGINE).copy(actions = MenuAction.entries.toSet() - MenuAction.CHOOSE_ENGINE)
        assertNull(listed.menu)
        val pressed = listed.press(OK)
        assertNull(pressed.gesture)
        assertEquals("the key closes it", OrganizeMode.Browsing, pressed.state.mode)
    }

    /** It only asks: the menu closes, nothing is taken back by Back. */
    @Test
    fun aChannelOfSeveralSourcesOffersToAnswerAboutThem() {
        val line = opened().copy(elsewhere = "Orage")
        val entries = checkNotNull(line.press(MENU).menu).entries
        assertEquals("known after the others, it moves none", checkNotNull(opened().press(MENU).menu).entries + AlsoAt("Orage"), entries)
        val asked = line.choose(AlsoAt("Orage"))
        assertEquals(SameGesture.Ask(HEXA), asked.gesture)
        assertNull(asked.menu)
        assertFalse(checkNotNull(opened().press(MENU).menu).entries.any { it is AlsoAt })
    }

    /** One more source is found while the menu is open, the remote on it. */
    @Test
    fun theMenuStaysOpenWhereTheOtherSourcesChange() {
        val open = opened().copy(elsewhere = "Orage").press(MENU, *Array(20) { DOWN })
        assertEquals(AlsoAt("Orage"), open.menu?.selected)
        val more = open.copy(elsewhere = "Orage, Brume")
        assertEquals(AlsoAt("Orage, Brume"), more.menu?.selected)
        assertEquals(MenuAction.HIDDEN_ITEMS, more.press(UP).menu?.selected)
        assertEquals(SameGesture.Ask(HEXA), more.press(OK).gesture)
    }

    /** The qualities of a line are offered one by one, for one to have its own line; one that has is offered to go back to it. */
    @Test
    fun aLineOfSeveralQualitiesOffersToSeparateOneAndASeparatedChannelToGoBack() {
        val line = opened().copy(qualities = mapOf(HEXA to listOf(HEXA, 901, 902)))
        val menu = checkNotNull(line.press(MENU).menu)
        assertEquals(MenuAction.HIDE, menu.entries[menu.entries.indexOf(MenuAction.SEPARATE_VARIANT) + 1])
        assertFalse(MenuAction.REGROUP_VARIANTS in menu.entries)

        val listed = line.choose(MenuAction.SEPARATE_VARIANT)
        assertEquals(listOf(SeparateVariant(HEXA), SeparateVariant(901), SeparateVariant(902)), listed.menu?.entries)
        assertEquals(OrganizeGesture.SetAlone(901, isAlone = true), listed.press(DOWN, OK).gesture)
        assertNull(listed.press(BACK).menu)

        val alone = opened().copy(alone = setOf(HEXA))
        assertFalse(MenuAction.SEPARATE_VARIANT in checkNotNull(alone.press(MENU).menu).entries)
        assertEquals(OrganizeGesture.SetAlone(HEXA, isAlone = false), alone.choose(MenuAction.REGROUP_VARIANTS).gesture)
        assertFalse(MenuAction.SEPARATE_VARIANT in checkNotNull(opened().press(MENU).menu).entries)
    }

    @Test
    fun theMenuOfAChannelDependsOnTheRankingAndItsGroup() {
        val entries = listOf(
            MenuAction.ADD_FAVOURITE, MenuAction.ADD_TO_PLAYLIST, MenuAction.NEW_GROUP, MenuAction.RENAME, MenuAction.CHANGE_LOGO, MenuAction.MOVE,
            MenuAction.HIDE, MenuAction.CHOOSE_ENGINE, MenuAction.SELECT_MANY, MenuAction.HIDDEN_ITEMS,
        )
        val hiding = mapOf(
            COUNTRY to listOf(MenuAction.HIDE_GROUP, MenuAction.HIDE_THEME),
            THEME to listOf(MenuAction.HIDE_GROUP, MenuAction.HIDE_COUNTRY),
            COUNTRY_THEME to listOf(MenuAction.HIDE_GROUP, MenuAction.HIDE_COUNTRY, MenuAction.HIDE_THEME),
        )
        for ((ranking, hides) in hiding) {
            val menu = opened(ranking = ranking).press(MENU).menu
            assertEquals("$ranking", entries, menu?.entries)
            assertEquals(HEXA, menu?.channel)
            assertEquals("$ranking", listOf(MenuAction.HIDE_CHANNEL) + hides, opened(ranking = ranking).choose(MenuAction.HIDE).menu?.entries)
        }
    }

    /** One line leads to all that may be hidden, the channel first; Back and Left go back to that line, and then close the menu. */
    @Test
    fun whatMayBeHiddenIsBehindOneLineAndBackReturnsToIt() {
        val menu = opened(ranking = COUNTRY_THEME).press(MENU).to(MenuAction.HIDE)
        val hiding = menu.press(OK)
        assertNull("nothing is hidden yet", hiding.gesture)
        assertEquals(MenuAction.HIDE_CHANNEL, hiding.menu?.selected)
        assertEquals(true, hiding.menu?.isOfHiding)
        for (key in listOf(BACK, LEFT)) {
            val back = hiding.press(DOWN, key)
            assertEquals("$key", menu, back)
            assertNull(back.press(key).menu)
            assertEquals(menu.row, back.press(key).row)
        }
        val hidden = hiding.press(DOWN, OK)
        assertEquals(OrganizeGesture.HideGroup("FR/gen"), hidden.gesture)
        assertNull(hidden.menu)
        assertEquals("the menu does not come back with it", OrganizeMode.Browsing, hidden.press(BACK).state.mode)
    }

    /** What the app cannot do is not offered; without anything to hide, there is no line for it. */
    @Test
    fun theLineThatHidesIsThereAsSoonAsSomethingMayBe() {
        val one = opened(actions = setOf(MenuAction.RENAME, MenuAction.HIDE_THEME)).press(MENU)
        assertEquals(listOf(MenuAction.RENAME, MenuAction.HIDE), one.menu?.entries)
        assertEquals(listOf(MenuAction.HIDE_THEME), one.press(DOWN, OK).menu?.entries)
        assertEquals(listOf(MenuAction.RENAME), opened(actions = setOf(MenuAction.RENAME, MenuAction.HIDE)).press(MENU).menu?.entries)
    }

    @Test
    fun theFavouritesAreNotHiddenFromTheMenuOfTheirChannels() {
        val menu = favourites().press(MENU).menu
        assertEquals(
            listOf(
                MenuAction.REMOVE_FAVOURITE, MenuAction.ADD_TO_PLAYLIST, MenuAction.NEW_GROUP, MenuAction.RENAME, MenuAction.CHANGE_LOGO, MenuAction.MOVE,
                MenuAction.HIDE, MenuAction.CHOOSE_ENGINE, MenuAction.SELECT_MANY, MenuAction.HIDDEN_ITEMS,
            ),
            menu?.entries,
        )
        assertEquals(listOf(MenuAction.HIDE_CHANNEL, MenuAction.HIDE_THEME), favourites().choose(MenuAction.HIDE).menu?.entries)
        assertEquals("a favourite is one in any group", MenuAction.REMOVE_FAVOURITE, opened(INFO_24).press(MENU).menu?.entries?.first())
    }

    @Test
    fun aChannelIsAddedToThePersonalGroupsItIsNotIn() {
        val one = opened().choose(MenuAction.NEW_GROUP)
        val user = opened(LAGUNE_KIDS, user = one.user).choose(MenuAction.NEW_GROUP).user
        val adding = { channel: Int -> opened(channel, user = user).press(MENU).menu?.entries?.filterIsInstance<AddToGroup>() }
        assertEquals(listOf(AddToGroup("M2")), adding(HEXA))
        assertEquals(listOf(AddToGroup("M1"), AddToGroup("M2")), adding(INFO_24))
        val added = opened(user = user).choose(AddToGroup("M2"))
        assertEquals(OrganizeGesture.AddToGroup("M2", HEXA), added.gesture)
        assertEquals(listOf(LAGUNE_KIDS, HEXA), added.channelsOf("M2"))
        val inPersonal = opened(user = user, group = "M1")
        assertEquals("M1" to HEXA, inPersonal.row)
        assertEquals(
            listOf(
                MenuAction.ADD_FAVOURITE, MenuAction.ADD_TO_PLAYLIST, AddToGroup("M2"), MenuAction.REMOVE_FROM_GROUP, MenuAction.NEW_GROUP, MenuAction.RENAME,
                MenuAction.CHANGE_LOGO, MenuAction.MOVE,
                MenuAction.HIDE, MenuAction.CHOOSE_ENGINE, MenuAction.SELECT_MANY, MenuAction.HIDDEN_ITEMS,
            ),
            inPersonal.press(MENU).menu?.entries,
        )
        assertEquals("a personal group is not hidden", listOf(MenuAction.HIDE_CHANNEL, MenuAction.HIDE_THEME), inPersonal.choose(MenuAction.HIDE).menu?.entries)
    }

    /** A favourite outlives its theme: hiding that again would change nothing, and Back would show the theme. */
    @Test
    fun whatIsHiddenAlreadyIsNotOfferedAgain() {
        for ((ranking, entry) in mapOf(COUNTRY to MenuAction.HIDE_THEME, THEME to MenuAction.HIDE_COUNTRY)) {
            val favourite = opened(ranking = ranking).press(*Array(9) { PREVIOUS_GROUP })
            assertEquals("FAV" to INFO_24, favourite.row)
            assertEquals(favourite.choose(MenuAction.HIDE).menu?.entries?.minus(entry), favourite.choose(entry).choose(MenuAction.HIDE).menu?.entries)
        }
    }

    @Test
    fun theMenuOfAGroupDependsOnItsKind() {
        val groups = opened().choose(MenuAction.NEW_GROUP).press(LEFT)
        val end = listOf(MenuAction.NEW_GROUP, MenuAction.NEW_PLAYLIST, MenuAction.SELECT_MANY, MenuAction.HIDDEN_ITEMS)
        val detected = groups.press(MENU).menu
        assertEquals(listOf(MenuAction.MOVE, MenuAction.HIDE_GROUP) + end, detected?.entries)
        assertEquals("FR", detected?.group?.key)
        assertNull(detected?.channel)
        // Only a personal group has a name of its own here.
        val personal = groups.press(UP, UP, MENU).menu
        assertEquals(listOf(MenuAction.RENAME_GROUP, MenuAction.MOVE, MenuAction.DELETE_GROUP) + end, personal?.entries)
        val favourites = groups.press(UP, UP, UP, UP, MENU).menu
        assertEquals("FAV", favourites?.group?.key)
        assertEquals("nothing is ticked among the favourites", end - MenuAction.SELECT_MANY, favourites?.entries)
    }

    @Test
    fun noMenuOpensOnAProgramme() {
        val screen = opened().press(RIGHT)
        assertEquals(PROGRAMMES, screen.state.list.focus)
        assertEquals(screen, screen.press(MENU))
    }

    @Test
    fun upAndDownStopAtBothEndsOfAMenuAndBackClosesIt() {
        val open = opened().press(MENU)
        assertEquals(MenuAction.ADD_FAVOURITE, open.menu?.selected)
        assertEquals(open, open.press(UP, RIGHT, NEXT_GROUP, PREVIOUS_GROUP, MENU))
        assertEquals(MenuAction.ADD_TO_PLAYLIST, open.press(DOWN).menu?.selected)
        val bottom = open.press(*Array(20) { DOWN })
        assertEquals(MenuAction.HIDDEN_ITEMS, bottom.menu?.selected)
        assertEquals(MenuAction.SELECT_MANY, bottom.press(UP).menu?.selected)
        val closed = bottom.press(BACK)
        assertNull(closed.menu)
        assertNull(closed.gesture)
        assertEquals("FR" to HEXA, closed.row)
        assertEquals(INFO_24, closed.press(DOWN).row.second)
    }

    /** The list under the menu does not have the press too: the remote stays on what the menu was of. */
    @Test
    fun leftClosesTheMenuOfAChannelOrOfAGroupAsBackDoes() {
        for (on in listOf(opened(), opened().press(LEFT))) {
            val open = on.press(MENU, DOWN)
            assertNotNull(open.menu)
            val closed = open.press(LEFT)
            assertEquals(open.press(BACK), closed)
            assertNull(closed.menu)
            assertNull(closed.gesture)
            assertEquals(on.state.list.focus, closed.state.list.focus)
            assertEquals(on.row, closed.row)
        }
    }

    /** What the app cannot do yet is not offered; a menu without anything to offer does not open. */
    @Test
    fun aMenuOffersWhatTheAppCarriesOutAlone() {
        val groups = SampleOrganization().groups(COUNTRY) + ChannelGroup("M1", listOf(ARENA_2), personal = true)
        fun opened(actions: Set<MenuAction>, focus: ChannelListFocus = CHANNELS): OrganizeMenu<Int>? {
            val content = OrganizedList(groups, emptyList(), SampleChannels::placeOf, { null }, actions)
            val list = OrganizeState(openChannelList(HEXA, COUNTRY).copy(focus = focus))
            return stepOrganize(content, list, MENU, NOW).state.menuIn(content)
        }
        assertEquals(listOf(MenuAction.ADD_FAVOURITE, AddToGroup("M1")), opened(setOf(MenuAction.ADD_FAVOURITE, MenuAction.REMOVE_FAVOURITE))?.entries)
        assertEquals(listOf(MenuAction.HIDE_GROUP), opened(setOf(MenuAction.HIDE_GROUP), GROUPS)?.entries)
        assertNull(opened(setOf(MenuAction.ADD_FAVOURITE), GROUPS))
        val content = OrganizedList(SampleOrganization().groups(COUNTRY), emptyList(), SampleChannels::placeOf, { null }, emptySet())
        val closed = OrganizeState(openChannelList(HEXA, COUNTRY))
        assertEquals(OrganizeMode.Browsing, stepOrganize(content, closed, MENU, NOW).state.mode)
    }

    // What a menu asks for.

    @Test
    fun theCursorStaysOnItsRowWhenItsChannelBecomesAFavourite() {
        // Following it there would take the viewer away from what they were going through.
        val added = opened().choose(MenuAction.ADD_FAVOURITE)
        assertEquals(OrganizeGesture.AddFavourite(HEXA), added.gesture)
        assertEquals(listOf(INFO_24, ARENA_2, 12, 8, HEXA), added.channelsOf("FAV"))
        assertEquals("FR" to HEXA, added.row)
        assertNull("nothing to undo", added.state.undo)
        val removed = added.choose(MenuAction.REMOVE_FAVOURITE)
        assertEquals(OrganizeGesture.RemoveFavourite(HEXA), removed.gesture)
        assertEquals("FR" to HEXA, removed.row)
    }

    @Test
    fun aFavouriteRemovedFromTheirGroupLeavesTheCursorThere() {
        val removed = favourites().press(DOWN).choose(MenuAction.REMOVE_FAVOURITE)
        assertEquals(listOf(INFO_24, 12, 8), removed.channelsOf("FAV"))
        assertEquals("FAV" to 12, removed.row)
        assertEquals("the last one", "FAV" to 12, removed.press(DOWN).choose(MenuAction.REMOVE_FAVOURITE).row)

        // Without any, their group is not shown.
        val emptied = favourites(SampleOrganization(favourites = listOf(INFO_24))).choose(MenuAction.REMOVE_FAVOURITE)
        assertEquals("BE" to 0, emptied.row)
        assertEquals(CHANNELS, emptied.state.list.focus)
    }

    @Test
    fun aChannelRemovedFromAPersonalGroupLeavesTheCursorThere() {
        val one = opened().choose(MenuAction.NEW_GROUP).user
        val user = listOf(INFO_24, ARENA_2).fold(one) { user, channel -> opened(channel, user = user).choose(AddToGroup("M1")).user }
        val group = opened(user = user, group = "M1")
        assertEquals("M1" to HEXA, group.row)

        val next = group.press(DOWN).choose(MenuAction.REMOVE_FROM_GROUP)
        assertEquals(OrganizeGesture.RemoveFromGroup("M1", INFO_24), next.gesture)
        assertEquals(listOf(HEXA, ARENA_2), next.channelsOf("M1"))
        assertEquals("M1" to ARENA_2, next.row)
        assertTrue("its own group keeps it", INFO_24 in next.channelsOf("FR"))
        assertNull("it is added again as easily", next.state.undo)

        val last = next.choose(MenuAction.REMOVE_FROM_GROUP)
        assertEquals("M1" to HEXA, last.row)
        val emptied = last.choose(MenuAction.REMOVE_FROM_GROUP)
        assertEquals("the group stays, empty", "M1" to null, emptied.row)
        assertEquals(GROUPS, emptied.state.list.focus)
    }

    @Test
    fun aNewGroupTakesTheChannelAndTheCursorStays() {
        val made = opened().choose(MenuAction.NEW_GROUP)
        assertEquals(OrganizeGesture.NewGroup(HEXA), made.gesture)
        assertEquals(listOf("FAV", "M1", "BE"), made.shown.take(3).map { it.key })
        assertEquals("FR" to HEXA, made.row)
    }

    @Test
    fun aNewGroupMadeFromTheColumnOfGroupsIsEmptyAndSelected() {
        val made = opened().press(LEFT).choose(MenuAction.NEW_GROUP)
        assertEquals(OrganizeGesture.NewGroup(null), made.gesture)
        assertEquals("M1" to null, made.row)
        assertEquals(GROUPS, made.state.list.focus)
        assertEquals("BE" to 0, made.press(DOWN).row)
        assertEquals("it has a menu too", OrganizeGesture.RenameGroup("M1"), made.choose(MenuAction.RENAME_GROUP).gesture)
        // Until the list has it, the cursor is where it was.
        assertEquals("FR" to HEXA, made.copy(user = SampleOrganization()).row)
    }

    @Test
    fun namesAndLogosAreAskedForWithoutLeavingTheRow() {
        val asked = mapOf(
            MenuAction.RENAME to OrganizeGesture.RenameChannel(HEXA), MenuAction.CHANGE_LOGO to OrganizeGesture.ChangeLogo(HEXA),
        )
        for ((entry, gesture) in asked) {
            val screen = opened().choose(entry)
            assertEquals(gesture, screen.gesture)
            assertEquals(OrganizeState(screen.state.list), screen.state)
            assertEquals("FR" to HEXA, screen.row)
        }
    }

    // Hiding, and taking it back.

    @Test
    fun whatIsHiddenGivesWayToTheNextRowThatStays() {
        val hidden = mapOf(
            opened(INFO_24).choose(MenuAction.HIDE_CHANNEL) to (OrganizeGesture.HideChannel(INFO_24) to ("FR" to 7)),
            // The last of its group: the one before it, in the same group.
            opened(LAGUNE_KIDS).choose(MenuAction.HIDE_CHANNEL) to (OrganizeGesture.HideChannel(LAGUNE_KIDS) to ("BE" to ARENA_2)),
            opened(INFO_24).choose(MenuAction.HIDE_GROUP) to (OrganizeGesture.HideGroup("FR") to ("UK" to 10)),
            opened(INFO_24).choose(MenuAction.HIDE_THEME) to (OrganizeGesture.HideTheme("info") to ("FR" to 7)),
            opened(ARENA_2, THEME).choose(MenuAction.HIDE_COUNTRY) to (OrganizeGesture.HideCountry("BE") to ("Tsport" to 7)),
        )
        for ((screen, expected) in hidden) assertEquals(expected, screen.gesture to screen.row)
        assertTrue("from every group", hidden.keys.first().shown.none { INFO_24 in it.channels })
    }

    @Test
    fun aFavouriteOutlivesItsThemeAndKeepsTheCursor() {
        val hidden = favourites().choose(MenuAction.HIDE_THEME)
        assertEquals(OrganizeGesture.HideTheme("info"), hidden.gesture)
        assertEquals("FAV" to INFO_24, hidden.row)
        assertTrue("its group lost it", hidden.shown.none { !it.favourites && INFO_24 in it.channels })

        val mine = opened(INFO_24).choose(MenuAction.NEW_GROUP).user
        assertEquals("M1" to INFO_24, opened(INFO_24, user = mine, group = "M1").choose(MenuAction.HIDE_THEME).row)
    }

    @Test
    fun theLastRowGivesWayToThePreviousOneThatStays() {
        assertEquals("ES" to 19, opened(RITMO).choose(MenuAction.HIDE_CHANNEL).row)
        // The last group gone, the remote is on the first channel of the one before, as it would be from their column.
        assertEquals("DE" to 14, opened(RITMO).choose(MenuAction.HIDE_GROUP).row)
        // Three channels down from the first one of a group of three: round to it.
        assertEquals("DE" to 14, opened(RITMO).press(LEFT).choose(MenuAction.HIDE_GROUP).press(RIGHT, DOWN, DOWN, DOWN).row)
    }

    /** A group of the user emptied by a hiding stays in their column; the channels show the next group. */
    @Test
    fun aGroupEmptiedByAHidingGivesWayToTheNextOne() {
        val user = opened(ARENA_2).choose(MenuAction.NEW_GROUP).user
        val mine = opened(ARENA_2, user = user).press(PREVIOUS_GROUP)
        assertEquals("M1" to ARENA_2, mine.row)
        assertEquals("BE" to 0, mine.choose(MenuAction.HIDE_CHANNEL).row)
    }

    @Test
    fun aHiddenGroupGivesWayToItsNeighbourInTheirColumn() {
        // Its channels are favourites too: the cursor must not follow them there.
        val hidden = opened(INFO_24).press(LEFT).choose(MenuAction.HIDE_GROUP)
        assertEquals(OrganizeGesture.HideGroup("FR"), hidden.gesture)
        assertEquals(GROUPS, hidden.state.list.focus)
        assertEquals("UK" to 10, hidden.row)
        assertEquals("the last one", "DE" to 14, opened(SOL_TV).press(LEFT).choose(MenuAction.HIDE_GROUP).row)
    }

    /** The entries of a group, but for the move: they are of the whole country, and not of the theme it would open on. */
    @Test
    fun aCountryFoldedOffersWhatIsDoneToAllOfIt() {
        val france = opened(ranking = COUNTRY_THEME).press(LEFT, LEFT)
        assertEquals(COUNTRIES, france.state.list.focus)
        val menu = france.press(MENU).menu
        assertEquals(listOf(MenuAction.HIDE_COUNTRY, MenuAction.NEW_GROUP, MenuAction.NEW_PLAYLIST, MenuAction.SELECT_MANY, MenuAction.HIDDEN_ITEMS), menu?.entries)
        assertNull("not of a channel", menu?.channel)
        assertEquals("closed, still on it", france.state, france.press(MENU, BACK).state)
        assertEquals(OrganizeGesture.NewGroup(null), france.choose(MenuAction.NEW_GROUP).gesture)
    }

    @Test
    fun aCountryHiddenGivesWayToTheNextOneAndBackTakesItBack() {
        val france = opened(ranking = COUNTRY_THEME).press(LEFT, LEFT)
        val hidden = france.choose(MenuAction.HIDE_COUNTRY)
        assertEquals(OrganizeGesture.HideCountry("FR"), hidden.gesture)
        assertTrue("with all its themes", hidden.shown.none { it.country == Country("FR") })
        assertEquals("UK/gen" to 10, hidden.row)
        assertEquals(COUNTRIES, hidden.state.list.focus)
        val undone = hidden.press(BACK)
        assertNull("the list stays open", undone.outcome)
        assertEquals(OrganizeGesture.Undo(OrganizeGesture.HideCountry("FR")), undone.gesture)
        assertEquals(france.row to france.shown, undone.row to undone.shown)
        assertEquals(COUNTRIES, undone.state.list.focus)
        assertEquals("the last one", "DE/gen" to 14, opened(SOL_TV, COUNTRY_THEME).press(LEFT, LEFT).choose(MenuAction.HIDE_COUNTRY).row)
    }

    /** From the menu of one, the others are an OK away: nothing of its themes is ticked by itself. */
    @Test
    fun severalCountriesAreTickedFromTheMenuOfOneAndHiddenAtOnce() {
        val one = opened(ranking = COUNTRY_THEME).press(LEFT, LEFT).choose(MenuAction.SELECT_MANY)
        assertEquals(Selection<Int>(countries = setOf(Country("FR"))), one.ticked)
        val hidden = one.press(DOWN, OK).inPanel(BatchAction.HIDE)
        assertEquals(OrganizeGesture.HideAll<Int>(emptySet(), setOf("FR", "UK").map { Country(it).encode() }.toSet()), hidden.gesture)
        assertTrue(hidden.shown.none { it.country == Country("FR") || it.country == Country("UK") })
    }

    @Test
    fun backTakesAHidingBackOnlyAsTheNextKey() {
        val screens = listOf(
            opened(INFO_24) to MenuAction.HIDE_CHANNEL, opened(INFO_24) to MenuAction.HIDE_GROUP, opened(INFO_24) to MenuAction.HIDE_THEME,
            opened(INFO_24, THEME) to MenuAction.HIDE_COUNTRY, opened(INFO_24).press(LEFT) to MenuAction.HIDE_GROUP,
        )
        for ((screen, entry) in screens) {
            val hidden = screen.choose(entry)
            val undone = hidden.press(BACK)
            assertNull("the list stays open", undone.outcome)
            assertEquals(OrganizeGesture.Undo(hidden.gesture as OrganizeGesture.Undoable<Int>), undone.gesture)
            assertEquals("$entry", screen.row to screen.shown, undone.row to undone.shown)
            assertEquals(screen.state.list.focus, undone.state.list.focus)
            assertNull("only once", undone.state.undo)
            // Any other key takes the offer away: Back goes up again.
            for (later in listOf(hidden.press(DOWN, BACK), hidden.press(MENU, BACK, BACK))) {
                assertNull(later.gesture)
                assertEquals(ChannelListOutcome.Top.takeIf { screen.state.list.focus != CHANNELS }, later.outcome)
                assertTrue("$entry", later.state.list.focus != CHANNELS)
            }
        }
    }

    @Test
    fun aPersonalGroupIsDeletedRatherThanHiddenAndComesBack() {
        val user = opened().choose(MenuAction.NEW_GROUP).user
        val group = opened(user = user, group = "M1").press(LEFT)
        assertEquals("M1" to HEXA, group.row)
        val deleted = group.choose(MenuAction.DELETE_GROUP)
        assertEquals(OrganizeGesture.DeleteGroup("M1"), deleted.gesture)
        assertEquals("BE" to 0, deleted.row)
        assertEquals("M1" to HEXA, deleted.press(BACK).row)
        assertEquals(listOf(HEXA), deleted.press(BACK).channelsOf("M1"))
    }

    // Moving.

    @Test
    fun aMoveShowsItsResultAndIsAskedForOnceWithOk() {
        val moving = opened().choose(MenuAction.MOVE)
        assertNull(moving.gesture)
        assertEquals(listOf(HEXA, INFO_24, 7, 8, 9), moving.channelsOf("FR"))
        val lower = moving.press(DOWN, DOWN)
        assertNull("nothing is written on the way", lower.gesture)
        assertEquals(listOf(INFO_24, 7, HEXA, 8, 9), lower.channelsOf("FR"))
        assertEquals("FR" to HEXA, lower.row)
        val done = lower.press(OK)
        assertEquals(OrganizeGesture.MoveChannel("FR", HEXA, after = 7, before = 8), done.gesture)
        assertEquals(listOf(INFO_24, 7, HEXA, 8, 9), done.channelsOf("FR"))
        assertEquals("the keys move the cursor again", 8, done.press(DOWN).row.second)
    }

    @Test
    fun aMoveStaysWithinItsGroup() {
        val top = opened(INFO_24).choose(MenuAction.MOVE).press(UP, UP, UP, LEFT, RIGHT, NEXT_GROUP, MENU)
        assertEquals(OrganizeGesture.MoveChannel("FR", INFO_24, after = null, before = HEXA), top.press(OK).gesture)
        val bottom = opened(INFO_24).choose(MenuAction.MOVE).press(*Array(9) { DOWN })
        assertEquals(OrganizeGesture.MoveChannel("FR", INFO_24, after = 9, before = null), bottom.press(OK).gesture)
        val favourite = favourites().choose(MenuAction.MOVE).press(DOWN, OK)
        assertEquals(OrganizeGesture.MoveChannel("FAV", INFO_24, after = ARENA_2, before = 12), favourite.gesture)
        assertEquals("the other groups keep theirs", listOf(HEXA, INFO_24, 7, 8, 9), favourite.channelsOf("FR"))
    }

    @Test
    fun backGivesTheOrderBack() {
        val before = opened()
        val back = before.choose(MenuAction.MOVE).press(DOWN, DOWN, BACK)
        assertNull(back.gesture)
        assertNull(back.outcome)
        assertEquals(before.shown, back.shown)
        assertEquals(before.row, back.row)
        assertNull("back where it was: nothing to write", before.choose(MenuAction.MOVE).press(DOWN, UP, OK).gesture)
    }

    /** As a channel: nothing is asked for on the way, then once. */
    @Test
    fun aGroupMovesUntilOkAndStaysSelected() {
        val moving = opened().press(LEFT).choose(MenuAction.MOVE)
        assertNull(moving.gesture)
        assertEquals(listOf("FAV", "BE", "FR", "UK", "DE", "ES"), moving.shown.map { it.key })
        val lower = moving.press(DOWN, DOWN)
        assertNull("nothing is written on the way", lower.gesture)
        assertEquals(listOf("FAV", "BE", "UK", "DE", "FR", "ES"), lower.shown.map { it.key })
        assertEquals("FR" to HEXA, lower.row)
        assertEquals("the other keys do nothing", lower, lower.press(LEFT, RIGHT, NEXT_GROUP, PREVIOUS_GROUP, MENU))
        val done = lower.press(OK)
        assertEquals(OrganizeGesture.MoveGroup("FR", after = "DE", before = "ES"), done.gesture)
        assertEquals(lower.shown, done.shown)
        assertEquals("FR" to HEXA, done.row)
        assertEquals("the keys move the cursor again", "ES", done.press(DOWN).row.first)
    }

    @Test
    fun aGroupStopsAtBothEnds() {
        val top = opened().press(LEFT).choose(MenuAction.MOVE).press(UP, UP, UP)
        assertEquals("the favourites stay first", listOf("FAV", "FR", "BE", "UK", "DE", "ES"), top.shown.map { it.key })
        assertEquals(OrganizeGesture.MoveGroup("FR", after = null, before = "BE"), top.press(OK).gesture)
        val bottom = opened().press(LEFT).choose(MenuAction.MOVE).press(*Array(9) { DOWN })
        assertEquals(OrganizeGesture.MoveGroup("FR", after = "ES", before = null), bottom.press(OK).gesture)
        assertEquals("one key is enough to come back", OrganizeGesture.MoveGroup("FR", after = "DE", before = "ES"), bottom.press(UP, OK).gesture)
    }

    @Test
    fun backGivesTheOrderOfTheGroupsBack() {
        val before = opened().press(LEFT)
        val back = before.choose(MenuAction.MOVE).press(DOWN, DOWN, BACK)
        assertNull(back.gesture)
        assertNull(back.outcome)
        assertEquals(before.shown, back.shown)
        assertEquals(before.row, back.row)
        assertEquals(GROUPS, back.state.list.focus)
        assertNull("back where it was: nothing to write", before.choose(MenuAction.MOVE).press(DOWN, UP, OK).gesture)
    }

    @Test
    fun personalGroupsMoveAmongThemselves() {
        val one = opened().choose(MenuAction.NEW_GROUP).user
        val second = opened(LAGUNE_KIDS, user = one).choose(MenuAction.NEW_GROUP).press(LEFT, UP)
        assertEquals("M2" to LAGUNE_KIDS, second.row)
        assertNull("the detected groups stay below", second.choose(MenuAction.MOVE).press(DOWN, OK).gesture)
        val up = second.choose(MenuAction.MOVE).press(UP, UP, UP, OK)
        assertEquals(OrganizeGesture.MoveGroup("M2", after = null, before = "M1"), up.gesture)
        assertEquals(listOf("FAV", "M2", "M1", "BE"), up.shown.take(4).map { it.key })
        assertNull("nor does a detected one go above", up.press(DOWN, DOWN).choose(MenuAction.MOVE).press(UP, OK).gesture)
    }

    /** It is where nothing else has a row left, yet it can be renamed or deleted. */
    @Test
    fun anEmptyGroupIsReachedWhenNoChannelIsLeft() {
        val group = ChannelGroup<Int>("M1", emptyList(), personal = true)
        val content = OrganizedList(listOf(group), emptyList(), SampleChannels::placeOf, { null })
        val column = stepOrganize(content, OrganizeState(openChannelList(HEXA, COUNTRY)), LEFT, NOW).state
        assertEquals(MenuAction.RENAME_GROUP, stepOrganize(content, column, MENU, NOW).state.menuIn(content)?.selected)
    }

    // The hidden items.

    @Test
    fun theHiddenItemsAreShownAgainOneByOne() {
        var screen = opened(INFO_24).choose(MenuAction.HIDE_CHANNEL).press(DOWN).choose(MenuAction.HIDE_THEME)
        screen = screen.press(LEFT).choose(MenuAction.HIDE_GROUP).press(RIGHT)
        val items = screen.user.hiddenItems()
        assertEquals(listOf(Channel("s", "$INFO_24"), ProviderGroup("s", "FR"), Theme("film")), items)
        val panel = screen.choose(MenuAction.HIDDEN_ITEMS)
        assertEquals(items.first(), panel.selected())
        assertEquals(items.first(), panel.press(UP, LEFT, RIGHT, NEXT_GROUP).selected())
        assertEquals(items.last(), panel.press(DOWN, DOWN, DOWN).selected())
        val shown = panel.press(DOWN, DOWN, DOWN, OK)
        assertEquals(OrganizeGesture.Show(Theme("film")), shown.gesture)
        assertEquals("the last one left", ProviderGroup("s", "FR"), shown.selected())
        val closed = shown.press(OK, OK, OK, BACK)
        assertEquals(emptyList<ListItem>(), closed.user.hiddenItems())
        assertNull(closed.outcome)
        assertEquals(OrganizeMode.Browsing, closed.state.mode)
        assertEquals("on the row it was", screen.row, closed.row)
    }

    @Test
    fun severalHiddenItemsAreShownAgainAtOnceAfterAQuestion() {
        var screen = opened(INFO_24).choose(MenuAction.HIDE_CHANNEL).press(DOWN).choose(MenuAction.HIDE_THEME)
        screen = screen.press(LEFT).choose(MenuAction.HIDE_GROUP).press(RIGHT)
        val items = screen.user.hiddenItems()
        val ticking = screen.choose(MenuAction.HIDDEN_ITEMS).press(MENU)
        assertEquals("the one it was on", setOf(items.first()), ticking.ticks()?.ticked)
        // All of them, then all but the last one.
        val some = ticking.press(MENU, DOWN, OK).press(DOWN, DOWN, OK)
        assertEquals(items.dropLast(1).toSet(), some.ticks()?.ticked)
        val asked = some.press(MENU, OK)
        assertNull("not before the answer", asked.gesture)
        assertEquals(HiddenTicks.Question.SHOW, asked.ticks()?.asks)
        assertEquals("the question has its keys", asked.state, asked.press(OK, DOWN).state)
        assertEquals(some.state, asked.press(BACK).state)
        val answered = (asked.state.mode as OrganizeMode.HiddenItems).answer(items, isYes = true)
        assertEquals(OrganizeGesture.ShowAll(items.dropLast(1).toSet()), answered.gesture)
        assertNull("over once they show", answered.mode?.ticksIn(items.takeLast(1)))
        assertEquals("ticked still when nothing was written", items.dropLast(1).toSet(), answered.mode?.ticksIn(items)?.ticked)
    }

    private fun Screen.ticks(): HiddenTicks? = (state.mode as OrganizeMode.HiddenItems).ticksIn(user.hiddenItems())

    @Test
    fun noHiddenItemIsNothingToShow() {
        val panel = opened().choose(MenuAction.HIDDEN_ITEMS)
        assertNull(panel.selected())
        assertEquals(panel, panel.press(DOWN, UP, OK))
        assertEquals("FR" to HEXA, panel.press(BACK).row)
        assertNull(OrganizeMode.HiddenItems().selectedIn(emptyList()))
        assertEquals(Country("BE"), OrganizeMode.HiddenItems(index = 3).selectedIn(listOf(Country("BE"))))
    }

    private fun Screen.selected(): ListItem? = (state.mode as OrganizeMode.HiddenItems).selectedIn(user.hiddenItems())

    /**
     * step-organize-trace.txt: 5,000 keys drawn at random and where each must lead. Each line: key (OL is a long OK), mode
     * (-, menu:entry, mv for a move, hid:index), ranking (p, t, c), column (0 groups, 1 channels, 2 programmes, 3 a country folded),
     * group key, channel index, start of the selected programme (minutes, - out of the programmes), hash of the list shown,
     * outcome (-, close, play:channel, replay:channel:start), gesture asked for (-, or its kind and target). A key that
     * closes the list leaves the other columns as they were; the list then opens again on the channel left playing,
     * in a ranking of its own.
     */
    @Test
    fun followsTheRecordedKeysStepByStep() {
        val trace = checkNotNull(javaClass.getResource("/organize/step-organize-trace.txt")).readText().trim().lines()
        assertEquals(5000, trace.size)
        val gestures = hashSetOf<String>()
        var playing = HEXA
        // The recorded mock-up has no ticks, and no playlist.
        val recorded = MenuAction.entries.toSet() - PLAYLIST_ACTIONS - MenuAction.SELECT_MANY - MenuAction.CHOOSE_ENGINE
        var screen = opened(actions = recorded)
        trace.forEachIndexed { index, line ->
            screen = screen.pressAsRecorded(KEYS.getValue(line.substringBefore(' ')))
            assertEquals("step ${index + 1}", line.substringAfter(' '), screen.traced())
            screen.gesture?.let { gestures += it::class.simpleName.orEmpty() }
            when (val outcome = screen.outcome) {
                null, is ChannelListOutcome.Remind, is ChannelListOutcome.Missing -> return@forEachIndexed
                is ChannelListOutcome.Play -> playing = outcome.channel
                is ChannelListOutcome.Replay -> playing = outcome.channel
                ChannelListOutcome.Top -> Unit
            }
            val next = trace.getOrNull(index + 1) ?: return@forEachIndexed
            screen = opened(playing, RANKINGS.getValue(next.split(' ')[2]), screen.user, actions = recorded)
        }
        // Those of the settings.
        val others = setOf(OrganizeGesture.ChooseGuide::class.java, OrganizeGesture.PlaceChannel::class.java, OrganizeGesture.PlaceGroup::class.java, OrganizeGesture.TakeRenamed::class.java, OrganizeGesture.RefuseRenamed::class.java)
        // The recorded mock-up has no line of several qualities, one engine, and hidden items shown one by one.
        val unrecorded = setOf(OrganizeGesture.SetAlone::class.java, OrganizeGesture.ChooseEngine::class.java, OrganizeGesture.ShowAll::class.java)
        // Nor any tick: those on what is ticked have their own tests.
        val kinds = OrganizeGesture::class.java.declaredClasses
            .filter { !it.isInterface && it !in others && it !in unrecorded && !OrganizeGesture.Batch::class.java.isAssignableFrom(it) }
        assertEquals("every kind of gesture", kinds.size, gestures.size)
    }

    /**
     * The recorded mock-up has what hides a channel, its group, its country and its theme among the other lines of the menu of the channel, where they
     * are now behind one: [key] leads here to what it led to there. Nor has it the menu of a country folded, where a long OK only gave up what
     * Back would take back.
     */
    private fun Screen.pressAsRecorded(key: ChannelListKey): Screen {
        if (key == MENU && state.mode == OrganizeMode.Browsing && state.list.focus == COUNTRIES && !state.isAllHidden(content)) {
            return copy(state = state.copy(undo = null), gesture = null, outcome = null)
        }
        val open = menu
        if (open == null || (MenuAction.HIDE !in open.entries && !open.isOfHiding)) return press(key)
        return when (key) {
            BACK, LEFT -> if (open.isOfHiding) press(key, key) else press(key)
            UP, DOWN -> {
                val whole = if (open.isOfHiding) press(BACK) else this
                val lines = checkNotNull(whole.menu).entries.flatMap { if (it == MenuAction.HIDE) checkNotNull(whole.to(it).press(OK).menu).entries else listOf(it) }
                val next = lines.indexOf(open.selected) + if (key == DOWN) 1 else -1
                whole.to(lines[next.coerceIn(lines.indices)])
            }
            else -> press(key)
        }
    }

    private fun Screen.traced(): String {
        val (group, channel) = row
        val column = mapOf(GROUPS to 0, CHANNELS to 1, PROGRAMMES to 2, COUNTRIES to 3).getValue(state.list.focus)
        val programme = channel?.takeIf { state.list.focus == PROGRAMMES }?.let { SampleChannels.programmes(it).selectedBy(state.list, NOW) }
        val mode = when (val mode = state.mode) {
            OrganizeMode.Browsing -> "-"
            is OrganizeMode.Menu -> "menu:${traced(checkNotNull(menu).selected)}"
            is OrganizeMode.Moving -> "mv"
            is OrganizeMode.HiddenItems -> "hid:${user.hiddenItems().indexOf(selected()).coerceAtLeast(0)}"
            is OrganizeMode.Selecting, is OrganizeMode.MovingTicked -> error("The recorded mock-up has no ticks")
        }
        val list = shown.joinToString(" ") { "${it.key}:${it.channels.joinToString(",")}" }.hashCode()
        val ranking = RANKINGS.entries.single { it.value == ranking }.key
        val start = programme?.let { it.start / at(0, 1) } ?: "-"
        return listOf(mode, ranking, column, group, channel, start, list, traced(outcome), gesture?.let(::traced) ?: "-").joinToString(" ")
    }

    private fun traced(entry: MenuEntry): String = if (entry is AddToGroup) "add:${entry.group}" else ENTRIES.getValue(entry)

    private fun traced(outcome: ChannelListOutcome<Int>?): String = when (outcome) {
        // The trace is from before the reminders, and the playlists.
        null, is ChannelListOutcome.Remind, is ChannelListOutcome.Missing -> "-"
        ChannelListOutcome.Top -> "close"
        is ChannelListOutcome.Play -> "play:${outcome.channel}"
        is ChannelListOutcome.Replay -> "replay:${outcome.channel}:${outcome.programme.start / at(0, 1)}"
    }

    private fun traced(gesture: OrganizeGesture<Int>): String = when (gesture) {
        is OrganizeGesture.AddFavourite -> "fav:${gesture.channel}"
        is OrganizeGesture.RemoveFavourite -> "unfav:${gesture.channel}"
        is OrganizeGesture.AddToGroup -> "add:${gesture.group}:${gesture.channel}"
        is OrganizeGesture.RemoveFromGroup -> "ungroup:${gesture.group}:${gesture.channel}"
        is OrganizeGesture.NewGroup -> "new:${gesture.channel}"
        is OrganizeGesture.RenameChannel -> "rename:${gesture.channel}"
        is OrganizeGesture.SetAlone -> "alone:${gesture.channel}:${gesture.isAlone}"
        is OrganizeGesture.ChangeLogo -> "logo:${gesture.channel}"
        is OrganizeGesture.RenameGroup -> "renameG:${gesture.group}"
        is OrganizeGesture.MoveChannel -> "move:${gesture.group}:${gesture.channel}"
        is OrganizeGesture.MoveGroup -> "moveG:${gesture.group}"
        is OrganizeGesture.HideChannel -> "hideCh:${gesture.channel}"
        is OrganizeGesture.HideGroup -> "hideG:${gesture.group}"
        is OrganizeGesture.HideCountry -> "hideC:${gesture.country}"
        is OrganizeGesture.HideTheme -> "hideT:${gesture.theme}"
        is OrganizeGesture.DeleteGroup -> "gdel:${gesture.group}"
        is OrganizeGesture.Show -> when (val item = gesture.item) {
            is Channel -> "show:hid:${item.key}"
            is ProviderGroup -> "show:hidG:${item.key}"
            is Country -> "show:hidC:${item.code}"
            is Theme -> "show:hidT:${item.code}"
            else -> error("$item is never hidden here")
        }
        is OrganizeGesture.ShowAll -> "show:${gesture.items.size}"
        is OrganizeGesture.Undo -> "undo:${traced(gesture.gesture)}"
        is OrganizeGesture.Batch, is OrganizeGesture.ChooseGuide, is OrganizeGesture.PlaceChannel, is OrganizeGesture.PlaceGroup, is OrganizeGesture.TakeRenamed,
        is OrganizeGesture.ChooseEngine, is OrganizeGesture.RefuseRenamed, is SameGesture, is PlaylistGesture, is Given, is Unlocked, is FromList -> error("No key asks for it")
    }

    // Several ticked at once.

    private val Screen.selecting get() = state.mode as? OrganizeMode.Selecting
    private val Screen.ticked get() = state.ticked
    private val Screen.panel get() = state.selectionPanelIn(content)

    /** Opens the panel of the actions and chooses [entry]. */
    private fun Screen.inPanel(entry: MenuEntry): Screen = press(MENU).let { open ->
        val index = checkNotNull(open.panel) { "no panel" }.entries.indexOf(entry)
        check(index >= 0) { "no $entry in ${open.panel}" }
        open.press(*Array(index) { DOWN }, OK)
    }

    @Test
    fun aListWithoutAnyChannelOffersNoTicks() {
        val content = OrganizedList(listOf(ChannelGroup("M1", emptyList<Int>(), personal = true)), listOf(Country("BE")), SampleChannels::placeOf, { null })
        val state = OrganizeState(ChannelListState<Int>(COUNTRY, GROUPS, null, "M1"))
        val menu = stepOrganize(content, state, MENU, NOW).state.menuIn(content)
        assertEquals(listOf(MenuAction.RENAME_GROUP, MenuAction.MOVE, MenuAction.DELETE_GROUP, MenuAction.NEW_GROUP, MenuAction.NEW_PLAYLIST, MenuAction.HIDDEN_ITEMS), menu?.entries)
    }

    @Test
    fun tickingSeveralStartsWithWhatTheMenuWasOpenedOn() {
        val hidden = opened().press(DOWN).choose(MenuAction.HIDE_CHANNEL)
        checkNotNull(hidden.state.undo)
        val fromChannel = hidden.choose(MenuAction.SELECT_MANY)
        assertEquals(OrganizeMode.Selecting(isNew = true), fromChannel.state.mode)
        assertEquals(Selection(channels = setOf(fromChannel.row.second!!)), fromChannel.ticked)
        assertNull("Back no longer takes the hiding back", fromChannel.state.undo)
        assertEquals(false, fromChannel.press(DOWN).selecting?.isNew)

        val fromGroup = opened().press(LEFT).choose(MenuAction.SELECT_MANY)
        assertEquals(Selection<Int>(groups = setOf("FR")), fromGroup.ticked)
    }

    @Test
    fun okTicksAndUnticksAndNeverPlays() {
        val selecting = opened().choose(MenuAction.SELECT_MANY)
        val two = selecting.press(DOWN, OK)
        assertEquals(setOf(HEXA, INFO_24), two.ticked.channels)
        assertNull(two.outcome)
        assertEquals(setOf(HEXA), two.press(OK).ticked.channels)
        assertEquals("FR" to INFO_24, two.press(OK).row)
    }

    /** OK on the channel that plays in the window over the list ticks it too, and opens nothing. */
    @Test
    fun okOnTheChannelInTheWindowTicksItWithoutPlaying() {
        val selecting = opened().copy(inWindow = InsetShows(INFO_24, null)).choose(MenuAction.SELECT_MANY).press(DOWN)
        assertEquals("FR" to INFO_24, selecting.row)
        val ticked = selecting.press(OK)
        assertEquals(setOf(HEXA, INFO_24), ticked.ticked.channels)
        assertNull(ticked.outcome)
    }

    @Test
    fun okTicksAGroupByItsKeyButNotTheFavourites() {
        val group = opened().choose(MenuAction.SELECT_MANY).press(LEFT, OK)
        assertEquals(setOf("FR"), group.ticked.groups)
        val favourites = group.press(UP, UP)
        assertEquals("FAV", favourites.row.first)
        assertEquals(favourites.ticked, favourites.press(OK).ticked)
        assertEquals(emptySet<String>(), group.press(OK).ticked.groups)
    }

    /** A country folded is ticked as such; Right goes into its themes, Left folds it again, Back leaves the mode rather than folding. */
    @Test
    fun aCountryFoldedIsTickedWholeAndBackLeavesFromATheme() {
        val folded = opened(ranking = COUNTRY_THEME).choose(MenuAction.SELECT_MANY).press(LEFT, LEFT)
        assertEquals(COUNTRIES, folded.state.list.focus)
        val country = folded.press(OK)
        assertEquals(setOf(Country("FR")), country.ticked.countries)
        val theme = country.press(RIGHT)
        assertEquals(GROUPS, theme.state.list.focus)
        assertEquals(COUNTRIES, theme.press(LEFT).state.list.focus)
        assertEquals(OrganizeMode.Selecting(isLeaving = true), theme.press(BACK).state.mode)
    }

    @Test
    fun theKeysStayInTheColumnsOfTheGroupsAndOfTheChannels() {
        val selecting = opened().choose(MenuAction.SELECT_MANY).press(DOWN)
        assertEquals(selecting.state, selecting.press(RIGHT).state)
        val groups = selecting.press(LEFT)
        assertEquals(GROUPS, groups.state.list.focus)
        assertEquals(groups.state, groups.press(LEFT).state)
        val top = groups.press(UP, UP)
        assertEquals("FAV", top.row.first)
        assertEquals(GROUPS, top.state.list.focus)
        val last = top.press(UP)
        assertEquals("round to the last group", GROUPS, last.state.list.focus)
        assertTrue(last.selecting != null)
        assertEquals("FAV", last.press(DOWN).row.first)
        val next = selecting.press(NEXT_GROUP)
        assertEquals("UK", next.row.first)
        assertEquals(selecting.ticked, next.ticked)
        assertTrue(next.selecting != null)
    }

    /** The selection keeps the channel, not its row. */
    @Test
    fun aChannelTickedInItsGroupIsTickedAmongTheFavourites() {
        val ticked = opened().choose(MenuAction.SELECT_MANY).press(DOWN, OK)
        val favourite = ticked.press(LEFT, UP, UP, RIGHT)
        assertEquals("FAV" to INFO_24, favourite.row)
        assertTrue(INFO_24 in favourite.ticked.channels)
        assertEquals(setOf(HEXA), favourite.press(OK).ticked.channels)
    }

    @Test
    fun theLongOkOpensThePanelOfTheActionsWhichBackCloses() {
        val selecting = opened().choose(MenuAction.SELECT_MANY)
        val panel = selecting.press(MENU)
        assertEquals(
            listOf(
                BatchAction.HIDE, BatchAction.MOVE, BatchAction.ADD_TO_GROUP, BatchAction.ADD_TO_PLAYLIST, BatchAction.ADD_FAVOURITES,
                SelectionEntry.SELECT_ALL_IN_GROUP, SelectionEntry.UNSELECT_ALL, SelectionEntry.END_SELECTION,
            ),
            panel.panel?.entries,
        )
        val closed = panel.press(DOWN, BACK)
        assertNull(closed.panel)
        assertEquals(selecting.ticked, closed.ticked)
        assertEquals("Left closes it too", closed, panel.press(DOWN, LEFT))
        val ended = selecting.inPanel(SelectionEntry.END_SELECTION)
        assertEquals(OrganizeMode.Browsing, ended.state.mode)
        assertEquals(Selection<Int>(), ended.ticked)
    }

    @Test
    fun allTheChannelsOfTheGroupAreTickedAndAllUntickedAtOnce() {
        val selecting = opened().choose(MenuAction.SELECT_MANY).press(LEFT, UP, OK, DOWN)
        val all = selecting.inPanel(SelectionEntry.SELECT_ALL_IN_GROUP)
        assertEquals(setOf(5, 6, 7, 8, 9), all.ticked.channels)
        assertEquals("the group itself is not ticked", selecting.ticked.groups, all.ticked.groups)
        assertFalse(SelectionEntry.SELECT_ALL_IN_GROUP in checkNotNull(all.press(MENU).panel).entries)
        val favourites = all.press(LEFT, UP, UP, RIGHT).inPanel(SelectionEntry.SELECT_ALL_IN_GROUP)
        assertEquals(setOf(5, 6, 7, 8, 9, 3, 12), favourites.ticked.channels)
        val none = favourites.inPanel(SelectionEntry.UNSELECT_ALL)
        assertEquals(Selection<Int>(), none.ticked)
        assertTrue(none.selecting != null)
        assertEquals(listOf(SelectionEntry.SELECT_ALL_IN_GROUP, SelectionEntry.END_SELECTION), none.press(MENU).panel?.entries)
        val country = opened(ranking = COUNTRY_THEME).choose(MenuAction.SELECT_MANY).press(LEFT, LEFT).inPanel(SelectionEntry.SELECT_ALL_IN_GROUP)
        assertEquals((5..9).toSet(), country.ticked.channels)
    }

    /** Each action asks for its gesture on what is ticked and ends the mode; Back takes it back and gives the mode back as it stood. */
    @Test
    fun anActionChosenAsksForItsGestureAndBackGivesTheTicksBack() {
        val ticked = opened().choose(MenuAction.SELECT_MANY).press(DOWN, OK, DOWN, DOWN, OK)
        val hidden = ticked.inPanel(BatchAction.HIDE)
        val gesture = OrganizeGesture.HideAll(setOf(HEXA, INFO_24, 8), emptySet())
        assertEquals(gesture, hidden.gesture)
        assertEquals(OrganizeMode.Browsing, hidden.state.mode)
        assertEquals(Selection<Int>(), hidden.ticked)
        assertEquals("the first row left after its own", "FR" to 9, hidden.row)
        assertEquals(listOf(7, 9), hidden.channelsOf("FR"))

        val back = hidden.press(BACK)
        assertEquals(OrganizeGesture.Undo(gesture), back.gesture)
        assertEquals(ticked.state, back.state)
        assertEquals(listOf(5, 6, 7, 8, 9), back.channelsOf("FR"))
    }

    @Test
    fun hidingWhatIsNotUnderTheRemoteLeavesItWhereItIs() {
        val hidden = opened().choose(MenuAction.SELECT_MANY).press(DOWN, DOWN, DOWN, DOWN).inPanel(BatchAction.HIDE)
        assertEquals(OrganizeGesture.HideAll(setOf(HEXA), emptySet()), hidden.gesture)
        assertEquals("FR" to 9, hidden.row)
    }

    /** A group ticked is hidden by its key, a country folded by its own; a channel only ticked in the favourites is hidden all the same. */
    @Test
    fun groupsAndCountriesAreHiddenWithTheChannels() {
        val groups = opened().choose(MenuAction.SELECT_MANY).press(LEFT, DOWN, OK).inPanel(BatchAction.HIDE)
        assertEquals(OrganizeGesture.HideAll(setOf(HEXA), setOf("UK")), groups.gesture)
        val country = opened(ranking = COUNTRY_THEME).choose(MenuAction.SELECT_MANY).press(LEFT, LEFT, OK).inPanel(BatchAction.HIDE)
        assertEquals(OrganizeGesture.HideAll(setOf(HEXA), setOf(Country("FR").encode())), country.gesture)
    }

    @Test
    fun favouritesAreAddedInTheOrderTheyShowAfterTheLastOne() {
        val ticked = opened().choose(MenuAction.SELECT_MANY).press(DOWN, OK, DOWN, OK, LEFT, UP, RIGHT, OK)
        assertEquals(setOf(0, HEXA, INFO_24, 7), ticked.ticked.channels)
        val added = ticked.inPanel(BatchAction.ADD_FAVOURITES)
        // 0 shows before them, 6 is already one.
        assertEquals(OrganizeGesture.AddFavourites(listOf(0, HEXA, 7)), added.gesture)
        assertEquals(listOf(INFO_24, ARENA_2, 12, 8, 0, HEXA, 7), added.channelsOf("FAV"))
    }

    @Test
    fun favouritesRemovedLeaveTheCursorOnTheNextOneLeft() {
        val next = favourites().choose(MenuAction.SELECT_MANY).press(DOWN, OK).inPanel(BatchAction.REMOVE_FAVOURITES)
        assertEquals(OrganizeGesture.RemoveFavourites(setOf(INFO_24, ARENA_2)), next.gesture)
        assertEquals("FAV" to 12, next.row)

        val previous = favourites().press(DOWN, DOWN).choose(MenuAction.SELECT_MANY).press(DOWN, OK).inPanel(BatchAction.REMOVE_FAVOURITES)
        assertEquals("FAV" to ARENA_2, previous.row)

        val emptied = favourites(SampleOrganization(favourites = listOf(INFO_24, ARENA_2))).choose(MenuAction.SELECT_MANY).press(DOWN, OK)
            .inPanel(BatchAction.REMOVE_FAVOURITES)
        assertEquals("BE" to 0, emptied.row)
        assertEquals(CHANNELS, emptied.state.list.focus)
    }

    @Test
    fun aPersonalGroupEmptiedKeepsTheCursorInTheirColumn() {
        val user = opened().choose(MenuAction.NEW_GROUP).user.let { opened(INFO_24, user = it).choose(AddToGroup("M1")).user }
        val emptied = opened(user = user, group = "M1").choose(MenuAction.SELECT_MANY).press(DOWN, OK).inPanel(BatchAction.REMOVE_FROM_GROUP)
        assertEquals(OrganizeGesture.RemoveAllFromGroup("M1", setOf(HEXA, INFO_24)), emptied.gesture)
        assertEquals("M1" to null, emptied.row)
        assertEquals(GROUPS, emptied.state.list.focus)
    }

    @Test
    fun puttingInAPersonalGroupOffersThemThenANewOne() {
        val user = opened().choose(MenuAction.NEW_GROUP).user.let { opened(INFO_24, user = it).choose(MenuAction.NEW_GROUP).user }
        val selecting = opened(7, user = user).choose(MenuAction.SELECT_MANY).press(DOWN, OK)
        val choosing = selecting.inPanel(BatchAction.ADD_TO_GROUP)
        assertEquals(listOf(AddToGroup("M1"), AddToGroup("M2"), MenuAction.NEW_GROUP), choosing.panel?.entries)
        assertEquals(OrganizeGesture.AddAllToGroup("M2", setOf(7, 8)), choosing.press(DOWN, OK).gesture)
        val made = choosing.press(DOWN, DOWN, OK)
        assertEquals(OrganizeGesture.NewGroupOf(setOf(7, 8)), made.gesture)
        assertEquals(OrganizeMode.Browsing, made.state.mode)
        val back = choosing.press(BACK)
        assertNull(back.gesture)
        assertEquals(selecting.state, back.state)
    }

    /** The ticked channels come together where the first is, in their order, and go a place at a time, within the group. */
    @Test
    fun theTickedChannelsMoveTogether() {
        val selecting = opened().choose(MenuAction.SELECT_MANY).press(DOWN, DOWN, OK, DOWN, DOWN, OK)
        val moving = selecting.inPanel(BatchAction.MOVE)
        assertEquals(OrganizeMode.MovingTicked(), moving.state.mode)
        assertEquals(listOf(5, 7, 9, 6, 8), moving.channelsOf("FR"))
        assertEquals("FR" to HEXA, moving.row)
        assertEquals("bounded", moving.state, moving.press(UP).state)
        val down = moving.press(DOWN, DOWN)
        assertEquals(listOf(6, 8, 5, 7, 9), down.channelsOf("FR"))
        assertEquals("bounded", down.state, down.press(DOWN).state)
        assertEquals("FR" to HEXA, down.row)

        val moved = down.press(OK)
        val gesture = OrganizeGesture.MoveChannels("FR", listOf(5, 7, 9), after = 8, before = null)
        assertEquals(gesture, moved.gesture)
        assertEquals(OrganizeMode.Browsing, moved.state.mode)
        assertEquals("replayed by the gesture", listOf(6, 8, 5, 7, 9), moved.channelsOf("FR"))
        assertEquals(listOf(6, 8, 5, 7, 9), gesture.on(SampleChannels.groups(COUNTRY)).first { it.key == "FR" }.channels)
        val undone = moved.press(BACK)
        assertEquals(OrganizeGesture.Undo(gesture), undone.gesture)
        assertEquals("the remote where it was", selecting.state, undone.state)

        val given = down.press(BACK)
        assertNull(given.gesture)
        assertEquals(selecting.state, given.state)
        assertEquals(listOf(5, 6, 7, 8, 9), given.channelsOf("FR"))
    }

    @Test
    fun theTickedGroupsMoveAmongThoseOfTheirKind() {
        val selecting = opened().press(LEFT).choose(MenuAction.SELECT_MANY).press(DOWN, DOWN, OK)
        val countries = SampleChannels.groups(COUNTRY).drop(1).map { it.key }
        val (be, fr, uk, fourth, fifth) = countries
        val moving = selecting.inPanel(BatchAction.MOVE)
        assertEquals(listOf("FAV", be, fr, fourth, uk, fifth), moving.shown.map { it.key })
        val moved = moving.press(UP, OK)
        val gesture = OrganizeGesture.MoveGroups(listOf(fr, fourth), after = null, before = be)
        assertEquals(gesture, moved.gesture)
        assertEquals(listOf("FAV", fr, fourth, be, uk, fifth), moved.shown.map { it.key })
        assertEquals(listOf("FAV", fr, fourth, be, uk, fifth), gesture.on(SampleChannels.groups(COUNTRY)).map { it.key })
    }

    @Test
    fun backAsksBeforeGivingUpTwoTickedOrMore() {
        val one = opened().choose(MenuAction.SELECT_MANY)
        assertEquals(OrganizeMode.Browsing, one.press(BACK).state.mode)
        assertNull("the list stays open", one.press(BACK).outcome)
        val two = one.press(DOWN, OK)
        val asked = two.press(BACK)
        assertEquals(OrganizeMode.Selecting(isLeaving = true), asked.state.mode)
        assertEquals(asked.state, asked.press(OK, DOWN).state)
        assertEquals(OrganizeState(asked.state.list), asked.state.answerLeaving(abandon = true))
        val goesOn = asked.state.answerLeaving(abandon = false)
        assertEquals(OrganizeMode.Selecting(), goesOn.mode)
        assertEquals(two.ticked, goesOn.ticked)
        assertEquals(OrganizeMode.Selecting(), asked.press(BACK).state.mode)
    }

    private companion object {
        val RANKINGS = mapOf("p" to COUNTRY, "t" to THEME, "c" to COUNTRY_THEME)
        val KEYS = mapOf(
            "U" to UP, "D" to DOWN, "L" to LEFT, "R" to RIGHT, "P" to NEXT_GROUP, "M" to PREVIOUS_GROUP,
            "OK" to OK, "OL" to MENU, "B" to BACK,
        )
        val ENTRIES: Map<MenuEntry, String> = mapOf(
            MenuAction.ADD_FAVOURITE to "fav", MenuAction.REMOVE_FAVOURITE to "fav", MenuAction.RENAME to "rename",
            MenuAction.CHANGE_LOGO to "logo", MenuAction.MOVE to "move", MenuAction.HIDE_CHANNEL to "hideCh",
            MenuAction.HIDE_COUNTRY to "hideC", MenuAction.HIDE_THEME to "hideT", MenuAction.RENAME_GROUP to "rename",
            MenuAction.DELETE_GROUP to "gdel", MenuAction.HIDE_GROUP to "hideG",
            MenuAction.REMOVE_FROM_GROUP to "ungroup", MenuAction.NEW_GROUP to "newG", MenuAction.HIDDEN_ITEMS to "hidden",
        )
        val PLAYLIST_ACTIONS = setOf(
            MenuAction.ADD_TO_PLAYLIST, MenuAction.REMOVE_FROM_PLAYLIST, MenuAction.NEW_PLAYLIST, MenuAction.RENAME_PLAYLIST, MenuAction.FIRST_NUMBER, MenuAction.DELETE_PLAYLIST,
        )
    }
}
