package io.github.zimbrel.qorvel.core.device

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StartupDialTest {

    @Test
    fun nothingIsLitNorDueWhileTheRenderLevelIsUnknown() {
        val dial = StartupDial()

        assertEquals(0, dial.lit(null, nowMs = 1_000))
        assertNull(dial.untilNext(null, nowMs = 1_000), "nothing to animate before the level says whether to")
    }

    @Test
    fun aTickLightsEvery45MsFromTheFirstReadingWithALevel() {
        val dial = StartupDial()
        // The level is read later than the first frame: the count starts there, not before.
        dial.lit(null, nowMs = 100)

        assertEquals(1, dial.lit(RenderLevel.STANDARD, nowMs = 500))
        assertEquals(45L, dial.untilNext(RenderLevel.STANDARD, nowMs = 500))
        assertEquals(1, dial.lit(RenderLevel.STANDARD, nowMs = 544))
        assertEquals(1L, dial.untilNext(RenderLevel.STANDARD, nowMs = 544))
        assertEquals(6, dial.lit(RenderLevel.STANDARD, nowMs = 500 + 5 * 45))
        assertEquals(24, dial.lit(RenderLevel.RICH, nowMs = 500 + 23 * 45))
        assertEquals(24, dial.lit(RenderLevel.RICH, nowMs = 60_000), "it plays once: a long opening keeps it full")
    }

    @Test
    fun theLightRenderShowsTheWholeDialAtOnce() {
        val dial = StartupDial()

        assertEquals(24, dial.lit(RenderLevel.LIGHT, nowMs = 0))
        assertNull(dial.untilNext(RenderLevel.LIGHT, nowMs = 0))
    }

    @Test
    fun nothingIsDueOnceAllTicksAreLit() {
        val dial = StartupDial()
        dial.lit(RenderLevel.STANDARD, nowMs = 0)

        assertNull(dial.untilNext(RenderLevel.STANDARD, nowMs = 23 * 45))
    }

    @Test
    fun theFirstScreenEndsItBeforeTheLastTick() {
        val dial = StartupDial()
        dial.lit(RenderLevel.STANDARD, nowMs = 0)
        assertEquals(2, dial.lit(RenderLevel.STANDARD, nowMs = 45))
        assertFalse(dial.isOver)

        dial.finish()

        // No further frame is asked for, and the next tick never comes: the dial adds no time to the opening.
        assertTrue(dial.isOver)
        assertNull(dial.untilNext(RenderLevel.STANDARD, nowMs = 2 * 45))
        assertEquals(2, dial.lit(RenderLevel.STANDARD, nowMs = 2 * 45))
    }
}
