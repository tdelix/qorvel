package io.github.zimbrel.qorvel.core.epg

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/** The shift of the times shown; the time zone of the device is the formats', tested in app-tv. */
class ShownTimeTest {

    private val start = Instant.parse("2026-12-13T23:30:00Z")

    private fun shown(guide: Int, source: Int) = shownAt(start.toEpochMilliseconds(), guide, source).toString()

    @Test
    fun withoutAnOffsetTheTimeIsTheOneStored() = assertEquals("2026-12-13T23:30:00Z", shown(0, 0))

    @Test
    fun theOffsetsOfTheGuideAndOfTheSourceAddUp() {
        assertEquals("2026-12-14T00:30:00Z", shown(60, 0))
        assertEquals("2026-12-14T01:30:00Z", shown(0, 120))
        assertEquals("2026-12-14T02:30:00Z", shown(60, 120))
    }

    @Test
    fun aNegativeOffsetShowsEarlierAndCancelsAPositiveOne() {
        assertEquals("2026-12-13T22:15:00Z", shown(-60, -15))
        assertEquals("2026-12-13T23:30:00Z", shown(-60, 60))
    }
}
