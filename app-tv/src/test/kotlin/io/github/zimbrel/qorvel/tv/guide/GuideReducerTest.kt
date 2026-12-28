package io.github.zimbrel.qorvel.tv.guide

import io.github.zimbrel.qorvel.tv.channels.InsetShows
import io.github.zimbrel.qorvel.tv.channels.ProgrammeKind
import io.github.zimbrel.qorvel.tv.guide.GuideKey.BACK
import io.github.zimbrel.qorvel.tv.guide.GuideKey.DOWN
import io.github.zimbrel.qorvel.tv.guide.GuideKey.LEFT
import io.github.zimbrel.qorvel.tv.guide.GuideKey.NEXT_GROUP
import io.github.zimbrel.qorvel.tv.guide.GuideKey.OK
import io.github.zimbrel.qorvel.tv.guide.GuideKey.PREVIOUS_GROUP
import io.github.zimbrel.qorvel.tv.guide.GuideKey.RIGHT
import io.github.zimbrel.qorvel.tv.guide.GuideKey.UP
import io.github.zimbrel.qorvel.tv.guide.SampleGuide.NOW
import io.github.zimbrel.qorvel.tv.guide.SampleGuide.at
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The transitions of the guide, and the fewest presses of common journeys, on the evening of [SampleGuide]. */
class GuideReducerTest {

    private val rows = SampleGuide.rows
    private val noReplay = SampleGuide.rowsWithoutReplay

    private fun GuideState.press(vararg keys: GuideKey, on: List<GuideRow> = rows) =
        keys.fold(this) { state, key -> stepGuide(on, state, key, NOW) }

    private fun GuideState.start(on: List<GuideRow> = rows) = selectedIn(on, NOW)?.start

    @Test
    fun opensOnTheFirstRowAtTheProgrammeOnAir() {
        val state = openGuide(NOW)
        assertEquals(0, state.row)
        assertEquals(at(20), state.start())
        assertFalse(state.sheetOpen)
    }

    /** Some clocks are a quarter of an hour away from the others: the window starts on a half hour of the clock of the device. */
    @Test
    fun theWindowStartsOnAHalfHourOfTheClockOfTheDevice() {
        fun opened(zone: String): GuideState {
            val before = TimeZone.getDefault()
            TimeZone.setDefault(TimeZone.getTimeZone(zone))
            try {
                val opened = openGuide(NOW)
                assertEquals(zone, opened.windowStart, opened.windowIn(rows, NOW).first)
                val later = jumpDay(rows, opened, forward = true, NOW) { time, days -> time + days * 24 * 60 * 60_000L }
                assertEquals(zone, opened.windowStart + 24 * 60 * 60_000L, later.windowStart)
                return opened
            } finally {
                TimeZone.setDefault(before)
            }
        }
        // As in Nepal, whose clock was another one in the year of these times.
        assertEquals("the night, 02:26 there", at(19, 45), opened("GMT+05:45").windowStart)
        listOf("UTC", "Europe/Brussels", "Asia/Kolkata").forEach { assertEquals(it, at(20), opened(it).windowStart) }
    }

    /** Another day is the one after or before today, though the window starts before midnight. */
    @Test
    fun justAfterMidnightTheNextDayIsTomorrow() {
        val midnight = at(24)
        val programmes = List(96) { GuideProgramme(at(it), at(it + 1)) }
        val on = listOf(GuideRow("BE", programmes, replayFrom = 0))
        val now = midnight + 5 * 60_000L
        fun jumped(forward: Boolean) = settleGuide(on, jumpDay(on, openGuide(now), forward, now) { time, days -> time + days * 24 * 60 * 60_000L }, now).selectedIn(on, now)?.start
        assertEquals(at(48), jumped(forward = true))
        assertEquals(at(0), jumped(forward = false))
    }

    @Test
    fun rowsDoNotWrapAround() {
        val top = openGuide(NOW)
        assertEquals(top, top.press(UP))
        val bottom = top.press(*Array(rows.size - 1) { DOWN })
        assertEquals(rows.lastIndex, bottom.row)
        assertEquals(bottom, bottom.press(DOWN))
    }

    @Test
    fun changingRowsKeepsTheCursorTime() {
        val state = openGuide(NOW).press(RIGHT)
        assertEquals(at(22), state.start())
        val below = state.press(DOWN)
        assertEquals(at(21, 30), below.start()) // 21:30 – 23:00 is on at 22:00 on Bruxelles Info
        assertEquals(at(22), below.press(UP).start())
    }

    @Test
    fun rightStopsAtTheLastKnownProgrammeAndKeepsTheTime() {
        val last = openGuide(NOW).press(RIGHT, RIGHT, RIGHT)
        assertEquals(at(23, 45), last.start())
        assertEquals(last, last.press(RIGHT))

        // 23:15 carried from Arena 1 to the last programme of Info 24 (23:00) stays 23:15.
        val late = GuideState(row = SampleGuide.INFO_24, windowStart = at(21), time = at(23, 15))
        assertEquals(at(23), late.start())
        assertEquals(at(23, 15), late.press(RIGHT).time)
    }

    @Test
    fun withoutReplayLeftStopsAtTheProgrammeOnAir() {
        val state = openGuide(NOW).press(RIGHT, LEFT, on = noReplay)
        assertEquals(at(20), state.start(noReplay))
        assertEquals(state, state.press(LEFT, on = noReplay))
    }

    @Test
    fun channelPlusJumpsToTheNextCountryAndStopsAtTheLast() {
        var state = openGuide(NOW).press(DOWN)
        val visited = List(5) { state = state.press(NEXT_GROUP); state.row }
        assertEquals(listOf(5, 10, 14, 17, 17), visited)
    }

    @Test
    fun channelMinusGoesToTheTopOfTheCountryThenToThePreviousOne() {
        var state = openGuide(NOW).press(NEXT_GROUP, NEXT_GROUP, DOWN)
        val visited = List(4) { state = state.press(PREVIOUS_GROUP); state.row }
        assertEquals(listOf(10, 5, 0, 0), visited)
    }

    @Test
    fun aCountryJumpKeepsTheCursorTime() {
        val state = openGuide(NOW).press(RIGHT, NEXT_GROUP)
        assertEquals(5, state.row)
        assertEquals(at(21, 30), state.start())
    }

    @Test
    fun okOpensTheSheetAndOkBackOrLeftClosesIt() {
        val open = openGuide(NOW).press(OK)
        assertTrue(open.sheetOpen)
        for (key in GuideKey.entries - OK - BACK - LEFT) assertEquals(open, open.press(key))
        // Its first button is under the remote: Left goes up from it, as Back does.
        for (key in listOf(OK, BACK, LEFT)) {
            val closed = open.press(key)
            assertFalse(closed.sheetOpen)
            assertEquals(at(20), closed.start())
        }
    }

    @Test
    fun backWithoutASheetIsLeftToTheScreen() {
        val state = openGuide(NOW).press(RIGHT)
        assertEquals(state, state.press(BACK))
    }

    /**
     * step-guide-trace.txt: 2,000 keys drawn at random and where each must lead, on an evening that cannot be replayed.
     * Each line: key, row, start of the selected programme (minutes), sheet open (0 or 1). Right is left out where the
     * window would pass the end of the evening: GuidePastAndWindowTest covers it.
     */
    @Test
    fun followsTheRecordedKeysStepByStep() {
        val keys = mapOf(
            "U" to UP, "D" to DOWN, "L" to LEFT, "R" to RIGHT,
            "P" to NEXT_GROUP, "M" to PREVIOUS_GROUP, "OK" to OK, "B" to BACK,
        )
        val trace = checkNotNull(javaClass.getResource("/guide/step-guide-trace.txt")).readText().trim().lines()
        assertEquals(2000, trace.size)
        var state = openGuide(NOW)
        trace.forEachIndexed { step, line ->
            val (key, row, start, sheet) = line.split(' ')
            state = state.press(keys.getValue(key), on = noReplay)
            val expected = Triple(row.toInt(), at(0, start.toInt()), sheet == "1")
            assertEquals("step ${step + 1}: $line", expected, Triple(state.row, state.start(noReplay), state.sheetOpen))
        }
    }

    @Test
    fun theSheetOfLeGrandDebatIsFourPressesAway() {
        val path = shortestPath { it.row == SampleGuide.INFO_24 && it.start() == SampleGuide.GRAND_DEBAT }
        assertEquals(listOf(NEXT_GROUP, DOWN, RIGHT, OK).sorted(), path?.sorted())
    }

    @Test
    fun theSheetAtHalfPastTenOnAFarChannelIsSevenPressesAway() {
        val path = shortestPath { state ->
            val programme = state.selectedIn(rows, NOW)
            state.row == SampleGuide.NACHRICHTEN_7 && programme != null && at(22, 30) in programme.start until programme.end
        }
        assertEquals(7, path?.size)
    }

    @Test
    fun leftAndRightGoThroughTheButtonsOfTheSheetAlone() {
        fun GuideState.on(vararg keys: GuideKey) = keys.fold(this) { state, key -> stepGuide(rows, state, key, NOW, sheetButtons = 2) }
        val open = openGuide(NOW).press(RIGHT).on(OK)
        assertEquals(0, open.sheetButton)
        assertEquals(1, open.on(RIGHT).sheetButton)
        assertEquals("the last one stays", 1, open.on(RIGHT, RIGHT).sheetButton)
        val first = open.on(RIGHT, LEFT)
        assertEquals("the first one, the sheet still there", open, first)
        val closed = first.on(LEFT)
        assertFalse("then the sheet closes", closed.sheetOpen)
        assertEquals("on its programme", open.start(), closed.start())
        // Its last button went away under the remote, which is on the first one: Left closes it from there too.
        assertFalse(stepGuide(rows, open.on(RIGHT), LEFT, NOW, sheetButtons = 1).sheetOpen)
        assertEquals("its programme stays", open.start(), open.on(RIGHT).start())
        assertEquals("from the first again", 0, open.on(RIGHT, OK, OK).sheetButton)
    }

    /** Breadth-first search: the fewest presses that open the sheet of a match. */
    private fun shortestPath(matches: (GuideState) -> Boolean): List<GuideKey>? {
        val start = openGuide(NOW)
        val seen = hashSetOf(start)
        var frontier = listOf(start to emptyList<GuideKey>())
        while (frontier.isNotEmpty()) {
            frontier.firstOrNull { (state, _) -> state.sheetOpen && matches(state) }?.let { return it.second }
            frontier = frontier.flatMap { (state, path) ->
                GuideKey.entries.map { key -> state.press(key) to path + key }.filter { seen.add(it.first) }
            }
        }
        return null
    }

    /** The grid of one group: the lines of Belgium in the sample evening. */
    private val belgium = rows.take(5)

    @Test
    fun inTheGridOfAGroupUpAndDownGoRoundIt() {
        val top = openGuide(NOW).press(RIGHT, on = belgium)
        val last = stepGroupGrid(belgium, top, UP, NOW)
        assertEquals(4, last.row)
        assertEquals("the time stays", top.time, last.time)
        assertEquals(0, stepGroupGrid(belgium, last, DOWN, NOW).row)
        assertEquals("elsewhere as the grid of the whole list", top.press(DOWN, on = belgium), stepGroupGrid(belgium, top, DOWN, NOW))
        assertEquals("a line alone stays", top.copy(row = 0), stepGroupGrid(belgium.take(1), top, UP, NOW))
        val sheet = top.press(OK, on = belgium)
        assertEquals("an open sheet keeps its keys", sheet, stepGroupGrid(belgium, sheet, UP, NOW))
    }

    @Test
    fun leftLeavesTheGridOnlyWhereNothingIsLeftToReachOnTheLeft() {
        val now = openGuide(NOW)
        assertEquals("the past can be seen again", null, exitOf(belgium, now, LEFT, NOW))
        val oldest = generateSequence(now) { it.press(LEFT, on = belgium) }.zipWithNext().first { (a, b) -> a == b }.first
        assertEquals(GuideExit.COLUMN, exitOf(belgium, oldest, LEFT, NOW))
        assertEquals("without replay, what is on is the first", GuideExit.COLUMN, exitOf(noReplay, now, LEFT, NOW))
        assertEquals(null, exitOf(noReplay, now, RIGHT, NOW))
        assertEquals(null, exitOf(noReplay, now, UP, NOW))
    }

    @Test
    fun aLineNotReadYetADayStillReadAndAnOpenSheetKeepLeft() {
        val now = openGuide(NOW)
        val unread = noReplay.map { it.copy(programmes = emptyList(), isRead = false) }
        assertEquals(null, exitOf(unread, now, LEFT, NOW))
        assertEquals("read, without a guide", GuideExit.COLUMN, exitOf(unread.map { it.copy(isRead = true) }, now, LEFT, NOW))
        assertEquals(null, exitOf(noReplay, now.copy(isAwaited = true), LEFT, NOW))
        assertEquals(null, exitOf(noReplay, now.press(OK, on = noReplay), LEFT, NOW))
        assertEquals(null, exitOf(noReplay, now.press(OK, on = noReplay), NEXT_GROUP, NOW))
    }

    @Test
    fun channelPlusAndMinusLeadToTheNextAndThePreviousGroupAtTheSameTime() {
        val later = openGuide(NOW).press(DOWN, RIGHT)
        assertEquals(GuideExit.NEXT_GROUP, exitOf(rows, later, NEXT_GROUP, NOW))
        assertEquals(GuideExit.PREVIOUS_GROUP, exitOf(rows, later, PREVIOUS_GROUP, NOW))
        val there = later.inAnotherGroup()
        assertEquals(0, there.row)
        assertEquals(later.time, there.time)
        assertEquals(later.windowStart, there.windowStart)
        assertEquals("what was chosen on the former line", null, there.programmeStart)
    }

    /** OK without the sheet: what can be seen again from its beginning, anything else the live of its channel; the whole screen for what the window shows. */
    @Test
    fun okPutsInTheWindowWhatItDoesNotShowAndGivesTheWholeScreenToWhatItShows() {
        val live = InsetShows("a", null)
        val again = InsetShows("a", START)
        for (kind in listOf(ProgrammeKind.ON_AIR, ProgrammeKind.TO_COME, ProgrammeKind.OVER)) {
            assertEquals("$kind", GuideOk.Live(fullScreen = false), guideOk("a", kind, START, read = true, shown = null))
            assertEquals("$kind", GuideOk.Live(fullScreen = true), guideOk("a", kind, START, read = true, shown = live))
            assertEquals("$kind", GuideOk.Live(fullScreen = false), guideOk("a", kind, START, read = true, shown = again))
            assertEquals("another channel", GuideOk.Live(fullScreen = false), guideOk("b", kind, START, read = true, shown = live))
        }
        assertEquals(GuideOk.Again(fullScreen = false), guideOk("a", ProgrammeKind.REPLAYABLE, START, read = true, shown = live))
        assertEquals(GuideOk.Again(fullScreen = true), guideOk("a", ProgrammeKind.REPLAYABLE, START, read = true, shown = again))
        assertEquals("another programme", GuideOk.Again(fullScreen = false), guideOk("a", ProgrammeKind.REPLAYABLE, START + 1, read = true, shown = again))
        assertEquals("a channel without a guide", GuideOk.Live(fullScreen = false), guideOk("a", null, null, read = true, shown = null))
        assertEquals("while it is read", null, guideOk("a", null, null, read = false, shown = null))
    }

    private companion object {
        const val START = 1_000L
    }
}
