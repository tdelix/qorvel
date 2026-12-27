package io.github.zimbrel.qorvel.tv.groups

import io.github.zimbrel.qorvel.core.model.GroupMode
import io.github.zimbrel.qorvel.core.model.GroupMode.COUNTRY
import io.github.zimbrel.qorvel.core.model.GroupMode.GLOBAL
import io.github.zimbrel.qorvel.core.model.GroupMode.PROVIDER
import io.github.zimbrel.qorvel.tv.groups.GroupsFocus.ENTRIES
import io.github.zimbrel.qorvel.tv.groups.GroupsFocus.GROUPS
import io.github.zimbrel.qorvel.tv.groups.GroupsFocus.MODE
import io.github.zimbrel.qorvel.tv.groups.GroupsKey.BACK
import io.github.zimbrel.qorvel.tv.groups.GroupsKey.DOWN
import io.github.zimbrel.qorvel.tv.groups.GroupsKey.LEFT
import io.github.zimbrel.qorvel.tv.groups.GroupsKey.OK
import io.github.zimbrel.qorvel.tv.groups.GroupsKey.RIGHT
import io.github.zimbrel.qorvel.tv.groups.GroupsKey.UP
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The transitions of the groups, on the channels of [SampleGroups]. */
class GroupsReducerTest {

    /** What the viewer sees selected: the entry only in its own column. */
    private data class Seen(val mode: GroupMode, val focus: GroupsFocus, val group: String?, val entry: String? = null)

    private fun step(state: GroupsState<String>, key: GroupsKey) = stepGroups(SampleGroups.groups(state.mode), state, key)

    private fun GroupsState<String>.press(vararg keys: GroupsKey) = keys.fold(this) { state, key ->
        step(state, key).also { assertFalse("$key", it.closes) }.state
    }

    private fun GroupsState<String>.seen(): Seen {
        val groups = SampleGroups.groups(mode)
        val position = positionIn(groups)
        val group = position.group?.let { groups[it] }
        return Seen(mode, position.focus, group?.key, position.entry?.let { group?.entries?.get(it) })
    }

    private fun opened(mode: GroupMode = COUNTRY) = openGroups<String>(mode)

    @Test
    fun opensOnTheFirstGroupOfTheModeGiven() {
        assertEquals(Seen(COUNTRY, GROUPS, "BE"), opened().seen())
        assertEquals(Seen(GLOBAL, GROUPS, "gen"), opened(GLOBAL).seen())
        assertEquals(Seen(PROVIDER, GROUPS, "BE/gen"), opened(PROVIDER).seen())
    }

    @Test
    fun theColumnOfGroupsDoesNotWrapAround() {
        assertEquals(Seen(COUNTRY, GROUPS, "FR"), opened().press(DOWN).seen())
        assertEquals(Seen(COUNTRY, GROUPS, "BE"), opened().press(DOWN, UP).seen())
        val last = opened().press(DOWN, DOWN, DOWN, DOWN)
        assertEquals(Seen(COUNTRY, GROUPS, "ES"), last.seen())
        assertEquals(last.seen(), last.press(DOWN).seen())
        assertEquals(last.seen(), last.press(LEFT).seen())
    }

    @Test
    fun theSelectorTopsTheGroupsAndStopsAtBothModes() {
        val selector = opened().press(DOWN, UP, UP)
        assertEquals(Seen(COUNTRY, MODE, "BE"), selector.seen())
        assertEquals(selector.seen(), selector.press(UP).seen())
        assertEquals(Seen(GLOBAL, MODE, "gen"), selector.press(RIGHT).seen())
        assertEquals(Seen(GLOBAL, MODE, "gen"), selector.press(RIGHT, RIGHT).seen())
        assertEquals(Seen(PROVIDER, MODE, "BE/gen"), selector.press(LEFT).seen())
        assertEquals(Seen(PROVIDER, MODE, "BE/gen"), selector.press(LEFT, LEFT).seen())
        for (key in listOf(DOWN, OK)) assertEquals(Seen(GLOBAL, GROUPS, "gen"), selector.press(RIGHT, key).seen())
    }

    @Test
    fun theEntriesOpenOnTheFirstOneAndStopAtBothEnds() {
        for (key in listOf(RIGHT, OK)) assertEquals(Seen(COUNTRY, ENTRIES, "FR", "gen"), opened().press(DOWN, key).seen())
        val entries = opened().press(DOWN, RIGHT)
        assertEquals(entries.seen(), entries.press(UP).seen())
        assertEquals(Seen(COUNTRY, ENTRIES, "FR", "info"), entries.press(DOWN).seen())
        val last = entries.press(DOWN, DOWN, DOWN, DOWN)
        assertEquals(Seen(COUNTRY, ENTRIES, "FR", "doc"), last.seen())
        for (key in listOf(DOWN, RIGHT, OK)) assertEquals("$key", last.seen(), last.press(key).seen())
    }

    @Test
    fun leftAndBackLeaveTheEntriesForTheirGroupAndForgetTheChoice() {
        val entries = opened().press(DOWN, RIGHT, DOWN)
        for (key in listOf(LEFT, BACK)) {
            assertEquals(Seen(COUNTRY, GROUPS, "FR"), entries.press(key).seen())
            assertEquals(Seen(COUNTRY, ENTRIES, "FR", "gen"), entries.press(key, RIGHT).seen())
        }
    }

    @Test
    fun backClosesTheScreenFromTheSelectorAndFromTheGroups() {
        for (state in listOf(opened(), opened().press(DOWN), opened().press(UP))) {
            val step = step(state, BACK)
            assertTrue(step.closes)
            assertEquals(state.seen(), step.state.seen())
        }
    }

    @Test
    fun sportOfAllCountriesIsSixPressesAway() {
        val reached = { state: GroupsState<String> -> state.seen().run { mode == GLOBAL && focus == ENTRIES && group == "sport" } }
        assertTrue(reached(opened().press(UP, RIGHT, DOWN, DOWN, DOWN, RIGHT)))
        assertEquals(6, fewestPresses(opened(), reached))
    }

    /**
     * step-groups-trace.txt: 4,000 keys drawn at random and where each must lead. Each line: key, mode (0 provider,
     * 1 country, 2 global), column (-1 selector, 0 groups, 1 entries), group key, entry (- out of their column),
     * outcome (-, close). A key that closes the screen leaves the state as it was, and the keys go on from it.
     */
    @Test
    fun followsTheRecordedKeysStepByStep() {
        val keys = mapOf("U" to UP, "D" to DOWN, "L" to LEFT, "R" to RIGHT, "OK" to OK, "B" to BACK)
        val focuses = mapOf("-1" to MODE, "0" to GROUPS, "1" to ENTRIES)
        val trace = checkNotNull(javaClass.getResource("/groups/step-groups-trace.txt")).readText().trim().lines()
        assertEquals(4000, trace.size)
        val visited = hashSetOf<Pair<GroupMode, GroupsFocus>>()
        var state = opened()
        trace.forEachIndexed { index, line ->
            val (key, mode, focus, group, entry) = line.split(' ')
            val result = step(state, keys.getValue(key))
            state = result.state
            val expected = Seen(GroupMode.entries[mode.toInt()], focuses.getValue(focus), group, entry.takeUnless { it == "-" })
            assertEquals("step ${index + 1}: $line", expected, state.seen())
            assertEquals("step ${index + 1}: $line", line.endsWith(" close"), result.closes)
            visited += state.mode to state.focus
        }
        assertEquals("every column in every mode", GroupMode.entries.size * GroupsFocus.entries.size, visited.size)
    }

    /** Breadth-first search; null when nothing more is reached. */
    private fun fewestPresses(start: GroupsState<String>, matches: (GroupsState<String>) -> Boolean): Int? {
        val seen = hashSetOf(start)
        var frontier = listOf(start)
        var presses = 0
        while (frontier.isNotEmpty()) {
            if (frontier.any(matches)) return presses
            frontier = frontier.flatMap { state -> GroupsKey.entries.map { step(state, it).state }.filter(seen::add) }
            presses++
        }
        return null
    }
}
