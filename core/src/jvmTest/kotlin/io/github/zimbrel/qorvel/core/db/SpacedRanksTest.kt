package io.github.zimbrel.qorvel.core.db

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The ranks of a list that changes: always in its order, and few of them others. */
class SpacedRanksTest {
    private val none = SpacedRanks.NONE
    private val step = SpacedRanks.STEP

    @Test
    fun theFirstOnesAreGivenAtAStep() = assertContentEquals(longArrayOf(step, 2 * step, 3 * step), SpacedRanks.of(longArrayOf(none, none, none)))

    @Test
    fun whatLeavesChangesNoOther() = assertContentEquals(longArrayOf(step, 3 * step), SpacedRanks.of(longArrayOf(step, 3 * step)))

    @Test
    fun whatComesOrMovesIsAloneToChange() {
        assertContentEquals(longArrayOf(10, 15, 20), SpacedRanks.of(longArrayOf(10, none, 20)))
        assertContentEquals(longArrayOf(10, 20, 20 + step), SpacedRanks.of(longArrayOf(10, 20, 5)))
        assertContentEquals(longArrayOf(4, 10, 20), SpacedRanks.of(longArrayOf(30, 10, 20)))
    }

    @Test
    fun allAreGivenAgainWithoutRoom() = assertContentEquals(longArrayOf(step, 2 * step, 3 * step), SpacedRanks.of(longArrayOf(10, none, 11)))

    @Test
    fun theyGrowWhateverMoves() {
        val random = Random(1)
        var items = List(20) { it }
        var ranks = HashMap<Int, Long>()
        repeat(3_000) { turn ->
            items = when (random.nextInt(3)) {
                0 -> items.filter { it != items.randomOrNull(random) }
                1 -> items.toMutableList().apply { add(random.nextInt(size + 1), 100 + turn) }
                else -> items.toMutableList().apply { if (isNotEmpty()) removeAt(random.nextInt(size)).let { add(random.nextInt(size + 1), it) } }
            }
            val former = LongArray(items.size) { ranks[items[it]] ?: none }
            val now = SpacedRanks.of(former)
            assertTrue(now.all { it >= 0 } && now.toList().zipWithNext().all { (one, next) -> one < next }, "turn $turn: ${now.toList()}")
            // One at a time: one other rank at most, unless they are all given again.
            val changed = now.indices.count { now[it] != former[it] }
            assertTrue(changed <= 1 || now.contentEquals(LongArray(now.size) { (it + 1) * step }), "turn $turn")
            ranks = HashMap(items.indices.associate { items[it] to now[it] })
        }
        assertEquals(items.size, ranks.size)
    }
}
