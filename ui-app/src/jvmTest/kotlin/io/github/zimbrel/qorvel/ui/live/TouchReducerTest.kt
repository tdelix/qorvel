package io.github.zimbrel.qorvel.ui.live

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TouchReducerTest {
    @Test
    fun aTapShowsTheControlsOrTakesThemAway() {
        val shown = TouchState(controls = true)
        assertFalse(shown.after(Touch.TAP).state.controls)
        assertTrue(shown.after(Touch.TAP).state.let { TouchState(false).after(Touch.TAP).state.controls })
    }

    @Test
    fun aSwipeZapsInItsWayAndShowsTheControls() {
        val hidden = TouchState(controls = false)
        assertEquals(true, hidden.after(Touch.SWIPE_NEXT).zap)
        assertEquals(false, hidden.after(Touch.SWIPE_PREVIOUS).zap)
        assertTrue(hidden.after(Touch.SWIPE_NEXT).state.controls)
        assertNull(hidden.after(Touch.TAP).zap)
    }

    @Test
    fun theClockTakesTheControlsAway() {
        assertFalse(TouchState().after(Touch.CONTROLS_TIMEOUT).state.controls)
    }

    @Test
    fun backLeavesTheFullscreenFirstThenTheControlsThenTheScreen() {
        var state = TouchState(controls = false, fullscreen = true)
        val first = state.after(Touch.BACK)
        assertFalse(first.state.fullscreen)
        assertFalse(first.leaves)
        state = first.state
        assertTrue(state.controls)
        val second = state.after(Touch.BACK)
        assertFalse(second.state.controls)
        assertFalse(second.leaves)
        assertTrue(second.state.after(Touch.BACK).leaves)
    }

    @Test
    fun theFullscreenHidesTheControlsAndLeavingItBringsThemBack() {
        val full = TouchState().after(Touch.ENTER_FULLSCREEN).state
        assertTrue(full.fullscreen && !full.controls)
        val back = full.after(Touch.LEAVE_FULLSCREEN).state
        assertTrue(!back.fullscreen && back.controls)
    }
}
