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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The fewest presses of common journeys, on the live screen and its list: a change of the navigation must not add any. */
class ChannelListJourneysTest {

    /**
     * The live screen, the list above it when open in [ranking], and the programme replayed, if any; [inSettings] once the settings are
     * opened.
     */
    private data class Screen(
        val live: LiveState<Int>,
        val list: ChannelListState<Int>? = null,
        val replayed: Long? = null,
        val ranking: ChannelRanking = ChannelRanking.COUNTRY,
        val inSettings: Boolean = false,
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

    private fun Screen.press(key: Key): Screen = if (list == null) {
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
        // In the app, the list always shows its way to the settings.
        val step = stepChannelList(SampleChannels.groups(list.ranking), list, key.inList, NOW, SampleChannels::programmes, hasSettings = true)
        when (val outcome = step.outcome) {
            // The search and the profiles are other screens, not some of these journeys.
            null, ChannelListOutcome.Search, ChannelListOutcome.Profiles, is ChannelListOutcome.Remind -> copy(list = step.state)
            ChannelListOutcome.Settings -> copy(list = null, inSettings = true)
            ChannelListOutcome.Top -> copy(list = null)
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

    /** The ranking selector is two Lefts from a group, the settings being one: one press more than when it was the first. */
    @Test
    fun sportInTheListByThemeIsSevenPressesAwayFromLive() {
        val presses = fewestPresses(live) { screen ->
            val state = screen.list
            state != null && state.ranking == ChannelRanking.THEME && state.focus == ChannelListFocus.CHANNELS &&
                SampleChannels.groups(state.ranking).let { groups -> state.positionIn(groups)?.let { groups[it.group].key } } == "Tsport"
        }
        assertEquals(7, presses)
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

    /** From the channel that plays, through its group, and its country folded where there is one, to what plays, untouched. */
    @Test
    fun backGoesFromTheChannelToTheWholeScreenThroughItsGroup() {
        assertEquals(ChannelListFocus.GROUPS, list.press("B").list?.focus)
        assertEquals(Screen(list.live), list.press("B B"))
        val byTheme = Screen(list.live, openChannelList(HEXA, ChannelRanking.COUNTRY_THEME), ranking = ChannelRanking.COUNTRY_THEME)
        assertEquals(ChannelListFocus.COUNTRIES, byTheme.press("B B").list?.focus)
        assertEquals(byTheme.copy(list = null), byTheme.press("B B B"))
        assertEquals("opened by Back, the list is left by the next one", fullScreen, fullScreen.press("B B"))
    }

    private val fullScreen = Screen(openLive(HEXA).copy(bannerVisible = false))

    /** From the whole screen, its banner hidden: Back opens the list on the column, the settings are one Left from there, then OK. */
    @Test
    fun settingsAreThreePressesAwayFromLive() {
        for (ranking in listOf(ChannelRanking.COUNTRY, ChannelRanking.COUNTRY_THEME)) {
            val start = fullScreen.copy(ranking = ranking)
            assertTrue(ranking.name, start.press("B L OK").inSettings)
            assertEquals(ranking.name, 3, fewestPresses(start) { it.inSettings })
        }
    }

    @Test
    fun settingsAreThreePressesAwayFromTheList() {
        assertTrue(list.press("L L OK").inSettings)
        assertEquals(3, fewestPresses(list) { it.inSettings })
    }

    /** Left from the channel reaches its theme, the country open: one more Left folds it, as before. */
    @Test
    fun settingsAreFourPressesAwayFromTheListByCountryAndTheme() {
        val start = Screen(list.live, openChannelList(HEXA, ChannelRanking.COUNTRY_THEME), ranking = ChannelRanking.COUNTRY_THEME)
        assertTrue(start.press("L L L OK").inSettings)
        assertEquals(4, fewestPresses(start) { it.inSettings })
    }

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
