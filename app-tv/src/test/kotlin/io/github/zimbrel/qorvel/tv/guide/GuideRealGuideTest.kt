package io.github.zimbrel.qorvel.tv.guide

import io.github.zimbrel.qorvel.tv.guide.GuideKey.DOWN
import io.github.zimbrel.qorvel.tv.guide.GuideKey.LEFT
import io.github.zimbrel.qorvel.tv.guide.GuideKey.NEXT_GROUP
import io.github.zimbrel.qorvel.tv.guide.GuideKey.OK
import io.github.zimbrel.qorvel.tv.guide.GuideKey.RIGHT
import io.github.zimbrel.qorvel.tv.guide.SampleGuide.NOW
import io.github.zimbrel.qorvel.tv.guide.SampleGuide.at
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the tidy evening of [SampleGuide] never shows: channels without a guide, gaps, overlaps, a running clock. */
class GuideRealGuideTest {

    private fun row(vararg programmes: GuideProgramme, replayFrom: Long? = null) =
        GuideRow("BE", programmes.toList(), replayFrom)

    private val evening = row(GuideProgramme(at(20), at(21)), GuideProgramme(at(21), at(22)), GuideProgramme(at(22), at(23)))

    private fun GuideState.press(vararg keys: GuideKey, on: List<GuideRow>, now: Long = NOW) =
        keys.fold(this) { state, key -> stepGuide(on, state, key, now) }

    @Test
    fun aChannelWithoutAGuideIsCrossedAndHasNoSheet() {
        val grid = listOf(evening, row(), evening)
        val empty = openGuide(NOW).press(RIGHT, DOWN, on = grid)
        assertEquals(1, empty.row)
        assertNull(empty.selectedIn(grid, NOW))
        for (key in listOf(OK, LEFT, RIGHT)) assertEquals(empty, empty.press(key, on = grid))
        assertEquals(at(21), empty.press(DOWN, on = grid).selectedIn(grid, NOW)?.start)
    }

    @Test
    fun aGapSelectsTheNextProgramme() {
        val gap = row(GuideProgramme(at(18), at(19)), GuideProgramme(at(21), at(22)), GuideProgramme(at(22), at(23)))
        val grid = listOf(gap)
        val state = openGuide(NOW)
        assertEquals(at(21), state.selectedIn(grid, NOW)?.start)
        assertEquals(at(22), state.press(RIGHT, on = grid).selectedIn(grid, NOW)?.start)
    }

    @Test
    fun overlappingProgrammesAreAllReachedBothWays() {
        val overlap = row(
            GuideProgramme(at(19), at(20)),
            GuideProgramme(at(20), at(22)),
            GuideProgramme(at(20, 30), at(21, 30)),
            GuideProgramme(at(21), at(23)),
            replayFrom = at(18),
        )
        val grid = listOf(overlap)
        fun walk(from: GuideState, key: GuideKey, n: Int) =
            generateSequence(from) { it.press(key, on = grid) }.take(n).map { it.selectedIn(grid, NOW)?.start }.toList()

        val first = openGuide(NOW).press(LEFT, LEFT, LEFT, on = grid)
        val last = first.press(RIGHT, RIGHT, RIGHT, on = grid)
        val starts = listOf(at(19), at(20), at(20, 30), at(21))
        assertEquals(starts, walk(first, RIGHT, 4))
        assertEquals(starts.reversed(), walk(last, LEFT, 4))
    }

    @Test
    fun aFinishedProgrammeInsideTheOneOnAirDoesNotBlockTheWay() {
        val grid = listOf(row(GuideProgramme(at(20), at(22)), GuideProgramme(at(20, 10), at(20, 30)), GuideProgramme(at(22), at(23))))
        val next = openGuide(NOW).press(RIGHT, on = grid)
        assertEquals(at(22), next.selectedIn(grid, NOW)?.start)
        assertEquals(at(20), next.press(LEFT, on = grid).selectedIn(grid, NOW)?.start)
    }

    @Test
    fun withoutAKeyTheLiveSelectionAndTheWindowFollowTheClock() {
        val day = row(*Array(12) { GuideProgramme(at(18 + it), at(19 + it)) }, replayFrom = at(0))
        val grid = listOf(day)
        val later = at(25, 10)
        for (state in listOf(openGuide(NOW), openGuide(NOW).press(RIGHT, LEFT, on = grid))) {
            assertEquals(at(25), state.selectedIn(grid, later)?.start)
            assertTrue(later in state.windowIn(grid, later))
        }
    }

    @Test
    fun anOpenSheetStaysOnItsProgramme() {
        val grid = listOf(evening)
        val open = openGuide(NOW).press(OK, on = grid)
        assertEquals(at(20), open.selectedIn(grid, at(21, 5))?.start)
        val closed = open.press(OK, on = grid, now = at(21, 5))
        assertFalse(closed.sheetOpen)
        assertEquals(at(21), closed.selectedIn(grid, at(21, 5))?.start)
    }

    @Test
    fun aChosenProgrammeThatEndsWithoutReplayGivesWayToTheOneOnAir() {
        val grid = listOf(evening)
        val state = openGuide(NOW).press(RIGHT, on = grid)
        assertEquals(at(21), state.selectedIn(grid, at(21, 59))?.start)
        assertEquals(at(22), state.selectedIn(grid, at(22, 5))?.start)
    }

    @Test
    fun noKeyFailsOnAnEmptyList() {
        val state = openGuide(NOW)
        for (key in GuideKey.entries) assertEquals(state, state.press(key, on = emptyList()))
        assertNull(state.selectedIn(emptyList(), NOW))
        assertEquals(at(20) until at(22, 30), state.windowIn(emptyList(), NOW))
    }

    @Test
    fun aShortenedListBringsTheCursorBackToItsLastRow() {
        val grid = listOf(evening, evening)
        val state = openGuide(NOW).copy(row = 9)
        assertEquals(at(20), state.selectedIn(grid, NOW)?.start)
        assertEquals(1, state.press(NEXT_GROUP, on = grid).row)
        assertEquals(1, state.press(OK, on = grid).row)
    }
}
