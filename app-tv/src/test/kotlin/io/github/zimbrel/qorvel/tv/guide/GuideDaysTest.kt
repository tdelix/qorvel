package io.github.zimbrel.qorvel.tv.guide

import io.github.zimbrel.qorvel.tv.guide.ArrowMove.DAY
import io.github.zimbrel.qorvel.tv.guide.ArrowMove.NOTHING
import io.github.zimbrel.qorvel.tv.guide.ArrowMove.PROGRAMME
import io.github.zimbrel.qorvel.tv.guide.SampleGuide.NOW
import io.github.zimbrel.qorvel.tv.guide.SampleGuide.at
import java.util.TimeZone
import kotlin.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** An arrow kept down goes from day to day, on a guide of hourly programmes from three days ago to three days ahead. */
class GuideDaysTest {

    private val day = 24 * 60 * 60_000L
    private val all = (-72 until 96).map { GuideProgramme(at(it), at(it + 1)) }

    private fun row(replayFrom: Long? = null, programmes: List<GuideProgramme> = all) = listOf(GuideRow("BE", programmes, replayFrom))

    private fun GuideState.jump(rows: List<GuideRow>, forward: Boolean) = jumpDay(rows, this, forward, NOW) { time, days -> time + days * day }

    /** With what it waits for read at once. */
    private fun GuideState.day(rows: List<GuideRow>, forward: Boolean = true) = settleGuide(rows, jump(rows, forward), NOW)

    private fun GuideState.start(rows: List<GuideRow>) = selectedIn(rows, NOW)?.start

    @Test
    fun anArrowGoesFromProgrammeToProgrammeForASecondAndAHalf() {
        val held = HeldArrow()
        assertEquals(List(30) { PROGRAMME }, (0 until 1_500 step 50).map { held.moveOf(1_000, 1_000L + it) })
        assertEquals(DAY, held.moveOf(1_000, 2_500))
    }

    @Test
    fun thenADayEverySevenTenthsOfASecondWhateverThePaceOfTheRemote() {
        fun movesAt(pace: Long): List<Long> {
            val held = HeldArrow()
            return (0L..4_000L step pace).filter { held.moveOf(0, it) == DAY }
        }
        assertEquals(listOf(1_500L, 2_200L, 2_900L, 3_600L), movesAt(20))
        assertEquals(listOf(1_500L, 2_200L, 2_900L, 3_600L), movesAt(50))
        assertEquals("at its own pace when it is slower", listOf(2_000L, 3_000L, 4_000L), movesAt(1_000))
    }

    @Test
    fun theNextPressStartsAgainFromProgrammeToProgramme() {
        val held = HeldArrow()
        assertEquals(DAY, held.moveOf(0, 1_600))
        assertEquals(NOTHING, held.moveOf(0, 1_650))
        assertEquals(PROGRAMME, held.moveOf(1_700, 1_700))
        assertEquals(DAY, held.moveOf(1_700, 3_200))
    }

    /** In the night from 24 to 25 October 2026 the clocks go back an hour, and in that from 27 to 28 March 2027 forward. */
    @Test
    fun theTimeOfTheDayIsKeptWhenTheClocksChange() {
        val brussels = TimeZone.getTimeZone("Europe/Brussels")
        fun from(time: String, days: Int) = Instant.fromEpochMilliseconds(daysFrom(Instant.parse(time).toEpochMilliseconds(), days, brussels))
        assertEquals(Instant.parse("2026-10-25T20:00:00+01:00"), from("2026-10-24T20:00:00+02:00", 1))
        assertEquals(Instant.parse("2026-10-24T20:00:00+02:00"), from("2026-10-25T20:00:00+01:00", -1))
        assertEquals(Instant.parse("2027-03-28T20:00:00+02:00"), from("2027-03-27T20:00:00+01:00", 1))
        assertEquals(Instant.parse("2026-07-11T20:00:00+02:00"), from("2026-07-10T20:00:00+02:00", 1))
    }

    @Test
    fun theSameTimeTheNextDayThenTheOneAfter() {
        val rows = row()
        val tomorrow = openGuide(NOW).day(rows)
        assertEquals(at(20 + 24), tomorrow.start(rows))
        assertEquals(at(20 + 48), tomorrow.day(rows).start(rows))
        assertEquals("the window shows the same hours", openGuide(NOW).windowIn(rows, NOW).first + day, tomorrow.windowIn(rows, NOW).first)
    }

    /** The programme found starts before the time kept: from it, each day would slide towards the morning. */
    @Test
    fun theTimeIsKeptAndNotThatOfTheProgrammeFound() {
        val long = listOf(GuideProgramme(at(18), at(23)), GuideProgramme(at(24 + 12), at(24 + 23)), GuideProgramme(at(48 + 12), at(48 + 14)), GuideProgramme(at(48 + 20), at(48 + 21)))
        val rows = row(programmes = long)
        val after = openGuide(NOW).day(rows)
        assertEquals(at(24 + 12), after.start(rows))
        assertEquals(at(48 + 20), after.day(rows).start(rows))
    }

    @Test
    fun aheadItStopsAtTheLastKnownProgramme() {
        val rows = row()
        val last = (1..4).fold(openGuide(NOW)) { state, _ -> state.day(rows) }
        assertEquals(at(95), last.start(rows))
        assertTrue("its slot is in the window", at(95) in last.windowIn(rows, NOW))
        assertEquals("and stays there", last, last.jump(rows, forward = true))
    }

    @Test
    fun backItStopsAtTheOldestProgrammeThatCanBeSeenAgain() {
        val rows = row(replayFrom = NOW - 2 * day)
        val yesterday = openGuide(NOW).day(rows, forward = false)
        assertEquals(at(-4), yesterday.start(rows))
        val oldest = yesterday.day(rows, forward = false).day(rows, forward = false)
        assertEquals("the one on then started before", at(-27), oldest.start(rows))
        assertTrue(at(-27) in oldest.windowIn(rows, NOW))
        assertEquals(oldest, oldest.jump(rows, forward = false))
    }

    @Test
    fun withoutReplayItDoesNotGoBackBeforeWhatIsOn() {
        val rows = row()
        val onAir = openGuide(NOW)
        assertEquals(onAir, onAir.jump(rows, forward = false))
        val back = onAir.press(GuideKey.RIGHT, rows).day(rows, forward = false)
        assertEquals(at(20), back.start(rows))
        assertNull("live again", back.time)
        val yesterday = onAir.day(rows).day(rows, forward = false)
        assertEquals(at(20), yesterday.start(rows))
    }

    private fun GuideState.press(key: GuideKey, rows: List<GuideRow>) = stepGuide(rows, this, key, NOW)

    @Test
    fun aChannelWithoutAGuideStaysWhereItIs() {
        val rows = row(replayFrom = 0, programmes = emptyList())
        assertEquals(openGuide(NOW), openGuide(NOW).jump(rows, forward = true))
        assertEquals(openGuide(NOW), openGuide(NOW).jump(rows, forward = false))
    }

    /** What was read before would show a programme of the former day. */
    @Test
    fun nothingIsSelectedUntilTheDayIsRead() {
        val rows = row()
        val awaited = openGuide(NOW).jump(rows, forward = true)
        assertTrue(awaited.isAwaited)
        assertNull(awaited.start(rows))
        assertEquals("nor opened", awaited, awaited.press(GuideKey.OK, rows))
        assertEquals("the next one goes from the time", at(20 + 48), settleGuide(rows, awaited.jump(rows, forward = true), NOW).start(rows))
        assertFalse(settleGuide(rows, awaited, NOW).isAwaited)
    }

    /** Nothing is on for days: the next one would give back the programme it left. */
    @Test
    fun backItGoesOverALongHole() {
        val sparse = listOf(GuideProgramme(at(-60), at(-58)), GuideProgramme(at(20), at(22)), GuideProgramme(at(90), at(92)))
        val rows = row(replayFrom = NOW - 7 * day, programmes = sparse)
        val before = openGuide(NOW).day(rows, forward = false)
        assertEquals(at(-60), before.start(rows))
        assertEquals("the oldest", before, before.jump(rows, forward = false))
        val late = row(programmes = sparse).let { live ->
            val last = openGuide(NOW).day(live)
            assertEquals(at(90), last.start(live))
            last.day(live, forward = false).start(live)
        }
        assertEquals("to what is on, without replay", at(20), late)
    }

    /** What can be seen again goes away with the time: the oldest of it, while it is read. */
    @Test
    fun theClockThatMovesWhileTheOldestDayIsReadLeavesItThere() {
        fun rowsAt(now: Long) = row(replayFrom = now - 2 * day)
        val later = NOW + 5_000
        val awaited = openGuide(NOW).jump(rowsAt(NOW), forward = false).jump(rowsAt(NOW), forward = false)
        assertTrue(awaited.isAwaited)
        assertTrue("the window stays on that day", awaited.windowIn(rowsAt(later), later).first < NOW - day)
        val settled = settleGuide(rowsAt(later), awaited, later)
        assertEquals(at(-27), settled.selectedIn(rowsAt(later), later)?.start)
        val again = jumpDay(rowsAt(later), awaited, forward = false, later) { time, days -> time + days * day }
        assertEquals("nor does another jump give up that day", at(-27), settleGuide(rowsAt(later), again, later).selectedIn(rowsAt(later), later)?.start)
    }

    @Test
    fun anOpenSheetDoesNotJump() {
        val rows = row()
        val open = openGuide(NOW).press(GuideKey.OK, rows)
        assertEquals(open, open.jump(rows, forward = true))
    }
}
