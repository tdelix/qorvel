package io.github.zimbrel.qorvel.core.sources.xmltv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class XmltvTimeTest {

    @Test
    fun offsetsAreTakenOffToGiveUtc() {
        assertEquals(AT_1930_UTC, XmltvTime.parseUtcMillis("20261212203000 +0100"))
        assertEquals(AT_2030_UTC, XmltvTime.parseUtcMillis("20261212203000 +0000"))
        assertEquals(AT_0200_NEXT_DAY_UTC, XmltvTime.parseUtcMillis("20261212203000 -0530"))
    }

    // xmltv.dtd: "if no explicit timezone is given, UTC is assumed"; a guide in local time is set right by its offset.
    @Test
    fun aTimeWithoutZoneIsUtc() {
        assertEquals(AT_2030_UTC, XmltvTime.parseUtcMillis("20261212203000"))
    }

    @Test
    fun otherWrittenFormsOfTheZoneAreAccepted() {
        assertEquals(AT_1930_UTC, XmltvTime.parseUtcMillis("20261212203000 +01:00"))
        assertEquals(AT_1930_UTC, XmltvTime.parseUtcMillis("20261212203000+0100"))
        assertEquals(AT_2030_UTC, XmltvTime.parseUtcMillis("20261212203000 Z"))
        assertEquals(AT_2030_UTC, XmltvTime.parseUtcMillis("20261212203000 UTC"))
        assertEquals(AT_2030_UTC, XmltvTime.parseUtcMillis("20261212203000 GMT"))
        assertEquals(AT_2030_UTC, XmltvTime.parseUtcMillis(" 20261212203000 "))
    }

    @Test
    fun aTruncatedDateTakesZeroForWhatIsMissing() {
        assertEquals(AT_2030_UTC, XmltvTime.parseUtcMillis("202612122030"))
        assertEquals(AT_2030_UTC, XmltvTime.parseUtcMillis("202612122030 +0000"))
    }

    @Test
    fun leapDaysFollowTheCalendar() {
        assertEquals(LEAP_DAY_2024, XmltvTime.parseUtcMillis("20240229000000"))
        assertNull(XmltvTime.parseUtcMillis("20250229000000"))
    }

    @Test
    fun unreadableValuesGiveNull() {
        // Control: the same date, well written, is read.
        assertEquals(AT_2030_UTC, XmltvTime.parseUtcMillis("20261212203000"))
        listOf(
            "", "2026", "20261312203000", "20261232203000", "20261212243000", "20261212206000",
            "20261212203000 CET", "20261212203000 +0100 extra", "20261212203000 +2500", "2026121220300x",
            "not a date",
        ).forEach { assertNull(XmltvTime.parseUtcMillis(it), "'$it' should not be read") }
    }

    private companion object {
        const val AT_1930_UTC = 1797103800000L // 2026-12-12T19:30:00Z
        const val AT_2030_UTC = 1797107400000L // 2026-12-12T20:30:00Z
        const val AT_0200_NEXT_DAY_UTC = 1797127200000L // 2026-12-13T02:00:00Z
        const val LEAP_DAY_2024 = 1709164800000L // 2024-02-29T00:00:00Z
    }
}
