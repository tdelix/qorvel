package io.github.zimbrel.qorvel.tv.guide

import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.tv.channels.ChannelGroup
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus
import io.github.zimbrel.qorvel.tv.channels.ChannelListOutcome
import io.github.zimbrel.qorvel.tv.channels.ChannelListState
import io.github.zimbrel.qorvel.tv.channels.positionIn
import io.github.zimbrel.qorvel.tv.channels.stepChannelList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The fewest presses from one group of the guide to another, by country and theme, on a list of 10,000 channels: the column of the groups
 * against the grid of the whole list, which went from group to group by Channel + alone.
 */
class GuideJourneysTest {

    /** 60 countries, 11 themes each, France first and Italy sixth: the channels are numbers. */
    private val groups: List<ChannelGroup<Int>> = run {
        val countries = listOf("FR", "BE", "CH", "LU", "CA", "IT") + List(54) { "C$it" }
        val perGroup = SIZE / (countries.size * THEMES.size)
        var next = 0
        countries.flatMap { country ->
            THEMES.map { theme -> ChannelGroup("$country/$theme", List(perGroup) { next++ }, country = Country(country)) }
        }
    }

    /** The grid, on what is on: Left there leaves it, as on a channel without replay, and Back from anywhere. Elsewhere the remote is in the column. */
    private fun ChannelListState<Int>.press(key: GuideKey): ChannelListState<Int> {
        val isInGrid = focus == ChannelListFocus.CHANNELS
        val inColumn = when {
            !isInGrid -> columnKeyOf(key)
            key == GuideKey.LEFT || key == GuideKey.BACK -> GuideExit.COLUMN.columnKey
            key == GuideKey.NEXT_GROUP -> GuideExit.NEXT_GROUP.columnKey
            key == GuideKey.PREVIOUS_GROUP -> GuideExit.PREVIOUS_GROUP.columnKey
            // In the grid of its group: the group stays.
            else -> return this
        }
        return stepChannelList(groups, this, inColumn, 0, { null }).state
    }

    private fun ChannelListState<Int>.isInGridOf(key: String) =
        focus == ChannelListFocus.CHANNELS && positionIn(groups)?.let { groups[it.group].key } == key

    @Test
    fun theSportOfItalyIsAFewPressesAwayFromFrance() {
        val start = ChannelListState(ChannelRanking.COUNTRY_THEME, ChannelListFocus.CHANNELS, 0, "FR/gen")
        val target = "IT/sport"
        val before = groups.indexOfFirst { it.key == target } - groups.indexOfFirst { it.key == "FR/gen" }
        // Into the column, to the countries, down to Italy, then Channel + through its themes.
        val path = "LEFT LEFT DOWN DOWN DOWN DOWN DOWN NEXT_GROUP NEXT_GROUP".split(' ').map(GuideKey::valueOf)
        assertTrue(path.fold(start) { state, key -> state.press(key) }.isInGridOf(target))
        val presses = fewestPresses(start) { it.isInGridOf(target) }
        println("France to the sport of Italy: $presses presses, $before by Channel + through the whole grid")
        assertEquals(path.size, presses)
        assertTrue("$presses < $before", presses!! < before)
    }

    /** From wherever the time went in the grid, two presses reach the countries, and the next one what is above the guide. */
    @Test
    fun backGoesFromTheGridToItsThemeThenToItsCountryThenOut() {
        val start = ChannelListState(ChannelRanking.COUNTRY_THEME, ChannelListFocus.CHANNELS, 0, "FR/gen")
        val theme = start.press(GuideKey.BACK)
        assertEquals(ChannelListFocus.GROUPS to "FR/gen", theme.focus to theme.group)
        val country = theme.press(GuideKey.BACK)
        assertEquals(ChannelListFocus.COUNTRIES to "FR/gen", country.focus to country.group)
        for (key in listOf(GuideKey.BACK, GuideKey.LEFT)) assertEquals("$key", ChannelListOutcome.Top, stepChannelList(groups, country, columnKeyOf(key), 0, { null }).outcome)
    }

    /** Breadth-first search; null when nothing more is reached. */
    private fun fewestPresses(start: ChannelListState<Int>, matches: (ChannelListState<Int>) -> Boolean): Int? {
        val seen = hashSetOf(start)
        var frontier = listOf(start)
        var presses = 0
        while (frontier.isNotEmpty()) {
            if (frontier.any(matches)) return presses
            frontier = frontier.flatMap { state -> GuideKey.entries.map { state.press(it) }.filter(seen::add) }
            presses++
        }
        return null
    }

    private companion object {
        const val SIZE = 10_000
        val THEMES = listOf("gen", "news", "sport", "kids", "film", "doc", "music", "series", "fun", "life", "other")
    }
}
