package io.github.zimbrel.qorvel.tv.channels

import org.junit.Assert.assertEquals
import org.junit.Test

/** Which lines stay beside a selected one that is higher than the others. */
class AroundWithinTest {

    private fun shown(selected: Int, high: Int, room: Int = 168) = aroundWithin(List(5) { if (it == selected) high else 32 }, selected, between = 2, room)

    @Test
    fun whatItTakesIsTakenFromTheEndSoTheOnesBeforeItStay() {
        assertEquals(0..4, shown(selected = 2, high = 32))
        assertEquals(0..3, shown(selected = 2, high = 60))
        assertEquals(0..2, shown(selected = 2, high = 90))
    }

    @Test
    fun atTheEndTheFirstOnesGo() {
        assertEquals(1..4, shown(selected = 4, high = 60))
        assertEquals("alone, whatever it takes", 4..4, shown(selected = 4, high = 900))
    }

    @Test
    fun heightsRoundedUpAreNoLackOfRoom() = assertEquals(0..4, shown(selected = 2, high = 32, room = 164))
}
