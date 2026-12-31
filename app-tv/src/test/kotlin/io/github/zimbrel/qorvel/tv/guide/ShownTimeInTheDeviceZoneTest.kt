package io.github.zimbrel.qorvel.tv.guide

import android.icu.util.TimeZone
import io.github.zimbrel.qorvel.core.epg.shownAt
import io.github.zimbrel.qorvel.tv.ui.language.LocaleFormats
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale
import kotlin.time.Instant

/**
 * What a programme shows on the screen, from the UTC time stored to the clock of the device, around
 * the changes of the clocks: an offset moves the programme by as much real time, whatever the clock does.
 */
@RunWith(RobolectricTestRunner::class)
class ShownTimeInTheDeviceZoneTest {

    private fun shown(utc: String, guide: Int = 0, source: Int = 0, zone: String = "Europe/Brussels"): String {
        val at = shownAt(Instant.parse(utc).toEpochMilliseconds(), guide, source)
        val formats = LocaleFormats(Locale.FRENCH, is24Hour = true) { TimeZone.getTimeZone(zone) }
        return "${formats.date(at, "dM")} ${formats.time(at)}"
    }

    /** 28 March 2027: 02:00 is 03:00. */
    @Test
    fun theHourSkippedInSpringIsNeverShown() {
        assertEquals("28/03 01:30", shown("2027-03-28T00:30:00Z"))
        assertEquals("28/03 03:30", shown("2027-03-28T00:30:00Z", guide = 60))
        assertEquals("28/03 03:30", shown("2027-03-28T01:30:00Z"))
        assertEquals("28/03 01:30", shown("2027-03-28T01:30:00Z", source = -60))
        assertEquals("28/03 01:30", shown("2027-03-28T02:30:00Z", guide = -90, source = -30))
    }

    /** 31 October 2027: 03:00 is 02:00 again. */
    @Test
    fun theHourRepeatedInAutumnIsShownTwice() {
        assertEquals("31/10 02:30", shown("2027-10-31T00:30:00Z"))
        assertEquals("31/10 02:30", shown("2027-10-31T00:30:00Z", guide = 60))
        assertEquals("31/10 03:30", shown("2027-10-31T00:30:00Z", guide = 60, source = 60))
        assertEquals("31/10 02:30", shown("2027-10-31T01:30:00Z", source = -60))
    }

    @Test
    fun theDayFollowsTheOffsetAndTheZone() {
        assertEquals("14/12 00:30", shown("2026-12-13T23:30:00Z"))
        assertEquals("13/12 23:30", shown("2026-12-13T23:30:00Z", source = -60))
        assertEquals("13/12 18:30", shown("2026-12-13T23:30:00Z", zone = "America/New_York"))
    }
}
