package io.github.zimbrel.qorvel.tv.guide

import io.github.zimbrel.qorvel.tv.guide.GuideKey.DOWN
import io.github.zimbrel.qorvel.tv.guide.GuideKey.LEFT
import io.github.zimbrel.qorvel.tv.guide.GuideKey.RIGHT
import io.github.zimbrel.qorvel.tv.guide.GuideKey.UP
import io.github.zimbrel.qorvel.tv.guide.SampleGuide.NOW
import io.github.zimbrel.qorvel.tv.guide.SampleGuide.at
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The grid goes back into the past that can be replayed and on past the end of the evening: its window
 * follows the cursor both ways.
 */
class GuidePastAndWindowTest {

    private val rows = SampleGuide.rows

    private fun GuideState.press(vararg keys: GuideKey, on: List<GuideRow> = rows) =
        keys.fold(this) { state, key -> stepGuide(on, state, key, NOW) }

    private fun GuideState.start(on: List<GuideRow> = rows) = selectedIn(on, NOW)?.start

    /** Hourly programmes from 08:00 to 08:00 the next day. */
    private fun hourly(replayFrom: Long?) =
        GuideRow("BE", (8 until 32).map { GuideProgramme(at(it), at(it + 1)) }, replayFrom)

    @Test
    fun leftGoesBackIntoTheReplayablePast() {
        val past = openGuide(NOW).press(LEFT)
        assertEquals(at(18, 30), past.start())
        assertEquals(at(18), past.press(LEFT).start())
        assertEquals(at(20), past.press(RIGHT).start())
    }

    @Test
    fun leftStaysPutOnAChannelWithoutReplay() {
        val state = openGuide(NOW).copy(row = 3)
        assertEquals(state, state.press(LEFT))
    }

    @Test
    fun leftStopsAtTheReplayDepth() {
        val grid = listOf(hourly(replayFrom = at(18, 30)))
        val state = openGuide(NOW).press(LEFT, on = grid)
        assertEquals(at(19), state.start(grid))
        assertEquals(state, state.press(LEFT, on = grid)) // 18:00 began before the depth
    }

    @Test
    fun returningToTheProgrammeOnAirGoesBackToLive() {
        assertEquals(null, openGuide(NOW).press(LEFT, RIGHT).time)
    }

    @Test
    fun rowsKeepThePastTimeWhereTheyCanReplayIt() {
        val grid = listOf(hourly(at(8)), hourly(null), hourly(at(18)), hourly(at(8)))
        val state = openGuide(NOW).press(LEFT, LEFT, LEFT, LEFT, on = grid)
        assertEquals(at(16), state.start(grid))
        val starts = generateSequence(state) { it.press(DOWN, on = grid) }.take(4).map { it.start(grid) }.toList()
        // No catch-up, then one too short for 16:00: the programme on air; then 16:00 again.
        assertEquals(listOf(at(16), at(20), at(20), at(16)), starts)
    }

    @Test
    fun theWindowFollowsTheCursorPastTheEndOfTheEvening() {
        val grid = listOf(hourly(null))
        val state = openGuide(NOW).press(*Array(6) { RIGHT }, on = grid)
        assertTrue(state.start(grid)!! > SampleGuide.EVENING_END)
        assertEquals(at(26), state.start(grid))
        assertEquals(at(24, 30) until at(27), state.windowIn(grid, NOW))
    }

    @Test
    fun theWindowFollowsTheCursorIntoThePast() {
        val grid = listOf(hourly(at(8)))
        val state = openGuide(NOW).press(*Array(5) { LEFT }, on = grid)
        assertEquals(at(15), state.start(grid))
        assertEquals(at(15) until at(17, 30), state.windowIn(grid, NOW))
    }

    @Test
    fun theWindowStartsOnAHalfHourAndHoldsTheCursor() {
        var state = openGuide(NOW)
        assertEquals(at(20) until at(22, 30), state.windowIn(rows, NOW))
        for (key in listOf(RIGHT, DOWN, RIGHT, RIGHT, LEFT, LEFT, LEFT, LEFT, UP, LEFT, DOWN, DOWN, DOWN, RIGHT, RIGHT)) {
            state = state.press(key)
            val window = state.windowIn(rows, NOW)
            assertEquals(0L, window.first % at(0, 30))
            // Where the row cannot go back to the kept time, the cursor is at now.
            val cursor = state.time?.takeIf { it >= NOW || rows[state.row].replayFrom != null } ?: NOW
            assertTrue("$key", cursor in window)
            val programme = state.selectedIn(rows, NOW)!!
            assertTrue("$key", programme.start <= window.last && programme.end > window.first)
        }
    }

    @Test
    fun changingRowsAtAnAllowedTimeLeavesTheWindowAlone() {
        val grid = listOf(hourly(at(8)), hourly(at(8)), hourly(at(8)))
        val state = openGuide(NOW).press(LEFT, LEFT, LEFT, on = grid)
        val window = state.windowIn(grid, NOW)
        assertEquals(window, state.press(DOWN, on = grid).windowIn(grid, NOW))
        assertEquals(window, state.press(DOWN, DOWN, UP, on = grid).windowIn(grid, NOW))
    }

    @Test
    fun fallingBackToLiveSlidesTheWindowJustEnoughToShowNow() {
        val grid = listOf(hourly(at(8)), hourly(null))
        // From the afternoon: 20:41 and the half hour after it come in by the right edge.
        val far = openGuide(NOW).press(LEFT, LEFT, LEFT, LEFT, LEFT, DOWN, on = grid)
        assertEquals(at(19) until at(21, 30), far.windowIn(grid, NOW))
        // From 19:00 the window already shows now.
        val near = openGuide(NOW).press(LEFT, on = grid)
        assertEquals(near.windowIn(grid, NOW), near.press(DOWN, on = grid).windowIn(grid, NOW))
    }
}
