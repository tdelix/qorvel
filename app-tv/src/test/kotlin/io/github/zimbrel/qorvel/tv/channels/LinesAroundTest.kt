package io.github.zimbrel.qorvel.tv.channels

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which groups show around the selected one, in a column where some names take two lines. */
class LinesAroundTest {

    /** As before names had two lines: the guide shows the same groups as it did. */
    @Test
    fun linesOfOneHeightAreThoseOfAnyColumn() {
        for (count in 0..30) for (selected in 0..<count.coerceAtLeast(1)) assertEquals("$selected of $count", windowOf(count, selected, 10), linesAround(selected, count, room = 105f, usual = 10f) { 10f })
    }

    @Test
    fun whatAllFitsNeverMoves() {
        for (selected in 0..<7) assertEquals(0..6, linesAround(selected, 7, room = 100f, usual = 10f) { HEIGHTS[it % HEIGHTS.size] })
    }

    /** From one line to the next, those that stay move by what came or went before them, and the selected one stays about half-way. */
    @Test
    fun theSelectedLineIsWholeAndStaysInItsPlace() {
        val count = 40
        for (selected in 0..<count) {
            val shown = linesAround(selected, count, room = ROOM, usual = 10f, grows = 12f) { HEIGHTS[it % HEIGHTS.size] }
            val heights = shown.associateWith { HEIGHTS[it % HEIGHTS.size] }
            assertTrue("$selected in $shown", selected in shown)
            assertTrue("$shown takes ${heights.values.sum() + 12f}", heights.values.sum() + 12f <= ROOM)
            val above = heights.filterKeys { it < selected }.values.sum()
            if (shown.first > 0 && shown.last < count - 4) assertTrue("$selected is under $above", above in 30f..50f)
        }
        assertEquals("the end of the column", count - 1, linesAround(count - 1, count, ROOM, 10f) { HEIGHTS[it % HEIGHTS.size] }.last)
    }

    /** A name longer than two lines takes its room from the lines after it. */
    @Test
    fun aLineThatGrowsLeavesThoseBeforeIt() {
        val before = linesAround(20, 40, ROOM, 10f) { HEIGHTS[it % HEIGHTS.size] }
        val grown = linesAround(20, 40, ROOM, 10f, grows = 25f) { HEIGHTS[it % HEIGHTS.size] }
        assertEquals(before.first, grown.first)
        assertTrue("$before, then $grown", grown.last < before.last)
    }

    private companion object {
        const val ROOM = 100f
        val HEIGHTS = listOf(10f, 18f, 10f, 10f, 18f)
    }
}
