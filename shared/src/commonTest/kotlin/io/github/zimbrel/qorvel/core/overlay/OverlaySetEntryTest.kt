package io.github.zimbrel.qorvel.core.overlay

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class OverlaySetEntryTest {

    private val added = OverlaySetEntry("record", "element", Hlc(5, 0, "device-a"), removedAtMillis = null)

    private fun assertMerged(expected: OverlaySetEntry, a: OverlaySetEntry, b: OverlaySetEntry) {
        assertEquals(expected, a.mergedWith(b))
        assertEquals(expected, b.mergedWith(a))
    }

    @Test
    fun aRemovalStaysWhicheverComesFirst() {
        val removed = added.copy(removedAtMillis = 6)
        assertMerged(removed, removed, added)
    }

    @Test
    fun aRemovalDatedBeforeItsAdditionStaysToo() {
        val removed = added.copy(removedAtMillis = 0)
        assertMerged(removed, removed, added)
    }

    @Test
    fun theLatestOfTwoRemovalsStays() = assertMerged(added.copy(removedAtMillis = 9), added.copy(removedAtMillis = 9), added.copy(removedAtMillis = 7))

    @Test
    fun theMergeIsCommutativeAssociativeAndIdempotent() {
        val random = Random(SEED)
        repeat(20_000) {
            val (a, b, c) = List(3) { added.copy(removedAtMillis = random.nextLong(4).takeIf { it > 0 }) }
            assertEquals(a.mergedWith(b), b.mergedWith(a), "$a, $b")
            assertEquals(a.mergedWith(b).mergedWith(c), a.mergedWith(b.mergedWith(c)), "$a, $b, $c")
            assertEquals(a, a.mergedWith(a))
        }
    }

    @Test
    fun twoAdditionsAreNeverMergedTogether() {
        assertFailsWith<IllegalArgumentException> { added.mergedWith(added.copy(recordId = "other")) }
        assertFailsWith<IllegalArgumentException> { added.mergedWith(added.copy(element = "other")) }
        assertFailsWith<IllegalArgumentException> { added.mergedWith(added.copy(tag = Hlc(5, 0, "device-b"))) }
    }

    @Test
    fun aRemovalOutOfTheRangeOfTheClockIsRefused() {
        assertFailsWith<IllegalArgumentException> { added.copy(removedAtMillis = -1) }
        assertFailsWith<IllegalArgumentException> { added.copy(removedAtMillis = Hlc.MAX_PHYSICAL_MILLIS + 1) }
    }

    private companion object {
        const val SEED = 7
    }
}
