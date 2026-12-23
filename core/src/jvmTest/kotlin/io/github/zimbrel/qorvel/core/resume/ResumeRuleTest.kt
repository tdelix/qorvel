package io.github.zimbrel.qorvel.core.resume

import kotlin.test.Test
import kotlin.test.assertEquals

class ResumeRuleTest {

    private val film = 7_200_000L

    private fun decide(
        position: Long,
        duration: Long? = film,
        sinceWritten: Long = 0,
        movedSince: Long = 0,
        trigger: ResumeTrigger = ResumeTrigger.PLAYING,
    ) = ResumeRule.decide(position, duration, lastWrittenAt = 1_000_000L, lastWrittenPosition = position - movedSince, now = 1_000_000L + sinceWritten, trigger = trigger)

    @Test
    fun aStreamFarShorterThanAnnouncedStandsInForSomethingElse() {
        assertEquals(true, ResumeRule.isStandIn(duration = 10_000, announced = 2_400_000))
        assertEquals(false, ResumeRule.isStandIn(duration = 1_300_000, announced = 2_700_000))
        // The length announced may be the wrong one: what lasts is no notice.
        assertEquals(true, ResumeRule.isStandIn(duration = 180_000, announced = 7_200_000))
        assertEquals(false, ResumeRule.isStandIn(duration = 180_001, announced = 7_200_000))
        assertEquals(false, ResumeRule.isStandIn(duration = 1_300_000, announced = 78_000_000))
        for (unknown in listOf(null, 0L)) {
            assertEquals(false, ResumeRule.isStandIn(unknown, announced = 2_400_000))
            assertEquals(false, ResumeRule.isStandIn(duration = 10_000, announced = unknown))
        }
    }

    @Test
    fun aPauseAStopAndAChangeWriteWhateverTheLastWriteWas() {
        listOf(ResumeTrigger.PAUSE, ResumeTrigger.STOP, ResumeTrigger.CHANGE).forEach {
            assertEquals(ResumeDecision.Write, decide(600_000, sinceWritten = 0, movedSince = 0, trigger = it), "$it")
        }
    }

    @Test
    fun whilePlayingItWritesOnceThirtySecondsWentByAndThePositionMovedByMoreThanTen() {
        assertEquals(ResumeDecision.Write, decide(600_000, sinceWritten = 30_000, movedSince = 10_001))
        assertEquals(ResumeDecision.Write, decide(600_000, sinceWritten = 45_000, movedSince = 40_000))
    }

    @Test
    fun whilePlayingItDoesNotWriteBeforeThirtySecondsNorForAMoveOfTenSecondsOrLess() {
        assertEquals(ResumeDecision.Nothing, decide(600_000, sinceWritten = 30_000, movedSince = 9_000))
        assertEquals(ResumeDecision.Nothing, decide(600_000, sinceWritten = 29_000, movedSince = 40_000))
        assertEquals(ResumeDecision.Nothing, decide(600_000, sinceWritten = 30_000, movedSince = 10_000))
    }

    @Test
    fun aMoveBackwardsCountsToo() {
        assertEquals(ResumeDecision.Write, decide(600_000, sinceWritten = 30_000, movedSince = -60_000))
    }

    @Test
    fun from95PercentOfTheMovieTheResumeIsClearedNeverWritten() {
        val ninetyFive = film * 95 / 100
        ResumeTrigger.entries.forEach {
            assertEquals(ResumeDecision.Clear, decide(ninetyFive, trigger = it, sinceWritten = 60_000, movedSince = 60_000), "$it at 95 %")
            assertEquals(ResumeDecision.Clear, decide(film, trigger = it), "$it at the end")
        }
        assertEquals(ResumeDecision.Write, decide(ninetyFive - 1, trigger = ResumeTrigger.PAUSE))
    }

    @Test
    fun anUnknownDurationKeepsThePositionAndNeverClearsItAsSeen() {
        listOf(null, 0L, -1L).forEach { duration ->
            assertEquals(ResumeDecision.Write, decide(9_000_000, duration, trigger = ResumeTrigger.STOP), "$duration")
            assertEquals(ResumeDecision.Write, decide(9_000_000, duration, sinceWritten = 30_000, movedSince = 20_000), "$duration")
        }
    }

    @Test
    fun underTheFloorNothingIsWrittenAndWhatWasThereIsClearedAsTheMovieIsLeftOrPaused() {
        assertEquals(ResumeDecision.Clear, decide(29_999, trigger = ResumeTrigger.STOP))
        assertEquals(ResumeDecision.Clear, decide(0, trigger = ResumeTrigger.PAUSE))
        assertEquals(ResumeDecision.Clear, decide(5_000, trigger = ResumeTrigger.CHANGE))
        assertEquals(ResumeDecision.Nothing, decide(29_999, sinceWritten = 60_000, movedSince = 60_000))
        assertEquals(ResumeDecision.Write, decide(30_000, trigger = ResumeTrigger.STOP))
    }
}
