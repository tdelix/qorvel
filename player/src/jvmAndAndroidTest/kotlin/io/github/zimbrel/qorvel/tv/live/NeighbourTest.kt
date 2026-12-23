package io.github.zimbrel.qorvel.tv.live

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NeighbourTest {
    private val ring = listOf("un", "deux", "trois")

    @Test
    fun theNextAndThePreviousGoRoundTheEnds() {
        assertEquals("deux", neighbour(ring, "un", forward = true))
        assertEquals("un", neighbour(ring, "trois", forward = true))
        assertEquals("trois", neighbour(ring, "un", forward = false))
        assertEquals("un", neighbour(ring, "deux", forward = false))
    }

    @Test
    fun aChannelGoneFromTheListGoesOnFromItsLastRow() {
        assertEquals("trois", neighbour(ring, "gone", forward = true, row = 2))
        assertEquals("deux", neighbour(ring, "gone", forward = false, row = 2))
        assertEquals("un", neighbour(ring, "gone", forward = true, row = 3))
    }

    @Test
    fun withoutARowTheZapGoesToAnEnd() {
        assertEquals("un", neighbour(ring, "gone", forward = true))
        assertEquals("trois", neighbour(ring, "gone", forward = false))
    }

    @Test
    fun aGroupOfOneOrNoneHasNoNeighbour() {
        assertNull(neighbour(listOf("un"), "un", forward = true))
        assertNull(neighbour(emptyList<String>(), "un", forward = false))
    }
}
