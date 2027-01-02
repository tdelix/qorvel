package io.github.zimbrel.qorvel.ui.guide

import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.overlay.Channel
import java.util.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** The hours of the guide, and where the viewer is in them. */
class GuideTimesTest {
    private val brussels = TimeZone.getTimeZone("Europe/Brussels")
    private val now = Instant.parse("2026-12-23T19:47:00Z")
    private val span = guideSpan(now, brussels)
    private val airing = Airing(Channel("s", "1"), ListedProgramme(now, now + 1.hours, "Show"))

    @Test
    fun theGuideGoesFromThreeDaysAgoToSixDaysOnWhole() {
        assertEquals(Instant.parse("2026-12-19T23:00:00Z"), span.start)
        assertEquals(Instant.parse("2026-12-29T23:00:00Z"), span.endInclusive)
        assertEquals(10, guideDays(now, brussels).size)
        assertEquals(dayStart(now, zone = brussels), guideDays(now, brussels)[3])
    }

    @Test
    fun theGuideGoesAsFarBackAsTheDeepestReplay() {
        assertEquals(Instant.parse("2026-12-15T23:00:00Z"), guideSpan(now, brussels, kept = 7).start)
        assertEquals(span.endInclusive, guideSpan(now, brussels, kept = 7).endInclusive)
        assertEquals(14, guideDays(now, brussels, kept = 7).size)
        assertEquals(guideDays(now, brussels), guideDays(now, brussels, kept = 2), "never less than without replay")
    }

    @Test
    fun aChannelHasTheDaysOfItsReplayThenTodayAndThoseToCome() {
        val today = dayStart(now, zone = brussels)
        assertEquals(today, channelDays(now, kept = 0, brussels).first().start)
        assertEquals(7, channelDays(now, kept = 0, brussels).size)
        assertEquals(dayStart(now, -7, brussels), channelDays(now, kept = 7, brussels).first().start)
        assertTrue(channelDays(now, kept = 7, brussels).zipWithNext().all { (one, next) -> one.end == next.start })
        for (at in listOf(today, today + 1.minutes, dayStart(now, 1, brussels) - 1.minutes)) {
            val days = channelDays(at, kept = 2, brussels)
            assertEquals(dayStart(now, -2, brussels) to today, days[0].start to days[2].start, "at $at")
            assertTrue(at in days[2])
        }
    }

    /** A day of replay is of 24 hours, and the one the clocks change is not. */
    @Test
    fun theDaysOfAReplayGoThroughAChangeOfTheClocks() {
        val spring = Instant.parse("2027-03-29T00:30:00+02:00")
        val afterSpring = channelDays(spring, kept = 1, brussels)
        assertEquals(Instant.parse("2027-03-27T00:00:00+01:00"), afterSpring.first().start, "what ended at half past eleven two days ago is still kept")
        assertEquals(listOf(24.hours, 23.hours, 24.hours), afterSpring.take(3).map { it.end - it.start })
        val autumn = Instant.parse("2026-10-25T23:50:00+01:00")
        val inAutumn = channelDays(autumn, kept = 1, brussels)
        assertEquals(Instant.parse("2026-10-25T00:00:00+02:00"), inAutumn.first().start)
        assertEquals(25.hours, inAutumn.first().let { it.end - it.start })
        val santiago = TimeZone.getTimeZone("America/Santiago")
        val days = channelDays(Instant.parse("2027-09-06T15:00:00Z"), kept = 2, santiago)
        assertEquals(listOf("2027-09-04T04:00:00Z", "2027-09-05T04:00:00Z", "2027-09-06T03:00:00Z").map(Instant::parse), days.take(3).map { it.start })
    }

    /** Another source with less replay, or midnight: the grid shows the first day left, and the day it says is that one. */
    @Test
    fun aDayThatIsNoMoreInTheGuideIsLeft() {
        val held = HeldGuide()
        held.goTo(now - 6.days)
        held.keepIn(guideSpan(now, brussels, kept = 7))
        assertEquals(now - 6.days, held.from)
        held.keepIn(span)
        assertEquals(span.start, held.from)
        held.goTo(null)
        held.keepIn(span)
        assertNull(held.from)
    }

    /** Days of 50 but for what is said, in a window of so much. */
    @Test
    fun anOlderDayIsCutWhereThereAreMoreAboveAndTheChosenOneNever() {
        fun openAt(chosen: Int, height: Int, days: Int = 14) = daysOpenAt(List(days) { 50 }, chosen, height, part = 25)
        assertEquals(225, openAt(chosen = 7, height = 400), "two and a half before today")
        assertEquals(175, openAt(chosen = 7, height = 500), "the end of the list is near: one more")
        assertEquals(275, openAt(chosen = 7, height = 125), "a low window has one before it")
        assertEquals(350, openAt(chosen = 7, height = 60), "and the lowest one that day alone")
        assertEquals(0, openAt(chosen = 7, height = 700), "all of them")
        assertEquals(0, openAt(chosen = 7, height = 690), "nothing is hidden above")
        assertEquals(0, openAt(chosen = 3, height = 400, days = 10), "without replay today is high enough")
        assertEquals(0, openAt(chosen = 0, height = 400))
        assertEquals(340, openAt(chosen = 13, height = 360), "the end of the list")
        for (height in 50..720 step 7) for (chosen in 0..13) {
            val heights = List(14) { if (it % 3 == 0) 90 else 52 }
            val from = daysOpenAt(heights, chosen, height, part = 26)
            val top = heights.take(chosen).sum()
            assertTrue(from <= top && (top + heights[chosen] <= from + height || heights[chosen] > height), "$chosen in $height from $from")
        }
    }

    @Test
    fun aDayOfAChangeOfTheClocksHasItsOwnLength() {
        val change = Instant.parse("2027-03-28T12:00:00Z")
        assertEquals(23.hours, dayStart(change, 1, brussels) - dayStart(change, 0, brussels))
        assertEquals(Instant.parse("2027-03-28T19:00:00Z"), evening(change, brussels))
        assertEquals(Instant.parse("2027-03-28T18:30:00Z"), sameTimeOn(dayStart(change, zone = brussels), Instant.parse("2027-03-27T19:30:00Z"), brussels), "half past eight that day too")
    }

    /** There the clocks change at midnight, which that day does not have. */
    @Test
    fun aDayWithoutAMidnightLeavesTheOthersTheirs() {
        val santiago = TimeZone.getTimeZone("America/Santiago")
        val change = Instant.parse("2027-09-05T15:00:00Z")
        assertEquals(Instant.parse("2027-09-05T04:00:00Z"), dayStart(change, zone = santiago))
        assertEquals(Instant.parse("2027-09-06T03:00:00Z"), dayStart(change, 1, santiago))
        assertEquals(Instant.parse("2027-09-04T04:00:00Z"), dayStart(change, -1, santiago))
    }

    @Test
    fun theEveningIsNineOClockThatDay() = assertEquals(Instant.parse("2026-12-23T20:00:00Z"), evening(now, brussels))

    @Test
    fun anotherDayIsShownAtTheSameTimeAndNeverFromTheDayBefore() {
        val tomorrow = dayStart(now, 1, brussels)
        assertEquals(now + 1.days - 17.minutes, startOn(tomorrow, null, now, brussels))
        val midnight = dayStart(now, zone = brussels)
        assertEquals(tomorrow, startOn(tomorrow, null, midnight, brussels))
        assertEquals(tomorrow, startOn(tomorrow, null, midnight + 16.minutes, brussels))
        assertEquals(tomorrow + 3.minutes, startOn(tomorrow, null, midnight + 20.minutes, brussels))
    }

    @Test
    fun aGridMovedALittleIsStillAtWhatIsOn() {
        val today = dayStart(now, zone = brussels)
        val yesterday = dayStart(now, -1, brussels)
        val tomorrow = dayStart(now, 1, brussels)
        val on = today + 5.minutes
        assertEquals(today, dayShown(null, on, brussels))
        assertEquals(today, dayShown(today - 5.minutes, on, brussels))
        assertEquals(yesterday, dayShown(today - 1.hours, on, brussels), "an hour before, the day before is what is looked at")
        assertEquals(tomorrow, startOn(tomorrow, today - 5.minutes, on, brussels))
        assertEquals(tomorrow + 23.hours, startOn(tomorrow, today - 1.hours, on, brussels))
        assertEquals(tomorrow + (now - 40.minutes - today), startOn(tomorrow, now - 40.minutes, now, brussels), "at the same time")
        assertEquals(tomorrow, dayShown(tomorrow, now, brussels))
    }

    /** Some clocks are a quarter or a half of an hour away from the others. */
    @Test
    fun theHalfHoursAreThoseOfTheClockOfTheDevice() {
        fun half(zone: String, at: String) = halfHourOf(Instant.parse(at), TimeZone.getTimeZone(zone))
        assertEquals(Instant.parse("2026-12-23T20:30:00+05:45"), half("Asia/Kathmandu", "2026-12-23T20:47:00+05:45"))
        assertEquals(Instant.parse("2026-12-23T21:00:00+13:45"), half("Pacific/Chatham", "2026-12-23T21:29:00+13:45"))
        assertEquals(Instant.parse("2026-12-23T20:30:00+05:30"), half("Asia/Kolkata", "2026-12-23T20:47:00+05:30"))
        assertEquals(Instant.parse("2026-12-23T20:30:00-03:30"), half("America/St_Johns", "2026-12-23T20:47:00-03:30"))
        assertEquals(Instant.parse("2026-12-23T20:30:00+01:00"), half("Europe/Brussels", "2026-12-23T20:47:00+01:00"))
    }

    /** Where one half hour in two is written, it is the whole hours. */
    @Test
    fun aWholeHourHasAnEvenNumberWhateverTheClock() {
        mapOf("Asia/Kathmandu" to "+05:45", "Pacific/Chatham" to "+13:45", "Asia/Kolkata" to "+05:30", "America/St_Johns" to "-03:30", "Europe/Brussels" to "+01:00").forEach { (zone, offset) ->
            val hour = Instant.parse("2026-12-23T20:00:00$offset")
            val numbers = List(4) { numberOf(hour + 30.minutes * it, TimeZone.getTimeZone(zone)) }
            assertEquals(0, numbers.first().mod(2), zone)
            assertEquals(List(4) { numbers.first() + it }, numbers, zone)
        }
    }

    @Test
    fun movingStopsAtBothEnds() {
        val held = HeldGuide()
        assertEquals(30.minutes, held.move(30.minutes, now, 2.hours, span))
        assertEquals(now + 30.minutes, held.from)
        held.move(30.days, now, 2.hours, span)
        assertEquals(span.endInclusive - 2.hours, held.from)
        assertEquals(0.minutes, held.move(1.hours, span.endInclusive - 2.hours, 2.hours, span), "nothing is left to go through")
        held.move((-30).days, now, 2.hours, span)
        assertEquals(span.start, held.from)
    }

    @Test
    fun nowIsOneTouchAwayFromAnotherDay() {
        val held = HeldGuide()
        held.goTo(now + 2.days)
        held.goTo(null)
        assertNull(held.from)
    }

    @Test
    fun aTouchOpensAProgrammeAndASecondOneInAWideWindow() {
        val narrow = HeldGuide()
        narrow.touched(airing, isDescribedBeside = false)
        assertEquals(GuidePanel.PROGRAMME, narrow.panel)
        val wide = HeldGuide()
        wide.touched(airing, isDescribedBeside = true)
        assertEquals(GuidePanel.NONE to airing, wide.panel to wide.chosen)
        wide.touched(airing, isDescribedBeside = true)
        assertEquals(GuidePanel.PROGRAMME, wide.panel)
    }

    @Test
    fun backPutsAwayWhatIsOverTheGridThenLeaves() {
        val held = HeldGuide()
        held.panel = GuidePanel.DAYS
        assertFalse(held.back())
        assertEquals(GuidePanel.NONE, held.panel)
        assertTrue(held.back())
    }
}
