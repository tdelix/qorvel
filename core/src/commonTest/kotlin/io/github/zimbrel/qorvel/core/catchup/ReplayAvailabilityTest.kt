package io.github.zimbrel.qorvel.core.catchup

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class ReplayAvailabilityTest {

    private val now = Instant.parse("2026-12-14T20:41:00Z")

    /** Of a programme of one hour that started at [start], on a channel with replay. */
    private fun replayable(start: Instant, days: Int?): Boolean = canReplay(start, start + 1.hours, replayFrom(hasReplay = true, days, now), now)

    @Test
    fun nothingIsReplayedOnAChannelWithoutReplay() {
        for (days in listOf(null, 7)) {
            val from = replayFrom(hasReplay = false, days, now)
            assertNull(from)
            assertFalse(canReplay(now - 1.days, now - 23.hours, from, now))
        }
    }

    @Test
    fun aProgrammeIsReplayedAsFarBackAsTheProviderAnnounces() {
        assertEquals(now - 3.days, replayFrom(hasReplay = true, 3, now))
        assertTrue(replayable(now - 2.hours, days = 3))
        assertTrue(replayable(now - 3.days, days = 3))
        // Its end is still kept, its start is not: it would not play from the start.
        assertFalse(replayable(now - 3.days - 1.seconds, days = 3))
    }

    @Test
    fun anUnknownDepthIsTheSevenDaysTheGuideIsKeptFor() {
        assertEquals(now - 7.days, replayFrom(hasReplay = true, replayDays = null, now))
        assertTrue(replayable(now - 7.days, days = null))
        assertFalse(replayable(now - 7.days - 1.seconds, days = null))
    }

    @Test
    fun anAnnouncedDepthHasNoCeiling() {
        assertTrue(replayable(now - 13.days, days = 14))
        assertFalse(replayable(now - 15.days, days = 14))
    }

    @Test
    fun noDayAnnouncedLeavesNothingToReplay() {
        for (days in listOf(0, -1)) {
            assertEquals(now, replayFrom(hasReplay = true, days, now))
            assertFalse(replayable(now - 1.hours, days))
        }
    }

    @Test
    fun aProgrammeIsReplayedOnceItHasEnded() {
        val from = replayFrom(hasReplay = true, 7, now)
        assertFalse(canReplay(now - 1.hours, now + 1.seconds, from, now), "on air")
        assertTrue(canReplay(now - 1.hours, now, from, now), "just ended")
        assertFalse(canReplay(now + 1.hours, now + 2.hours, from, now), "to come")
    }

    @Test
    fun aProgrammeWithoutAUsableEndIsNotReplayed() {
        val from = replayFrom(hasReplay = true, 7, now)
        val start = now - 5.hours
        for (stop in listOf(null, start, start - 1.hours)) assertFalse(canReplay(start, stop, from, now), "ends at $stop")
    }

    /** An announced depth beyond what the guide keeps would only give days that are always empty. */
    @Test
    fun theGuideKeepsSevenDaysAtMost() {
        assertEquals(listOf(7, 3, 0, 0, 7), listOf(null, 3, 0, -1, 30).map { keptReplayDays(hasReplay = true, it) })
        assertEquals(0, keptReplayDays(hasReplay = false, 7))
    }

    @Test
    fun theDaysBeforeAreThoseThatHaveSomethingToReplay() {
        val midnight = Instant.parse("2026-12-14T00:00:00Z")
        fun before(now: Instant, kept: Int) = replayedDaysBefore(now, kept) { midnight + it.days }
        assertEquals(listOf(0, 1, 7), listOf(0, 1, 7).map { before(now, it) })
        assertEquals(7, before(midnight, 7), "on the stroke of midnight")
        assertEquals(7, before(midnight + 1.days - 1.seconds, 7))
    }
}
