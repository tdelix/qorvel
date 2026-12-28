package io.github.zimbrel.qorvel.ui.live

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** How far a programme is, and what a swipe asks of the drawer. */
class ProgressTest {
    private val start = Instant.fromEpochMilliseconds(1_797_069_600_000)

    @Test
    fun itGoesFromTheStartToTheEndAndNoFurther() {
        fun at(minutes: Int) = progressAt(start, start + 60.minutes, start + minutes.minutes)
        assertEquals(listOf<Float?>(0f, 0.25f, 1f, 0f, 1f), listOf(at(0), at(15), at(60), at(-5), at(90)))
        assertNull(progressAt(start, start, start), "a programme without a length")
    }

    @Test
    fun aSwipeOpensTheDrawerTowardsTheStartOrUpAndClosesItTowardsTheEnd() {
        assertEquals(Touch.OPEN_LIST, drawerTouch(isOpen = false, along = -70f, down = 60f, enough = 64f))
        assertEquals(Touch.OPEN_LIST, drawerTouch(isOpen = false, along = 60f, down = -70f, enough = 64f))
        assertNull(drawerTouch(isOpen = false, along = -60f, down = 0f, enough = 64f))
        assertNull(drawerTouch(isOpen = false, along = 200f, down = 0f, enough = 64f))
        assertNull(drawerTouch(isOpen = false, along = 0f, down = 200f, enough = 64f))
        assertEquals(Touch.CLOSE_LIST, drawerTouch(isOpen = true, along = 70f, down = 60f, enough = 64f))
        assertNull(drawerTouch(isOpen = true, along = 70f, down = 80f, enough = 64f))
        assertNull(drawerTouch(isOpen = true, along = -200f, down = 0f, enough = 64f))
    }
}
