package io.github.zimbrel.qorvel.core.overlay

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The texts already in the databases of the users, and in what their devices will exchange. They are written out here rather than
 * computed: a change of any of them would lose or move what a user did, whichever platform reads it.
 */
class StoredFormatTest {

    @Test
    fun aClockIsWrittenAsBefore() {
        val written = mapOf(
            Hlc(1_797_069_600_000, 42, "3f0c7a52-9d1e-4b7c-8a06-5e2d41b9c7f3") to "001797069600000:0000000042:3f0c7a52-9d1e-4b7c-8a06-5e2d41b9c7f3",
            // The tag of a deleted source.
            Hlc(0, 0, "") to "000000000000000:0000000000:",
            Hlc(Hlc.MAX_PHYSICAL_MILLIS, Int.MAX_VALUE, "a:b") to "999999999999999:2147483647:a:b",
        )
        written.forEach { (clock, text) ->
            assertEquals(text, clock.encode())
            assertEquals(clock, Hlc.decode(text))
        }
    }

    @Test
    fun aPlaceIsGivenTheSameKeyAsBefore() {
        val keys = mapOf(
            (null to null) to "V",
            ("V" to null) to "W",
            (null to "V") to "U",
            ("z" to null) to "z1",
            (null to "1") to "0z",
            ("V" to "W") to "VV",
            ("V" to "VV") to "VG",
            ("VV" to "W") to "Vl",
            ("VG" to "VV") to "VO",
        )
        keys.forEach { (bounds, key) -> assertEquals(key, FractionalIndex.between(bounds.first, bounds.second), "$bounds") }
        assertEquals(listOf("VG", "VV", "Vl"), FractionalIndex.spread("V", "W", 3))
        assertEquals(listOf("VV", "Vl"), FractionalIndex.placesAfter("V", listOf("V", "W")::getOrNull))
    }
}
