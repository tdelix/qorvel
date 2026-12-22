package io.github.zimbrel.qorvel.tv.channels

import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.model.ChannelRanking.COUNTRY
import io.github.zimbrel.qorvel.core.model.ChannelRanking.COUNTRY_THEME
import io.github.zimbrel.qorvel.core.model.ChannelRanking.THEME
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus.CHANNELS
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus.COUNTRIES
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus.GROUPS
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus.PROFILE
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus.PROGRAMMES
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus.RANKING
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus.SEARCH
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus.SETTINGS
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.BACK
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.DOWN
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.LEFT
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.MENU
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.NEXT_GROUP
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.OK
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.PREVIOUS_GROUP
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.RIGHT
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey.UP
import io.github.zimbrel.qorvel.tv.channels.SampleChannels.ARENA_2
import io.github.zimbrel.qorvel.tv.channels.SampleChannels.HEXA
import io.github.zimbrel.qorvel.tv.channels.SampleChannels.INFO_24
import io.github.zimbrel.qorvel.tv.channels.SampleChannels.KICK_SPORT
import io.github.zimbrel.qorvel.tv.channels.SampleChannels.LAGUNE_KIDS
import io.github.zimbrel.qorvel.tv.channels.SampleChannels.RITMO
import io.github.zimbrel.qorvel.tv.channels.SampleChannels.SOL_TV
import io.github.zimbrel.qorvel.tv.guide.GuideProgramme
import io.github.zimbrel.qorvel.tv.guide.SampleGuide.NOW
import io.github.zimbrel.qorvel.tv.guide.SampleGuide.at
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The transitions of the list, on the channels of [SampleChannels]. */
class ChannelListReducerTest {

    /** What the viewer sees selected: group key, channel, and start of the programme in their column. */
    private data class Seen(val focus: ChannelListFocus, val group: String?, val channel: Int?, val programme: Long? = null)

    private fun step(state: ChannelListState<Int>, key: ChannelListKey) =
        stepChannelList(SampleChannels.groups(state.ranking), state, key, NOW, SampleChannels::programmes)

    private fun ChannelListState<Int>.press(vararg keys: ChannelListKey) = keys.fold(this) { state, key ->
        step(state, key).also { assertNull("$key", it.outcome) }.state
    }

    private fun ChannelListState<Int>.seen(): Seen {
        val groups = SampleChannels.groups(ranking)
        val position = positionIn(groups) ?: return Seen(focus, null, null)
        val channel = position.channel?.let { groups[position.group].channels[it] }
        val programme = channel?.takeIf { focus == PROGRAMMES }?.let { SampleChannels.programmes(it).selectedBy(this, NOW)?.start }
        return Seen(focus, groups[position.group].key, channel, programme)
    }

    private fun opened(channel: Int = HEXA) = openChannelList(channel, COUNTRY)

    @Test
    fun opensOnTheChannelInItsGroupRatherThanInTheFavourites() {
        assertEquals(Seen(CHANNELS, "FR", INFO_24), opened(INFO_24).seen())
    }

    /** Nor in a group of the user, which comes before the others. */
    @Test
    fun opensOnTheChannelOutOfTheGroupsOfTheUser() {
        assertEquals("BE" to 2, openChannelList(2, COUNTRY).seenIn(refreshed))
        assertEquals("FAV" to 2, openChannelList(2, COUNTRY).seenIn(refreshed.filter { it.favourites }))
    }

    /** Only the group open shows: Up and Down go round it, and never reach another one. */
    @Test
    fun upAndDownGoRoundTheGroupAndNeverLeaveIt() {
        assertEquals(Seen(CHANNELS, "FR", 9), opened().press(UP).seen())
        assertEquals(Seen(CHANNELS, "FR", HEXA), opened().press(UP, DOWN).seen())
        assertEquals(Seen(CHANNELS, "ES", SOL_TV), opened(RITMO).press(DOWN).seen())
        val top = opened().press(PREVIOUS_GROUP, PREVIOUS_GROUP)
        assertEquals(Seen(CHANNELS, "FAV", INFO_24), top.seen())
        assertEquals(Seen(CHANNELS, "FAV", 8), top.press(UP).seen())
        assertEquals(Seen(CHANNELS, "FAV", INFO_24), top.press(UP, DOWN).seen())
    }

    /** In every group of every ranking, from its first channel: one round brings the remote back to it, through each channel once. */
    @Test
    fun noNumberOfPressesLeavesTheGroup() = ChannelRanking.entries.forEach { ranking ->
        SampleChannels.groups(ranking).forEach { group ->
            val first = ChannelListState(ranking, CHANNELS, group.channels.first(), group.key)
            for (key in listOf(UP, DOWN)) {
                var state = first
                val seen = List(2 * group.channels.size + 1) { state = state.press(key); state.seen() }
                assertEquals("$ranking ${group.key} $key", setOf(group.key), seen.map { it.group }.toSet())
                assertEquals("$ranking ${group.key} $key", group.channels.toSet(), seen.map { it.channel }.toSet())
                assertEquals("$ranking ${group.key} $key", first.seen(), seen[group.channels.size - 1])
            }
        }
    }

    @Test
    fun upAndDownLeaveAGroupOfOneChannelAsItIs() {
        val alone = ChannelListState(COUNTRY_THEME, CHANNELS, RITMO, "ES/music")
        assertEquals(listOf(RITMO), SampleChannels.groups(COUNTRY_THEME).single { it.key == "ES/music" }.channels)
        for (key in listOf(UP, DOWN)) assertEquals(ChannelListStep(alone), step(alone, key))
    }

    private val refreshed = listOf(ChannelGroup("FAV", listOf(2), favourites = true), ChannelGroup("M1", listOf(2, 6), personal = true), ChannelGroup("BE", listOf(1, 2, 3)), ChannelGroup("FR", listOf(4, 5)))

    private fun ChannelListState<Int>.seenIn(groups: List<ChannelGroup<Int>>) = positionIn(groups)?.let { groups[it.group].key to it.channel?.let(groups[it.group].channels::get) }

    /** A list refreshed under the remote: it stays in its group, at the same row brought back within its bounds, wherever the channel went. */
    @Test
    fun aChannelGoneFromItsGroupLeavesTheRemoteAtItsRowThere() {
        val on = ChannelListState(COUNTRY, CHANNELS, 3, "BE", row = 2)
        assertEquals("BE" to 2, on.seenIn(refreshed.map { if (it.key == "BE") it.copy(channels = listOf(1, 2)) else it }))
        assertEquals("moved to another group", "BE" to 2, on.seenIn(refreshed.map { if (it.key == "BE") it.copy(channels = listOf(1, 2)) else if (it.key == "FR") it.copy(channels = listOf(3, 4, 5)) else it }))
        val middle = ChannelListState(COUNTRY, CHANNELS, 2, "BE", row = 1)
        assertEquals("BE" to 3, middle.seenIn(refreshed.map { if (it.key == "BE") it.copy(channels = listOf(1, 3)) else it }))
        assertEquals("BE" to 1, step(middle, DOWN, refreshed.map { if (it.key == "BE") it.copy(channels = listOf(1, 3)) else it }).state.seenIn(refreshed))
    }

    /** As for a number typed: out of the favourites and of the groups of the user, else where it is; without it, the first group with channels. */
    @Test
    fun aGroupGoneLeadsToTheGroupTheChannelHasForItsNumber() {
        assertEquals("BE" to 2, ChannelListState(COUNTRY, CHANNELS, 2, "M9").seenIn(refreshed))
        assertEquals("M1" to 6, ChannelListState(COUNTRY, CHANNELS, 6, "M9").seenIn(refreshed))
        assertEquals("FAV" to 2, ChannelListState(COUNTRY, CHANNELS, 9, "M9").seenIn(refreshed))
        assertEquals("BE" to 2, openChannelList(2, COUNTRY).seenIn(refreshed))
    }

    private fun step(state: ChannelListState<Int>, key: ChannelListKey, groups: List<ChannelGroup<Int>>) = stepChannelList(groups, state, key, NOW, { null })

    @Test
    fun theColumnOfGroupsKeepsTheChannelUntilAnotherGroupIsChosen() {
        val groups = opened(INFO_24).press(LEFT)
        assertEquals(Seen(GROUPS, "FR", INFO_24), groups.seen())
        for (key in listOf(RIGHT, OK)) assertEquals(Seen(CHANNELS, "FR", INFO_24), groups.press(key).seen())
        assertEquals(Seen(GROUPS, "UK", 10), groups.press(DOWN).seen())
        assertEquals(Seen(GROUPS, "FR", HEXA), groups.press(DOWN, UP).seen())
    }

    @Test
    fun downOnTheLastGroupGoesBackToItsFirstChannel() {
        assertEquals(Seen(GROUPS, "ES", SOL_TV), opened(RITMO).press(LEFT, DOWN).seen())
    }

    @Test
    fun theSelectorTopsTheGroupsAndKeepsTheChannel() {
        val selector = opened().press(LEFT, UP, UP, UP)
        assertEquals(Seen(RANKING, "FAV", INFO_24), selector.seen())
        assertEquals(selector, selector.press(LEFT))
        for (key in listOf(RIGHT, DOWN)) assertEquals(Seen(GROUPS, "FAV", INFO_24), selector.press(key).seen())
    }

    @Test
    fun theSearchTopsTheSelectorAndKeepsTheRow() {
        val selector = opened(7).press(LEFT, LEFT)
        val search = selector.press(UP)
        assertEquals(Seen(SEARCH, "FR", 7), search.seen())
        assertEquals(search, search.press(UP, LEFT, MENU))
        assertEquals(selector, search.press(DOWN))
        assertEquals(selector.press(RIGHT), search.press(RIGHT))
        assertEquals(ChannelListStep(search, ChannelListOutcome.Search), step(search, OK))
        assertEquals(ChannelListOutcome.Top, step(search, BACK).outcome)
        assertEquals(Seen(CHANNELS, "UK", 10), search.press(NEXT_GROUP).seen())
    }

    /** A list without a channel still leads to the search, and back. */
    @Test
    fun theSearchIsReachedAboveAnEmptyList() {
        val press = { state: ChannelListState<Int>, key: ChannelListKey -> stepChannelList(emptyList(), state, key, NOW, programmesOf = { null }) }
        val search = listOf(LEFT, LEFT, UP).fold(openChannelList(2, COUNTRY)) { state, key -> press(state, key).state }
        assertEquals(SEARCH, search.focus)
        assertEquals(ChannelListOutcome.Search, press(search, OK).outcome)
        assertEquals(RANKING, press(search, DOWN).state.focus)
    }

    @Test
    fun leftFromAnyGroupLeadsToTheSelectorAndBackToTheSameRow() {
        val groups = opened(7).press(LEFT)
        val selector = groups.press(LEFT)
        assertEquals(Seen(RANKING, "FR", 7), selector.seen())
        for (key in listOf(RIGHT, DOWN)) assertEquals(groups, selector.press(key))
        // Through the other rankings too: the channel is in a group of each.
        assertEquals(Seen(GROUPS, "FR", 7), selector.press(OK, OK, OK, DOWN).seen())
    }

    @Test
    fun theProfileTopsTheSearchWhereItShows() {
        fun step(state: ChannelListState<Int>, key: ChannelListKey) =
            stepChannelList(SampleChannels.groups(state.ranking), state, key, NOW, SampleChannels::programmes, hasProfile = true)
        val search = opened(7).press(LEFT, LEFT, UP)
        assertEquals(ChannelListStep(search), step(search, LEFT))
        val profile = step(search, UP).state
        assertEquals(Seen(PROFILE, "FR", 7), profile.seen())
        // The search is under it, and on its left.
        for (key in listOf(LEFT, DOWN)) assertEquals(search, step(profile, key).state)
        assertEquals(Seen(GROUPS, "FR", 7), step(profile, RIGHT).state.seen())
        assertEquals(ChannelListStep(profile), step(profile, UP))
        assertEquals(ChannelListStep(profile, ChannelListOutcome.Profiles), step(profile, OK))
        assertEquals(ChannelListStep(profile, ChannelListOutcome.Top), step(profile, BACK))
        assertEquals(Seen(CHANNELS, "UK", 10), step(profile, NEXT_GROUP).state.seen())
    }

    /**
     * Under the groups, however many they are, and one Left from any of them, from the search too: the settings are near wherever the
     * remote is in the column. The selector and the settings are one Left from each other.
     */
    @Test
    fun theSettingsAreOneLeftFromTheColumnAndFromTheSelector() {
        fun step(state: ChannelListState<Int>, key: ChannelListKey) =
            stepChannelList(SampleChannels.groups(state.ranking), state, key, NOW, SampleChannels::programmes, hasProfile = true, hasSettings = true)
        fun ChannelListState<Int>.press(vararg keys: ChannelListKey) = keys.fold(this) { state, key -> step(state, key).state }
        val column = opened(7).press(LEFT)
        assertEquals(Seen(GROUPS, "FR", 7), column.seen())
        val settings = column.press(LEFT)
        assertEquals(Seen(SETTINGS, "FR", 7), settings.seen())
        val selector = settings.press(LEFT)
        assertEquals(Seen(RANKING, "FR", 7), selector.seen())
        assertEquals("one Left from each other", settings, selector.press(LEFT))
        assertEquals("the column is one Down from the selector", column.seen(), selector.press(DOWN).seen())
        assertEquals("from the search", settings, selector.press(UP).press(LEFT))
        assertEquals(ChannelListStep(settings, ChannelListOutcome.Settings), step(settings, OK))
        assertEquals(ChannelListStep(settings, ChannelListOutcome.Top), step(settings, BACK))
        for (key in listOf(DOWN, MENU)) assertEquals(ChannelListStep(settings), step(settings, key))
        for (key in listOf(UP, RIGHT)) assertEquals(Seen(GROUPS, "FR", 7), settings.press(key).seen())
        assertEquals(Seen(CHANNELS, "UK", 10), settings.press(NEXT_GROUP).seen())

        val groups = SampleChannels.groups(COUNTRY)
        val last = (1..groups.size).fold(column.press(DOWN)) { state, _ -> if (state.group == groups.last().key) state else state.press(DOWN) }
        assertEquals(GROUPS to groups.last().key, last.focus to last.group)
        assertEquals(last.copy(focus = SETTINGS), last.press(DOWN))
        assertEquals(last.copy(focus = SETTINGS), last.press(LEFT))
        assertEquals(last, last.press(DOWN, UP))
    }

    /** Where the column shows no settings, as in the guide's, Left from a group still leads to the selector, and the search keeps it. */
    @Test
    fun withoutTheSettingsLeftFromAGroupLeadsToTheSelector() {
        val column = opened(7).press(LEFT)
        assertEquals(Seen(RANKING, "FR", 7), column.press(LEFT).seen())
        val search = column.press(LEFT, UP)
        assertEquals(SEARCH, search.focus)
        assertEquals(search, search.press(LEFT))
    }

    @Test
    fun theSettingsAreReachedFromAnEmptyList() {
        fun step(state: ChannelListState<Int>, key: ChannelListKey) = stepChannelList(emptyList(), state, key, NOW, { null }, hasSettings = true)
        for (keys in listOf(listOf(LEFT, LEFT), listOf(LEFT, LEFT, LEFT, LEFT), listOf(LEFT, DOWN))) {
            val settings = keys.fold(openChannelList(1, COUNTRY)) { state, key -> step(state, key).state }
            assertEquals(ChannelListOutcome.Settings, step(settings, OK).outcome)
        }
    }

    /** Where nothing is left to show, another profile may have more. */
    @Test
    fun theProfileIsReachedFromAnEmptyList() {
        fun step(state: ChannelListState<Int>, key: ChannelListKey) = stepChannelList(emptyList(), state, key, NOW, { null }, hasProfile = true)
        val profile = listOf(LEFT, LEFT, UP, UP).fold(openChannelList(1, COUNTRY)) { state, key -> step(state, key).state }
        assertEquals(ChannelListOutcome.Profiles, step(profile, OK).outcome)
    }

    /** A personal group may be empty: the selector does not lose it for the row that follows. */
    @Test
    fun anEmptyGroupIsFoundAgainBelowTheSelector() {
        val mine = listOf(ChannelGroup("FAV", listOf(1), favourites = true), ChannelGroup("M1", emptyList<Int>(), personal = true), ChannelGroup("BE", listOf(2)))
        val press = { state: ChannelListState<Int>, key: ChannelListKey -> stepChannelList(mine, state, key, NOW, programmesOf = { null }).state }
        val group = listOf(LEFT, UP).fold(openChannelList(2, COUNTRY), press)
        assertEquals("M1" to null, group.group to group.channel)
        assertEquals(group, listOf(LEFT, DOWN).fold(group, press))
    }

    @Test
    fun okOnTheSelectorGoesThroughTheRankingsWithTheSameChannelOutOfTheFavourites() {
        var state = opened().press(LEFT, UP, UP, UP)
        val visited = List(3) { state = state.press(OK); state.ranking to state.seen() }
        val expected = listOf(THEME to "Tinfo", COUNTRY_THEME to "FR/info", COUNTRY to "FR")
        assertEquals(expected.map { (ranking, group) -> ranking to Seen(RANKING, group, INFO_24) }, visited)
    }

    @Test
    fun channelPlusAndMinusGoToTheFirstChannelOfTheNextGroupFromAnyColumn() {
        val channels = opened(INFO_24)
        for (state in listOf(channels, channels.press(LEFT), channels.press(RIGHT, UP))) {
            assertEquals(Seen(CHANNELS, "UK", 10), state.press(NEXT_GROUP).seen())
            assertEquals(Seen(CHANNELS, "BE", 0), state.press(PREVIOUS_GROUP).seen())
        }
        val selector = channels.press(LEFT, UP, UP, UP)
        assertEquals(Seen(CHANNELS, "BE", 0), selector.press(NEXT_GROUP).seen())
        assertEquals(Seen(CHANNELS, "FAV", INFO_24), selector.press(PREVIOUS_GROUP).seen())
    }

    @Test
    fun atBothEndsChannelPlusAndMinusGoToTheFirstChannelOfTheGroup() {
        assertEquals(Seen(CHANNELS, "ES", SOL_TV), opened(RITMO).press(NEXT_GROUP).seen())
        val favourites = opened().press(PREVIOUS_GROUP, PREVIOUS_GROUP, DOWN)
        assertEquals(Seen(CHANNELS, "FAV", ARENA_2), favourites.seen())
        assertEquals(Seen(CHANNELS, "FAV", INFO_24), favourites.press(PREVIOUS_GROUP).seen())
    }

    @Test
    fun theProgrammesOpenOnTheOneOnAirAndStopAtBothEnds() {
        val onAir = opened(INFO_24).press(RIGHT)
        assertEquals(Seen(PROGRAMMES, "FR", INFO_24, at(20)), onAir.seen())
        assertEquals(at(19), onAir.press(UP).seen().programme)
        assertEquals(at(18), onAir.press(UP, UP, UP).seen().programme)
        assertEquals(at(23), onAir.press(DOWN, DOWN, DOWN, DOWN, DOWN).seen().programme)
        assertEquals(onAir, onAir.press(UP, DOWN))
    }

    @Test
    fun leftAndBackLeaveTheProgrammesForTheSameChannel() {
        val state = opened(INFO_24).press(RIGHT, UP)
        for (key in listOf(LEFT, BACK)) {
            assertEquals(Seen(CHANNELS, "FR", INFO_24), state.press(key).seen())
            assertEquals("the choice is forgotten", at(20), state.press(key, RIGHT).seen().programme)
        }
    }

    @Test
    fun okPlaysTheChannelOrReplaysThePastProgramme() {
        val channels = opened(INFO_24)
        assertEquals(ChannelListOutcome.Play(INFO_24), step(channels, OK).outcome)
        assertEquals(ChannelListOutcome.Play(INFO_24), step(channels.press(RIGHT), OK).outcome)
        val past = channels.press(RIGHT, UP)
        assertEquals(ChannelListOutcome.Replay(INFO_24, GuideProgramme(at(19), at(20))), step(past, OK).outcome)
    }

    /** The window shows the channel or the programme first: OK on what it shows already gives it the whole screen. */
    @Test
    fun okPutsInTheWindowWhatItDoesNotShowAndGivesTheWholeScreenToWhatItShows() {
        fun okOn(state: ChannelListState<Int>, shown: InsetShows<Int>?) =
            stepChannelList(SampleChannels.groups(state.ranking), state, OK, NOW, SampleChannels::programmes, shown = shown).outcome
        val channels = opened(INFO_24)
        val onAir = channels.press(RIGHT)
        val past = channels.press(RIGHT, UP)
        val replayed = GuideProgramme(at(19), at(20))
        for (state in listOf(channels, onAir)) {
            assertEquals(ChannelListOutcome.Play(INFO_24, fullScreen = false), okOn(state, null))
            assertEquals(ChannelListOutcome.Play(INFO_24, fullScreen = false), okOn(state, InsetShows(HEXA, null)))
            assertEquals(ChannelListOutcome.Play(INFO_24, fullScreen = true), okOn(state, InsetShows(INFO_24, null)))
            // Its live, while the window replays a programme of it, takes the place of the replay.
            assertEquals(ChannelListOutcome.Play(INFO_24, fullScreen = false), okOn(state, InsetShows(INFO_24, at(19))))
        }
        assertEquals(ChannelListOutcome.Replay(INFO_24, replayed, fullScreen = false), okOn(past, null))
        assertEquals(ChannelListOutcome.Replay(INFO_24, replayed, fullScreen = false), okOn(past, InsetShows(INFO_24, null)))
        assertEquals(ChannelListOutcome.Replay(INFO_24, replayed, fullScreen = false), okOn(past, InsetShows(INFO_24, at(18))))
        assertEquals(ChannelListOutcome.Replay(INFO_24, replayed, fullScreen = true), okOn(past, InsetShows(INFO_24, at(19))))
        // What is to come is reminded, whatever the window shows.
        val toCome = channels.press(RIGHT, DOWN)
        for (shown in listOf(null, InsetShows(INFO_24, null))) assertTrue(okOn(toCome, shown) is ChannelListOutcome.Remind)
    }

    @Test
    fun okSetsAReminderOfAProgrammeToComeAndTheListStays() {
        val state = opened(INFO_24).press(RIGHT, DOWN)
        assertEquals(PROGRAMMES, state.focus)
        val step = step(state, OK)
        val next = (step.outcome as ChannelListOutcome.Remind).also { assertEquals(INFO_24, it.channel) }.programme
        assertEquals(state, step.state)
        assertTrue("${next.start}", next.start > NOW)
    }

    @Test
    fun okDoesNothingOnAPastProgrammeWithoutReplay() {
        val state = opened(ARENA_2).press(RIGHT, UP)
        assertEquals(PROGRAMMES, state.focus)
        assertEquals(ChannelListStep(state), step(state, OK))
    }

    @Test
    fun backAloneLeavesTheListFromTheColumnOfTheGroups() {
        val groups = opened().press(LEFT)
        for (state in listOf(groups, groups.press(LEFT))) {
            assertEquals("from ${state.focus}", ChannelListOutcome.Top, step(state, BACK).outcome)
            assertNull("from ${state.focus}", step(state, LEFT).outcome)
        }
    }

    /** From the programmes to the channel, then to its group: what the window shows is not touched, and the channel is come back to. */
    @Test
    fun backGoesUpOneLevelAtATime() {
        val arena = opened(ARENA_2)
        val up = step(arena.press(RIGHT), BACK)
        assertNull(up.outcome)
        assertEquals("as Left does", arena.press(RIGHT, LEFT), up.state)
        assertEquals(arena.seen(), up.state.seen())
        val group = step(up.state, BACK)
        assertNull(group.outcome)
        assertEquals("as Left does", up.state.press(LEFT), group.state)
        assertEquals(arena.seen(), group.state.press(RIGHT).seen())
        assertEquals(ChannelListStep(group.state, ChannelListOutcome.Top), step(group.state, BACK))
    }

    /** Under a country and a theme there is one level more: the theme, then its country folded. */
    @Test
    fun backGoesThroughTheThemeAndItsCountry() {
        val theme = inCountries(INFO_24).press(BACK)
        assertEquals(Seen(GROUPS, "FR/info", INFO_24), theme.seen())
        val country = theme.press(BACK)
        assertEquals(Seen(COUNTRIES, "FR/info", INFO_24), country.seen())
        assertEquals(ChannelListOutcome.Top, step(country, BACK).outcome)
    }

    // The countries folded, under a country and a theme.

    private fun inCountries(channel: Int = HEXA) = openChannelList(channel, COUNTRY_THEME)

    private fun ChannelListState<Int>.pressWhile(playing: Int, vararg keys: ChannelListKey) = keys.fold(this) { state, key ->
        stepChannelList(SampleChannels.groups(COUNTRY_THEME), state, key, NOW, SampleChannels::programmes, shown = InsetShows(playing, null))
            .also { assertNull("$key", it.outcome) }.state
    }

    /** Left from a theme folds its country, the remote on it: Up and Down then go from country to country, the favourites above. */
    @Test
    fun upAndDownGoFromCountryToCountry() {
        val france = inCountries().press(LEFT, LEFT)
        assertEquals(Seen(COUNTRIES, "FR/gen", HEXA), france.seen())
        assertEquals(Seen(COUNTRIES, "UK/gen", 10), france.press(DOWN).seen())
        assertEquals(Seen(COUNTRIES, "ES/gen", SOL_TV), france.press(DOWN, DOWN, DOWN, DOWN).seen())
        assertEquals("the last one stays", Seen(COUNTRIES, "ES/gen", SOL_TV), france.press(DOWN, DOWN, DOWN, DOWN, DOWN).seen())
        assertEquals(Seen(COUNTRIES, "BE/gen", 0), france.press(UP).seen())
        assertEquals("the favourites above the first country", Seen(GROUPS, "FAV", INFO_24), france.press(UP, UP).seen())
        assertEquals(Seen(RANKING, "FAV", INFO_24), france.press(UP, UP, UP).seen())
        assertEquals("and down from them to the first country", Seen(COUNTRIES, "BE/gen", 0), france.press(UP, UP, DOWN).seen())
    }

    /** Into a country, on the theme left in it, else on that of the channel playing, else on its first. */
    @Test
    fun okAndRightEnterACountryOnTheThemeToComeBackTo() {
        val documentaries = inCountries(9).press(LEFT, LEFT)
        assertEquals(Seen(COUNTRIES, "FR/doc", 9), documentaries.seen())
        for (key in listOf(OK, RIGHT)) {
            assertEquals(Seen(GROUPS, "FR/doc", 9), documentaries.press(key).seen())
            assertEquals("the theme left", Seen(GROUPS, "FR/doc", 9), documentaries.press(DOWN, UP, key).seen())
            assertEquals("the first theme", Seen(GROUPS, "UK/gen", 10), documentaries.press(DOWN, key).seen())
            assertEquals("Right from a theme to its channels", Seen(CHANNELS, "UK/gen", 10), documentaries.press(DOWN, key, RIGHT).seen())
        }
        val playing = inCountries().pressWhile(KICK_SPORT, LEFT, LEFT, DOWN, DOWN)
        assertEquals("the theme of the channel playing, on it", Seen(COUNTRIES, "DE/sport", KICK_SPORT), playing.seen())
        assertEquals(Seen(GROUPS, "DE/sport", KICK_SPORT), playing.press(OK).seen())
    }

    /** Up and Down stay among the themes of the country open, and stop at both ends. */
    @Test
    fun theThemesOfACountryAreBounded() {
        val first = inCountries().press(LEFT)
        assertEquals(Seen(GROUPS, "FR/gen", HEXA), first.seen())
        assertEquals("Up on the first theme does nothing", first, first.press(UP))
        assertEquals(Seen(GROUPS, "FR/info", INFO_24), first.press(DOWN).seen())
        val last = first.press(DOWN, DOWN, DOWN, DOWN)
        assertEquals(Seen(GROUPS, "FR/doc", 9), last.seen())
        assertEquals("never the theme of another country", last, last.press(DOWN))
    }

    @Test
    fun leftAndBackFromAThemeFoldItsCountry() {
        val sport = inCountries().press(LEFT, DOWN, DOWN)
        for (key in listOf(LEFT, BACK)) {
            val folded = sport.press(key)
            assertEquals(Seen(COUNTRIES, "FR/sport", 7), folded.seen())
            assertEquals("Up and Down then come back to it", Seen(COUNTRIES, "FR/sport", 7), folded.press(DOWN, UP).seen())
        }
    }

    /** At the level of the countries, Left goes to the ranking selector and Back closes the list, as from the column of the groups; and back. */
    @Test
    fun leftAndBackOnACountryAreThoseOfTheColumn() {
        val france = inCountries().press(LEFT, DOWN, LEFT)
        assertEquals(ChannelListOutcome.Top, step(france, BACK).outcome)
        val selector = france.press(LEFT)
        assertEquals(Seen(RANKING, "FR/info", INFO_24), selector.seen())
        for (key in listOf(DOWN, RIGHT)) assertEquals("back to the country folded", Seen(COUNTRIES, "FR/info", INFO_24), selector.press(key).seen())
        assertEquals("then into it on the same theme", Seen(GROUPS, "FR/info", INFO_24), selector.press(RIGHT, RIGHT).seen())
        assertEquals(ChannelListOutcome.Top, step(inCountries().press(LEFT, LEFT, UP, UP), BACK).outcome)
    }

    /** From the settings, the search and the profile, back into the column on the country folded; the settings under the last country. */
    @Test
    fun theColumnIsComeBackToOnItsCountryFolded() {
        fun ChannelListState<Int>.press(vararg keys: ChannelListKey) = keys.fold(this) { state, key ->
            stepChannelList(SampleChannels.groups(COUNTRY_THEME), state, key, NOW, SampleChannels::programmes, hasProfile = true, hasSettings = true).state
        }
        val france = inCountries().press(LEFT, DOWN, LEFT)
        val folded = Seen(COUNTRIES, "FR/info", INFO_24)
        val settings = france.press(LEFT)
        assertEquals(SETTINGS, settings.focus)
        for (key in listOf(UP, RIGHT)) assertEquals("from the settings", folded, settings.press(key).seen())
        val search = france.press(LEFT, LEFT, UP)
        assertEquals(SEARCH, search.focus)
        assertEquals("from the search", folded, search.press(RIGHT).seen())
        val profile = search.press(UP)
        assertEquals(PROFILE, profile.focus)
        assertEquals("from the profile", folded, profile.press(RIGHT).seen())

        val spain = france.press(DOWN, DOWN, DOWN)
        assertEquals(Seen(COUNTRIES, "ES/gen", SOL_TV), spain.seen())
        assertEquals(SETTINGS, spain.press(DOWN).focus)
        assertEquals("and up from them to it", Seen(COUNTRIES, "ES/gen", SOL_TV), spain.press(DOWN, UP).seen())
    }

    /** Opened on the channel playing, in its theme: Left reaches that theme, its country open. */
    @Test
    fun theListOpensInTheCountryOfTheChannel() {
        assertEquals(Seen(CHANNELS, "DE/sport", KICK_SPORT), inCountries(KICK_SPORT).seen())
        assertEquals(Seen(GROUPS, "DE/sport", KICK_SPORT), inCountries(KICK_SPORT).press(LEFT).seen())
    }

    /** Channel + and − go on from theme to theme, from one country to the next, to the channels. */
    @Test
    fun channelPlusAndMinusCrossTheCountries() {
        for (start in listOf(inCountries(9), inCountries(9).press(LEFT), inCountries(9).press(LEFT, LEFT))) {
            assertEquals(Seen(CHANNELS, "UK/gen", 10), start.press(NEXT_GROUP).seen())
            assertEquals(Seen(CHANNELS, "FR/film", 8), start.press(PREVIOUS_GROUP).seen())
        }
        assertEquals("then Left reaches the theme in the country it opened", Seen(GROUPS, "UK/gen", 10), inCountries(9).press(NEXT_GROUP, LEFT).seen())
    }

    /** A country whose themes are apart is one line, where its first theme is. */
    @Test
    fun aCountryIsOneLineWhereverItsThemesAre() {
        val split = listOf(
            ChannelGroup("FAV", listOf(1), favourites = true), ChannelGroup("FR/a", listOf(2), country = Country("FR")),
            ChannelGroup("BE/a", listOf(3), country = Country("BE")), ChannelGroup("FR/b", listOf(4), country = Country("FR")),
        )
        assertEquals(
            listOf(GroupLine.Alone(0), GroupLine.OfCountry(Country("FR"), listOf(1, 3)), GroupLine.OfCountry(Country("BE"), listOf(2))),
            split.groupLines(),
        )
        val press = { state: ChannelListState<Int>, key: ChannelListKey -> stepChannelList(split, state, key, NOW, programmesOf = { null }).state }
        val france = listOf(LEFT).fold(openChannelList(2, COUNTRY_THEME), press)
        assertEquals("FR/b", press(france, DOWN).group)
        assertEquals("BE/a", listOf(LEFT, DOWN).fold(france, press).group)
        assertEquals(COUNTRIES, listOf(LEFT, DOWN).fold(france, press).focus)
    }

    /** In the other rankings, every group is a line of its own. */
    @Test
    fun withoutCountriesEveryGroupIsALine() = listOf(COUNTRY, THEME).forEach { ranking ->
        val groups = SampleChannels.groups(ranking)
        assertEquals(groups.indices.map { GroupLine.Alone(it) }, groups.groupLines())
    }

    /**
     * step-list-trace.txt: 4,000 keys drawn at random and where each must lead. Each line: key, ranking (p, t, c), column
     * (-1 selector, 0 groups, 1 channels, 2 programmes, 3 countries folded), group key, channel index, start of the selected programme
     * (minutes, - out of the programmes), outcome (-, close, play:channel, replay:channel:start). A key that closes the
     * list leaves the first columns as they were; the list then opens again on the channel left playing. Nothing is above
     * the selector there: the way to the search is left at once. Up and Down go round the group of the channel, never to another.
     */
    @Test
    fun followsTheRecordedKeysStepByStep() {
        val keys = mapOf(
            "U" to UP, "D" to DOWN, "L" to LEFT, "R" to RIGHT,
            "P" to NEXT_GROUP, "M" to PREVIOUS_GROUP, "OK" to OK, "B" to BACK,
        )
        val rankings = mapOf("p" to COUNTRY, "t" to THEME, "c" to COUNTRY_THEME)
        val focuses = mapOf("-1" to RANKING, "0" to GROUPS, "1" to CHANNELS, "2" to PROGRAMMES, "3" to COUNTRIES)
        val trace = checkNotNull(javaClass.getResource("/channels/step-list-trace.txt")).readText().trim().lines()
        assertEquals(4000, trace.size)
        val visited = hashSetOf<Pair<ChannelRanking, ChannelListFocus>>()
        var playing = HEXA
        var state = opened()
        trace.forEachIndexed { index, line ->
            val (key, ranking, focus, group, channel) = line.split(' ')
            val (programme, outcome) = line.split(' ').drop(5)
            val result = step(state, keys.getValue(key)).let { if (it.state.focus == SEARCH) step(it.state, DOWN) else it }
            state = result.state
            val expected = Seen(focuses.getValue(focus), group, channel.toInt(), programme.toIntOrNull()?.let { at(0, it) })
            assertEquals("step ${index + 1}: $line", rankings.getValue(ranking) to expected, state.ranking to state.seen())
            assertEquals("step ${index + 1}: $line", outcome, result.outcome.traced())
            visited += state.ranking to state.focus
            when (val it = result.outcome) {
                null, is ChannelListOutcome.Remind -> return@forEachIndexed
                is ChannelListOutcome.Play -> playing = it.channel
                is ChannelListOutcome.Replay -> playing = it.channel
                ChannelListOutcome.Top, ChannelListOutcome.Search, ChannelListOutcome.Profiles, ChannelListOutcome.Settings -> Unit
            }
            state = openChannelList(playing, state.ranking)
        }
        val columns = ChannelRanking.entries.flatMap { ranking -> listOf(RANKING, GROUPS, CHANNELS, PROGRAMMES).map { ranking to it } } + (COUNTRY_THEME to COUNTRIES)
        assertEquals("every column in every ranking", columns.toSet(), visited)
    }

    private fun ChannelListOutcome<Int>?.traced(): String = when (this) {
        // The trace is from before the reminders.
        null, is ChannelListOutcome.Remind -> "-"
        ChannelListOutcome.Top -> "close"
        ChannelListOutcome.Search -> "search"
        ChannelListOutcome.Profiles -> "profiles"
        ChannelListOutcome.Settings -> "settings"
        is ChannelListOutcome.Play -> "play:$channel"
        is ChannelListOutcome.Replay -> "replay:$channel:${programme.start / 60_000}"
    }

    // A number typed.

    /** From another group and the column of the programmes, a number leads to the channel in the group found for it, in the column of the channels. */
    @Test
    fun aNumberLeadsToTheChannelInTheGroupFoundForIt() {
        val groups = SampleChannels.groups(COUNTRY)
        val programmes = openChannelList(HEXA, COUNTRY).press(RIGHT, DOWN)
        assertEquals(PROGRAMMES, programmes.focus)
        val led = programmes.toNumbered(groups, SOL_TV, "ES")
        assertEquals(Seen(CHANNELS, "ES", SOL_TV), led.seen())
        assertNull("the programme on air", led.programmeStart)
        assertEquals("the favourites when they are the group found", Seen(CHANNELS, "FAV", INFO_24), programmes.toNumbered(groups, INFO_24, "FAV").seen())
    }

    /** Where the countries fold, on the theme that has the channel, its country open. */
    @Test
    fun aNumberLeadsIntoTheThemeOfItsCountry() {
        val folded = inCountries().press(LEFT, LEFT)
        assertEquals(COUNTRIES, folded.focus)
        assertEquals(Seen(CHANNELS, "DE/sport", KICK_SPORT), folded.toNumbered(SampleChannels.groups(COUNTRY_THEME), KICK_SPORT, "DE/sport").seen())
    }
}
