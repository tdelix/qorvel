package io.github.zimbrel.qorvel.core.overlay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HlcTest {

    @Test
    fun physicalTimeDecidesFirst() {
        assertTrue(Hlc(2, 0, "a") > Hlc(1, 9, "z"))
    }

    @Test
    fun counterDecidesAtEqualPhysicalTime() {
        assertTrue(Hlc(1, 2, "a") > Hlc(1, 1, "z"))
    }

    @Test
    fun deviceDecidesAtEqualTimeAndCounter() {
        assertTrue(Hlc(1, 1, "b") > Hlc(1, 1, "a"))
    }

    @Test
    fun comparesEqualOnlyWhenAllThreeFieldsAreEqual() {
        assertEquals(0, Hlc(1, 1, "a").compareTo(Hlc(1, 1, "a")))
        assertTrue(Hlc(1, 1, "a").compareTo(Hlc(1, 1, "b")) != 0)
    }

    @Test
    fun encodeThenDecodeRoundTrips() {
        val hlc = Hlc(1_797_069_600_000, 42, "device:with:colons")
        assertEquals(hlc, Hlc.decode(hlc.encode()))
    }

    @Test
    fun encodedTextsSortLikeTheClocks() {
        val clocks = listOf(
            Hlc(9, 0, "a"),
            Hlc(10, 0, "a"),
            Hlc(10, 2, "a"),
            Hlc(10, 10, "a"),
            Hlc(10, 10, "b"),
            Hlc(1_797_069_600_000, 0, "a"),
        )
        assertEquals(clocks.map { it.encode() }.sorted(), clocks.sorted().map { it.encode() })
    }

    @Test
    fun malformedTextDecodesToNull() {
        listOf("", "garbage", "12:3", "x:1:a", "1:x:a", "-1:0:a", "1:-1:a").forEach {
            assertNull(Hlc.decode(it), "decoded \"$it\"")
        }
    }
}
