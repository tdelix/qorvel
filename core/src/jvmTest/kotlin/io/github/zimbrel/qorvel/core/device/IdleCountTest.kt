package io.github.zimbrel.qorvel.core.device

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The time something plays with nobody at the remote, on a clock the test gives. */
class IdleCountTest {

    private val start = 1_000.seconds

    private fun playing(): IdleCount = IdleCount(start).also { it.run(start) }

    @Test
    fun underTheLimitItWaitsForWhatIsLeft() {
        val count = playing()
        assertEquals(IdleStep.Wait(1.hours), count.step(start, 1.hours))
        assertEquals(IdleStep.Wait(20.minutes), count.step(start + 40.minutes, 1.hours))
    }

    @Test
    fun atTheLimitItWarnsForAMinuteThenStops() {
        val count = playing()
        assertEquals(IdleStep.Warn(1.minutes), count.step(start + 1.hours, 1.hours))
        assertEquals(IdleStep.Warn(30.seconds), count.step(start + 1.hours + 30.seconds, 1.hours))
        assertEquals(IdleStep.Stop, count.step(start + 1.hours + 1.minutes, 1.hours))
        assertEquals(IdleStep.Stop, count.step(start + 3.hours, 1.hours))
    }

    @Test
    fun whatIsHeldDoesNotCountAndTheCountGoesOnFromWhereItWas() {
        val count = playing()
        count.hold(start + 30.minutes)
        // A pause, a failure: the picture is still.
        assertEquals(IdleStep.Wait(30.minutes), count.step(start + 2.hours, 1.hours))
        count.run(start + 2.hours)
        assertEquals(IdleStep.Wait(10.minutes), count.step(start + 2.hours + 20.minutes, 1.hours))
        // Held twice, run twice: each says the same.
        count.run(start + 2.hours + 20.minutes)
        assertEquals(IdleStep.Wait(10.minutes), count.step(start + 2.hours + 20.minutes, 1.hours))
    }

    @Test
    fun nothingCountsBeforeItRuns() {
        val count = IdleCount(start)
        assertEquals(IdleStep.Wait(1.hours), count.step(start + 5.hours, 1.hours))
    }

    @Test
    fun aKeyStartsTheCountAgain() {
        val count = playing()
        val pressed = start + 59.minutes + 50.seconds
        count.reset(pressed)
        assertEquals(IdleStep.Wait(1.hours), count.step(pressed, 1.hours))
        assertEquals(IdleStep.Wait(10.seconds), count.step(pressed + 59.minutes + 50.seconds, 1.hours))
    }

    @Test
    fun aLimitChangedHoldsAtOnceFromTheLastKey() {
        val count = playing()
        assertEquals(IdleStep.Wait(2.hours), count.step(start + 2.hours, 4.hours))
        assertEquals(IdleStep.Warn(1.minutes), count.step(start + 2.hours, 2.hours))
        assertEquals(IdleStep.Warn(30.seconds), count.step(start + 2.hours + 30.seconds, 2.hours))
        assertEquals(IdleStep.Wait(1.hours - 30.seconds), count.step(start + 2.hours + 30.seconds, 3.hours))
    }

    /** Lowered past what was counted, as a delay changed meanwhile: the warning still has its minute. */
    @Test
    fun playbackNeverStopsWithoutItsMinuteOfWarning() {
        val count = playing()
        assertEquals(IdleStep.Wait(2.hours), count.step(start + 2.hours, 4.hours))
        assertEquals(IdleStep.Warn(1.minutes), count.step(start + 2.hours, 1.hours))
        assertEquals(IdleStep.Warn(1.seconds), count.step(start + 2.hours + 59.seconds, 1.hours))
        assertEquals(IdleStep.Stop, count.step(start + 2.hours + 1.minutes, 1.hours))
        // Once a key started it again, the limit counts as usual.
        count.reset(start + 3.hours)
        assertEquals(IdleStep.Warn(1.minutes), count.step(start + 4.hours, 1.hours))
    }
}
