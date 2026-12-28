package io.github.zimbrel.qorvel.core.overlay

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FractionalIndexTest {
    private val alphabet = ('0'..'9') + ('A'..'Z') + ('a'..'z')

    private fun assertWellFormed(key: String) {
        assertTrue(key.isNotEmpty(), "empty key")
        assertTrue(key.all { it in alphabet }, "character outside the alphabet in $key")
        assertTrue(key.last() != '0', "trailing zero in $key")
        assertTrue(FractionalIndex.isValid(key), "isValid rejects $key")
    }

    @Test
    fun firstKeyOfAnEmptyListIsWellFormed() {
        assertWellFormed(FractionalIndex.between(null, null))
    }

    @Test
    fun insertsAtTheHeadAtTheTailAndBetweenTwoNeighbours() {
        val first = FractionalIndex.between(null, null)
        val tail = FractionalIndex.between(first, null)
        val head = FractionalIndex.between(null, first)
        val middle = FractionalIndex.between(first, tail)

        listOf(tail, head, middle).forEach(::assertWellFormed)
        assertTrue(tail > first)
        assertTrue(head < first)
        assertTrue(middle > first && middle < tail)
        assertEquals(listOf(head, first, middle, tail), listOf(tail, middle, first, head).sorted())
    }

    @Test
    fun findsAKeyBetweenNeighboursThatShareAPrefix() {
        val cases = listOf("V" to "W", "V" to "V1", "Vz" to "W", "1" to "11", "0V" to "1", "zz" to "zzz", "U" to "V5")
        cases.forEach { (before, after) ->
            val key = FractionalIndex.between(before, after)
            assertWellFormed(key)
            assertTrue(key > before && key < after, "$key not between $before and $after")
        }
    }

    @Test
    fun stepsBelowKeysStartingWithZerosOrOne() {
        listOf("1", "1V", "01", "0V", "001").forEach { after ->
            val key = FractionalIndex.between(null, after)
            assertWellFormed(key)
            assertTrue(key < after, "$key not before $after")
        }
    }

    @Test
    fun rejectsUnorderedOrMalformedBounds() {
        assertFailsWith<IllegalArgumentException> { FractionalIndex.between("W", "V") }
        assertFailsWith<IllegalArgumentException> { FractionalIndex.between("V", "V") }
        assertFailsWith<IllegalArgumentException> { FractionalIndex.between("", null) }
        assertFailsWith<IllegalArgumentException> { FractionalIndex.between("V0", null) }
        assertFailsWith<IllegalArgumentException> { FractionalIndex.between(null, "a-b") }
        assertFalse(FractionalIndex.isValid(""))
        assertFalse(FractionalIndex.isValid("V0"))
        assertFalse(FractionalIndex.isValid("é"))
        assertTrue(FractionalIndex.isValid("0V"))
    }

    @Test
    fun aThousandInsertionsAtTheSameSpotStayOrderedAndBounded() {
        val keys = mutableListOf(FractionalIndex.between(null, null))
        keys += FractionalIndex.between(keys[0], null)
        repeat(1_000) {
            // Always right after the first element: the gap halves each time.
            keys.add(1, FractionalIndex.between(keys[0], keys[1]))
        }
        keys.forEach(::assertWellFormed)
        assertStrictlyIncreasing(keys)
        assertTrue(keys.maxOf { it.length } <= MAX_SAME_SPOT_LENGTH, "longest key ${keys.maxOf { it.length }}")
    }

    @Test
    fun aThousandInsertionsRightBeforeTheSameElementStayOrderedAndBounded() {
        val keys = mutableListOf(FractionalIndex.between(null, null))
        keys.add(0, FractionalIndex.between(null, keys[0]))
        repeat(1_000) {
            // Always right before the last element: the gap closes in on the upper bound.
            keys.add(keys.size - 1, FractionalIndex.between(keys[keys.size - 2], keys.last()))
        }
        keys.forEach(::assertWellFormed)
        assertStrictlyIncreasing(keys)
        assertTrue(keys.maxOf { it.length } <= MAX_SAME_SPOT_LENGTH, "longest key ${keys.maxOf { it.length }}")
    }

    @Test
    fun aThousandHeadThenTailInsertionsKeepShortKeys() {
        val keys = ArrayDeque<String>().apply { add(FractionalIndex.between(null, null)) }
        repeat(1_000) { keys.addFirst(FractionalIndex.between(null, keys.first())) }
        repeat(1_000) { keys.addLast(FractionalIndex.between(keys.last(), null)) }
        keys.forEach(::assertWellFormed)
        assertStrictlyIncreasing(keys)
        assertTrue(keys.maxOf { it.length } <= 20, "longest key ${keys.maxOf { it.length }}")
    }

    @Test
    fun concurrentInsertionsAtTheSameSpotAreOrderedByDevice() {
        val left = FractionalIndex.between(null, null)
        val right = FractionalIndex.between(left, null)
        // Two devices insert between the same neighbours without seeing each other: same key.
        val fromA = OrderPosition(FractionalIndex.between(left, right), deviceId = "device-a")
        val fromB = OrderPosition(FractionalIndex.between(left, right), deviceId = "device-b")
        assertEquals(fromA.key, fromB.key)

        val neighbours = listOf(OrderPosition(left, "device-z"), OrderPosition(right, "device-0"))
        val expected = listOf(neighbours[0], fromA, fromB, neighbours[1])
        assertEquals(expected, (neighbours + fromB + fromA).sorted())
        assertEquals(expected, (listOf(fromA, fromB) + neighbours).sorted())
    }

    @Test
    fun deviceOnlyBreaksTiesBetweenEqualKeys() {
        assertTrue(OrderPosition("V", "device-z") < OrderPosition("W", "device-a"))
        assertTrue(OrderPosition("V", "device-a") < OrderPosition("V", "device-b"))
        assertEquals(0, OrderPosition("V", "device-a").compareTo(OrderPosition("V", "device-a")))
    }

    @Test
    fun anElementGoesAfterAnotherAndMovesNoneOfTheNextOnes() {
        fun places(after: String?, vararg following: String) = FractionalIndex.placesAfter(after, following::getOrNull)
        assertEquals(listOf(FractionalIndex.between(null, null)), places(null))
        assertEquals(listOf(FractionalIndex.between("V", null)), places("V"))
        assertEquals(listOf(FractionalIndex.between(null, "V")), places(null, "V", "V"))
        assertEquals(listOf(FractionalIndex.between("V", "W")), places("V", "W", "X"))
    }

    /** There is no key between two that are the same: those in the way move too, and no other. */
    @Test
    fun anElementGoesBetweenTwoAtOneSpot() {
        for (following in listOf(listOf("V", "V", "X", "Y"), listOf("V"))) {
            val keys = assertNotNull(FractionalIndex.placesAfter("V", following::getOrNull))
            val inTheWay = following.count { it <= "V" }
            assertEquals(inTheWay + 1, keys.size, "$following")
            assertStrictlyIncreasing(listOf("V") + keys + following.drop(inTheWay))
        }
    }

    /** They were seen in another order than theirs: any place would be a wrong one. */
    @Test
    fun nothingGoesBetweenTwoThatAreTheOtherWayRound() {
        assertNull(FractionalIndex.placesAfter("V", listOf("U", "W")::getOrNull))
    }

    /** Hundreds of channels moved at once between two others: their keys stay in their order, and short. */
    @Test
    fun aRunOfElementsGoesBetweenTwoWithShortKeys() {
        for ((low, high) in listOf("V" to "W", null to "V", "V" to null, null to null, "V1" to "V2")) {
            val keys = assertNotNull(FractionalIndex.placesAfter(low, 500, listOfNotNull(high)::getOrNull))
            assertEquals(500, keys.size)
            assertTrue(keys.all(FractionalIndex::isValid))
            assertStrictlyIncreasing(listOfNotNull(low) + keys + listOfNotNull(high))
            val longest = maxOf(low?.length ?: 1, high?.length ?: 1)
            assertTrue(keys.all { it.length <= longest + 4 }, "${keys.maxOf { it.length }} digits for $low, $high")
        }
    }

    @Test
    fun aRunGoesBetweenTwoAtOneSpotAndMovesThoseInTheWay() {
        val following = listOf("V", "V", "X")
        val keys = assertNotNull(FractionalIndex.placesAfter("V", 3, following::getOrNull))
        assertEquals(5, keys.size)
        assertStrictlyIncreasing(listOf("V") + keys + "X")
        assertNull(FractionalIndex.placesAfter("V", 3, listOf("U", "W")::getOrNull))
    }

    /** Elements put anywhere, one after the other: each key falls where it was asked for, and moves no other. */
    @Test
    fun anyRunOfInsertionsKeepsTheOrderItWasAskedFor() {
        val random = Random(SEED)
        repeat(50) {
            val keys = mutableListOf<String>()
            repeat(200) {
                val at = random.nextInt(keys.size + 1)
                keys.add(at, FractionalIndex.between(keys.getOrNull(at - 1), keys.getOrNull(at)))
            }
            keys.forEach(::assertWellFormed)
            assertStrictlyIncreasing(keys)
        }
    }

    private companion object {
        const val SEED = 5

        /** About six insertions per digit on the lower side, five on the upper side (base 62). */
        const val MAX_SAME_SPOT_LENGTH = 210
    }

    private fun assertStrictlyIncreasing(keys: Collection<String>) {
        keys.zipWithNext().forEach { (a, b) -> assertTrue(a < b, "$a is not before $b") }
    }
}
