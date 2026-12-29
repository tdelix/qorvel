package io.github.zimbrel.qorvel.core.device

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SlowFrameTallyTest {

    private fun tally(vararg intervalsNanos: Long): SlowFrameTally {
        val tally = SlowFrameTally()
        var time = START
        tally.record(time)
        for (interval in intervalsNanos) {
            time += interval
            tally.record(time)
        }
        return tally
    }

    @Test
    fun framesAtSixtyHertzAreNeverSlow() {
        assertEquals(0.0, tally(*LongArray(10) { FRAME_NANOS }).slowShare())
    }

    @Test
    fun anIntervalAboveTwoFramesIsSlowAndOneOfExactlyTwoFramesIsNot() {
        assertEquals(0.5, tally(SlowFrameTally.SLOW_FRAME_NANOS + 1, FRAME_NANOS).slowShare())
        assertEquals(0.0, tally(SlowFrameTally.SLOW_FRAME_NANOS, FRAME_NANOS).slowShare())
    }

    @Test
    fun theShareIsSlowIntervalsOverAllIntervals() {
        val slow = 50_000_000L
        assertEquals(0.25, tally(slow, FRAME_NANOS, FRAME_NANOS, FRAME_NANOS).slowShare())
    }

    @Test
    fun withoutTwoFramesThereIsNoShare() {
        assertNull(SlowFrameTally().slowShare())
        assertNull(tally().slowShare())
    }

    @Test
    fun theSlowThresholdIsTwiceSixteenPointSevenMilliseconds() {
        assertEquals(33_400_000L, SlowFrameTally.SLOW_FRAME_NANOS)
    }

    private companion object {
        const val START = 1_000_000_000L
        const val FRAME_NANOS = 16_700_000L
    }
}
