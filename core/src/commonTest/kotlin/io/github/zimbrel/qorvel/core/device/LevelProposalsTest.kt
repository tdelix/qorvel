package io.github.zimbrel.qorvel.core.device

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

class LevelProposalsTest {

    private class Steady(var at: Instant = Instant.fromEpochSeconds(1_800_000_000)) : Clock {
        override fun now(): Instant = at
    }

    private val clock = Steady()
    private val proposals = LevelProposals(clock).apply { setLevel(RenderLevel.STANDARD) }

    /** Frames of one window of 30 s, from [start] on, [janky] of [frames] of them janks. */
    private fun LevelProposals.window(start: Long, frames: Int = 300, janky: Int = 60) {
        repeat(frames) { onFrame(it < janky, start + it * 90L) }
    }

    /** [count] windows in a row, the last one closed by the first frame of the next. */
    private fun LevelProposals.windows(count: Int, janky: Int, from: Long = 0): Long {
        var start = from
        repeat(count) {
            window(start, janky = janky)
            start += JankPolicy.WINDOW_MILLIS
        }
        onFrame(false, start)
        return start
    }

    private suspend fun LevelProposals.waiting() = proposal.first()

    @Test
    fun theThresholdIsWrittenDown() {
        assertEquals(30_000L, JankPolicy.WINDOW_MILLIS)
        assertEquals(150, JankPolicy.MIN_FRAMES_PER_WINDOW)
        assertEquals(0.10, JankPolicy.JANKY_FRAME_SHARE)
        assertEquals(3, JankPolicy.JANKY_WINDOWS_TO_PROPOSE)
        assertEquals(5, JankPolicy.RECENT_WINDOWS)
        assertEquals(7.days, JankPolicy.SLEEP_AFTER_REFUSAL)
    }

    @Test
    fun threeStutteringWindowsProposeTheLevelBelow() = runTest {
        proposals.windows(3, janky = 60)

        assertEquals(LevelProposal(RenderLevel.STANDARD, RenderLevel.LIGHT), proposals.waiting())
    }

    @Test
    fun twoStutteringWindowsProposeNothing() = runTest {
        proposals.windows(2, janky = 60)

        assertNull(proposals.waiting())
    }

    @Test
    fun theRichLevelIsOfferedTheStandardOne() = runTest {
        proposals.setLevel(RenderLevel.RICH)
        proposals.windows(3, janky = 60)

        assertEquals(LevelProposal(RenderLevel.RICH, RenderLevel.STANDARD), proposals.waiting())
    }

    @Test
    fun repeatedMeansThreeOutOfTheLastFiveNotThreeInARow() = runTest {
        var start = 0L
        listOf(60, 0, 60, 0, 60).forEach { janky ->
            proposals.window(start, janky = janky)
            start += JankPolicy.WINDOW_MILLIS
        }
        assertNull(proposals.waiting())
        proposals.onFrame(false, start)

        assertEquals(RenderLevel.LIGHT, proposals.waiting()?.to)
    }

    @Test
    fun aWindowAtTheShareOrBelowNorOneWithTooFewFramesCounts() = runTest {
        // Exactly 10 % janks is not more than 10 %.
        proposals.windows(4, janky = 30)
        assertNull(proposals.waiting())
        // A screen hardly drawn says nothing, whatever its janks.
        var start = 10 * JankPolicy.WINDOW_MILLIS
        repeat(6) {
            proposals.window(start, frames = JankPolicy.MIN_FRAMES_PER_WINDOW - 1, janky = JankPolicy.MIN_FRAMES_PER_WINDOW - 1)
            start += JankPolicy.WINDOW_MILLIS
        }
        proposals.onFrame(false, start)
        assertNull(proposals.waiting())
    }

    @Test
    fun nothingIsProposedAtTheLightestLevelAndNoFrameIsWanted() = runTest {
        proposals.setLevel(RenderLevel.LIGHT)

        assertFalse(proposals.isWanted())
        proposals.windows(6, janky = 200)
        assertNull(proposals.waiting())
    }

    @Test
    fun nothingIsProposedWhileSomethingPlaysAndNoFrameIsWanted() = runTest {
        proposals.setPlaying(true)

        assertFalse(proposals.isWanted())
        assertFalse(proposals.wanted.first())
        proposals.windows(6, janky = 200)
        assertNull(proposals.waiting())

        proposals.setPlaying(false)
        assertTrue(proposals.isWanted())
    }

    @Test
    fun framesBeforeAPlaybackDoNotJoinTheOnesAfterIt() = runTest {
        proposals.windows(2, janky = 60)
        proposals.setPlaying(true)
        proposals.setPlaying(false)
        proposals.windows(1, janky = 60, from = 10 * JankPolicy.WINDOW_MILLIS)

        assertNull(proposals.waiting())
    }

    @Test
    fun aProposalWaitsForItsAnswerWhateverComesAfterAndAPlaybackDoesNotAnswerIt() = runTest {
        proposals.windows(3, janky = 60)
        val waiting = proposals.waiting()

        proposals.setPlaying(true)
        proposals.windows(8, janky = 200, from = 20 * JankPolicy.WINDOW_MILLIS)
        proposals.setPlaying(false)

        assertEquals(waiting, proposals.waiting())
        assertFalse(proposals.isWanted())
    }

    @Test
    fun aProposalMadeOverAnotherLevelIsForgotten() = runTest {
        proposals.windows(3, janky = 60)

        proposals.setLevel(RenderLevel.LIGHT)

        assertNull(proposals.waiting())
    }

    @Test
    fun acceptingGivesTheProposalOnceAndTheCountStartsAgain() = runTest {
        val end = proposals.windows(3, janky = 60)

        assertEquals(LevelProposal(RenderLevel.STANDARD, RenderLevel.LIGHT), proposals.accept())
        assertNull(proposals.accept())
        assertNull(proposals.waiting())
        proposals.setLevel(RenderLevel.RICH)
        proposals.windows(2, janky = 60, from = end + 1_000)
        assertNull(proposals.waiting())
    }

    @Test
    fun aRefusalSleepsAWeekThenProposalsComeBack() = runTest {
        proposals.windows(3, janky = 60)

        val until = proposals.refuse()

        assertEquals(clock.at + 7.days, until)
        assertNull(proposals.waiting())
        assertFalse(proposals.isWanted())
        proposals.windows(6, janky = 200, from = 40 * JankPolicy.WINDOW_MILLIS)
        assertNull(proposals.waiting())

        clock.at += 7.days - 1.milliseconds
        assertFalse(proposals.isWanted())
        clock.at += 1.milliseconds
        assertTrue(proposals.isWanted())
        proposals.windows(3, janky = 60, from = 100 * JankPolicy.WINDOW_MILLIS)
        assertEquals(RenderLevel.LIGHT, proposals.waiting()?.to)
    }

    @Test
    fun aRefusalKeptForALaterLaunchStillSleepsAndAPastOneDoesNot() = runTest {
        proposals.sleepUntil(clock.at - 1.milliseconds)
        assertTrue(proposals.isWanted())

        proposals.sleepUntil(clock.at + 3.days)
        assertFalse(proposals.isWanted())
        proposals.windows(6, janky = 200)
        assertNull(proposals.waiting())
    }

    @Test
    fun noLevelKnownYetMeansNoFrameIsWanted() {
        assertFalse(LevelProposals(clock).isWanted())
    }
}
