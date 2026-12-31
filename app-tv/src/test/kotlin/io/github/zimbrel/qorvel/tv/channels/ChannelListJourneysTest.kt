package io.github.zimbrel.qorvel.tv.channels

import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import io.github.zimbrel.qorvel.tv.channels.SampleChannels.HEXA
import io.github.zimbrel.qorvel.tv.channels.SampleChannels.INFO_24
import io.github.zimbrel.qorvel.tv.channels.SampleChannels.KICK_SPORT
import io.github.zimbrel.qorvel.tv.guide.SampleGuide
import io.github.zimbrel.qorvel.tv.guide.SampleGuide.NOW
import io.github.zimbrel.qorvel.tv.guide.SampleGuide.at
import io.github.zimbrel.qorvel.tv.live.LiveState
import io.github.zimbrel.qorvel.tv.live.openLive
import io.github.zimbrel.qorvel.tv.live.stepLive
import io.github.zimbrel.qorvel.tv.rail.RailEntry
import io.github.zimbrel.qorvel.tv.rail.next
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The fewest presses of common journeys, on the live screen and its list: a change of the navigation must not add any. */
class ChannelListJourneysTest {

    /**
     * The live screen, the list above it when open in [ranking], and the programme replayed, if any; [rail] is where the remote is in the
     * rail over the list, null while it is in the list; [inside] what the rail opened, over them all.
     */
    private data class Screen(
        val live: LiveState<Int>,
        val list: ChannelListState<Int>? = null,
        val replayed: Long? = null,
        val ranking: ChannelRanking = ChannelRanking.COUNTRY,
        val rail: RailEntry? = null,
        val inside: RailEntry? = null,
        val isQuitAsked: Boolean = false,
    )

    private enum class Key(val code: Int, val inList: ChannelListKey) {
        U(RemoteKeys.DPAD_UP, ChannelListKey.UP),
        D(RemoteKeys.DPAD_DOWN, ChannelListKey.DOWN),
        L(RemoteKeys.DPAD_LEFT, ChannelListKey.LEFT),
        R(RemoteKeys.DPAD_RIGHT, ChannelListKey.RIGHT),
        OK(RemoteKeys.DPAD_CENTER, ChannelListKey.OK),
        B(RemoteKeys.BACK, ChannelListKey.BACK),
        P(RemoteKeys.CHANNEL_UP, ChannelListKey.NEXT_GROUP),
        M(RemoteKeys.CHANNEL_DOWN, ChannelListKey.PREVIOUS_GROUP),
    }

    private val mapping = RemoteMapping()
    private val live = Screen(openLive(HEXA))
    private val list = Screen(openLive(HEXA).copy(bannerVisible = false), openChannelList(HEXA, ChannelRanking.COUNTRY))

    /** The rail, whose arrows and OK are those of its keys; what it opens is not some of these journeys. */
    private fun Screen.inRail(on: RailEntry, key: Key): Screen = when (key) {
        Key.U -> copy(rail = on.next(-1, isHeld = false))
        Key.D -> copy(rail = on.next(1, isHeld = false))
        Key.R -> copy(rail = null)
        Key.OK -> if (on == RailEntry.TV) copy(rail = null) else copy(inside = on)
        Key.L, Key.B -> copy(isQuitAsked = true)
        Key.P, Key.M -> this
    }

    private fun Screen.press(key: Key): Screen = if (inside != null || isQuitAsked) {
        this
    } else if (rail != null) {
        inRail(rail, key)
    } else if (list == null) {
        val context = if (live.bannerVisible) RemoteContext.LIVE_OVERLAY else RemoteContext.LIVE
        val action = checkNotNull(mapping.actionFor(context, key.code, Gesture.SHORT))
        val step = stepLive(SampleChannels.groups(ranking), live, action)
        val opened = openChannelList(step.state.channel, ranking).copy(group = step.state.group)
        // Back opens the list on the column of the groups, Left on the channel.
        val list = when {
            !step.opensList -> null
            action == RemoteAction.HIDE_OVERLAY_OR_CHANNEL_LIST -> opened.intoTheColumn(SampleChannels.groups(ranking))
            else -> opened
        }
        copy(live = step.state, list = list, replayed = null)
    } else {
        val step = stepChannelList(SampleChannels.groups(list.ranking), list, key.inList, NOW, SampleChannels::programmes)
        when (val outcome = step.outcome) {
            null, is ChannelListOutcome.Remind, is ChannelListOutcome.Missing -> copy(list = step.state)
            ChannelListOutcome.Top -> copy(list = step.state, rail = RailEntry.TV)
            is ChannelListOutcome.Play -> Screen(openLive(outcome.channel, step.state.group), ranking = ranking)
            is ChannelListOutcome.Replay -> Screen(openLive(outcome.channel), replayed = outcome.programme.start, ranking = ranking)
        }
    }

    private fun Screen.press(keys: String): Screen = keys.split(' ').fold(this) { screen, key -> screen.press(Key.valueOf(key)) }

    @Test
    fun theReplayOfLe19HIsFourPressesAwayFromTheList() {
        val reached = { screen: Screen -> screen.live.channel == INFO_24 && screen.replayed == at(19) }
        assertTrue(reached(list.press("D R U OK")))
        assertEquals(4, fewestPresses(list, reached))
    }

    /** By Channel +, from the news to the sport after them. */
    @Test
    fun sportInTheListByThemeIsTwoPressesAwayFromLive() {
        val presses = fewestPresses(live.copy(live = openLive(INFO_24), ranking = ChannelRanking.THEME)) { screen ->
            val state = screen.list
            state != null && state.focus == ChannelListFocus.CHANNELS &&
                SampleChannels.groups(state.ranking).let { groups -> state.positionIn(groups)?.let { groups[it.group].key } } == "Tsport"
        }
        assertEquals(2, presses)
    }

    /** The last channel of a group is one Up from its first: the list goes round the group. */
    @Test
    fun kickSportIsFivePressesAwayFromLiveThroughTheList() {
        val reached = { screen: Screen -> screen.list == null && screen.live.channel == KICK_SPORT }
        assertTrue(reached(live.press("L P P U OK")))
        assertEquals(5, fewestPresses(live, reached))
    }

    /** Under a country and a theme, from country to country, then Channel + through the themes of the one reached. */
    @Test
    fun theSportOfAnotherCountryIsSixPressesAwayFromTheListByCountryAndTheme() {
        val start = Screen(list.live, openChannelList(HEXA, ChannelRanking.COUNTRY_THEME))
        val reached = { screen: Screen ->
            val state = screen.list
            state != null && state.focus == ChannelListFocus.CHANNELS &&
                SampleChannels.groups(state.ranking).let { groups -> state.positionIn(groups)?.let { groups[it.group].key } } == "DE/sport"
        }
        assertTrue(reached(start.press("L L D D P P")))
        assertEquals(6, fewestPresses(start, reached))
    }

    /** From the channel that plays, through its group, and its country folded where there is one, to the rail, then the question. */
    @Test
    fun backGoesFromTheChannelToTheRailThroughItsGroupThenAsksToLeave() {
        assertEquals(ChannelListFocus.GROUPS, list.press("B").list?.focus)
        assertEquals(RailEntry.TV, list.press("B B").rail)
        assertEquals("what plays is untouched", list.live, list.press("B B").live)
        assertTrue(list.press("B B B").isQuitAsked)
        val byTheme = Screen(list.live, openChannelList(HEXA, ChannelRanking.COUNTRY_THEME), ranking = ChannelRanking.COUNTRY_THEME)
        assertEquals(ChannelListFocus.COUNTRIES, byTheme.press("B B").list?.focus)
        assertEquals(RailEntry.TV, byTheme.press("B B B").rail)
        assertEquals("opened by Back, the list has the rail one Back away", RailEntry.TV, fullScreen.press("B B").rail)
        assertEquals("Left does as Back", list.press("B B B"), list.press("L L L"))
        assertEquals(list.press("B"), list.press("B B R"))
    }

    private val fullScreen = Screen(openLive(HEXA).copy(bannerVisible = false))

    private fun assertAway(presses: Int, start: Screen, keys: String, entry: RailEntry) {
        assertEquals(presses, keys.split(' ').size)
        assertEquals(entry, start.press(keys).inside)
        assertEquals("$entry", presses, fewestPresses(start) { it.inside == entry })
    }

    /** From the whole screen, its banner hidden: Back opens the list on the column, one more the rail on « TV », which the profile is above; Up goes round them. */
    @Test
    fun theEntriesOfTheRailAreAFewPressesAwayFromLive() {
        for (ranking in listOf(ChannelRanking.COUNTRY, ChannelRanking.COUNTRY_THEME)) {
            val start = fullScreen.copy(ranking = ranking)
            assertAway(5, start, "B B U U OK", RailEntry.SETTINGS)
            assertAway(4, start, "B B D OK", RailEntry.MOVIES)
            assertAway(4, start, "B B U OK", RailEntry.PROFILE)
            assertAway(6, start, "B B D D D OK", RailEntry.SEARCH)
        }
    }

    @Test
    fun settingsAreFivePressesAwayFromTheList() = assertAway(5, list, "L L U U OK", RailEntry.SETTINGS)

    /** From the channel to its theme, the country open: one more folds it. */
    @Test
    fun settingsAreSixPressesAwayFromTheListByCountryAndTheme() =
        assertAway(6, Screen(list.live, openChannelList(HEXA, ChannelRanking.COUNTRY_THEME), ranking = ChannelRanking.COUNTRY_THEME), "L L L U U OK", RailEntry.SETTINGS)

    /** Breadth-first search; null when nothing more is reached. */
    private fun fewestPresses(start: Screen, matches: (Screen) -> Boolean): Int? {
        val seen = hashSetOf(start)
        var frontier = listOf(start)
        var presses = 0
        while (frontier.isNotEmpty()) {
            if (frontier.any(matches)) return presses
            frontier = frontier.flatMap { screen -> Key.entries.map { screen.press(it) }.filter(seen::add) }
            presses++
        }
        return null
    }
}
