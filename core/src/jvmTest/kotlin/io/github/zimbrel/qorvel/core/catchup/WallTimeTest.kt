package io.github.zimbrel.qorvel.core.catchup

import java.util.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class WallTimeTest {

    @Test
    fun theSameHourInUtcIsReadInWinterAndSummerTime() {
        assertEquals(WallTime(2026, 12, 14, 13, 30, 5), wallTimeAt(Instant.parse("2026-12-14T12:30:05Z"), "Europe/Brussels"))
        assertEquals(WallTime(2026, 7, 14, 14, 30, 5), wallTimeAt(Instant.parse("2026-07-14T12:30:05Z"), "Europe/Brussels"))
    }

    @Test
    fun aZoneToTheWestMayStillBeOnTheDayBefore() {
        assertEquals(WallTime(2025, 12, 31, 21, 0, 0), wallTimeAt(Instant.parse("2026-01-01T02:00:00Z"), "America/New_York"))
    }

    @Test
    fun utcAndGmtAreZonesLikeTheOthers() {
        val instant = Instant.parse("2026-12-14T12:30:00Z")

        listOf("UTC", "GMT", "Etc/UTC").forEach { assertEquals(WallTime(2026, 12, 14, 12, 30, 0), wallTimeAt(instant, it), it) }
    }

    @Test
    fun theZoneOfTheDeviceIsKnownAndFollowsIt() {
        val before = TimeZone.getDefault()
        try {
            listOf("Europe/Brussels", "America/New_York").forEach {
                TimeZone.setDefault(TimeZone.getTimeZone(it))

                assertEquals(it, deviceTimeZone())
            }
        } finally {
            TimeZone.setDefault(before)
        }
    }

    // The platform reads a zone it does not know as GMT: the replay would start hours off.
    @Test
    fun anUnknownZoneGivesNoTime() {
        listOf("", "Fictive/Nowhere", "+02:00").forEach { assertNull(wallTimeAt(Instant.parse("2026-12-14T12:30:00Z"), it), it) }
    }
}
