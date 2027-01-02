package io.github.zimbrel.qorvel.ui.live

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TouchReducerTest {
    @Test
    fun aTapShowsTheControlsOrTakesThemAway() {
        val shown = TouchState(controls = true)
        assertFalse(shown.after(Touch.TAP).state.controls)
        assertTrue(shown.after(Touch.TAP).state.let { TouchState(false).after(Touch.TAP).state.controls })
    }

    /** Where a key acts on what they show; the drawer has the place. */
    @Test
    fun aKeyShowsTheControlsAndLeavesThemThere() {
        assertTrue(TouchState(controls = false, fullscreen = true).after(Touch.SHOW_CONTROLS).state == TouchState(controls = true, fullscreen = true))
        assertTrue(TouchState(controls = true).after(Touch.SHOW_CONTROLS).state.controls)
        val open = TouchState(controls = false, list = true)
        assertEquals(open, open.after(Touch.SHOW_CONTROLS).state)
    }

    @Test
    fun theClockTakesTheControlsAway() {
        assertFalse(TouchState().after(Touch.CONTROLS_TIMEOUT).state.controls)
    }

    @Test
    fun backLeavesTheFullscreenFirstThenTheScreen() {
        val first = TouchState(controls = false, fullscreen = true).after(Touch.BACK)
        assertFalse(first.state.fullscreen)
        assertFalse(first.leaves)
        assertTrue(first.state.controls)
        assertTrue(first.state.after(Touch.BACK).leaves, "nothing is over the picture any more: one press is enough")
    }

    @Test
    fun backFromTheScreenAsItOpensLeavesIt() {
        assertTrue(TouchState().after(Touch.BACK).leaves)
    }

    @Test
    fun theFullscreenHidesTheControlsAndLeavingItBringsThemBack() {
        val full = TouchState().after(Touch.ENTER_FULLSCREEN).state
        assertTrue(full.fullscreen && !full.controls)
        val back = full.after(Touch.LEAVE_FULLSCREEN).state
        assertTrue(!back.fullscreen && back.controls)
    }

    @Test
    fun theDrawerOfTheChannelsOpensInPlaceOfTheControls() {
        assertEquals(TouchStep(TouchState(controls = false, list = true)), TouchState(controls = true).after(Touch.OPEN_LIST))
    }

    @Test
    fun aTouchOnThePictureOrBackClosesTheDrawerAndNothingElse() {
        val open = TouchState(controls = false, fullscreen = true, list = true)
        val closed = open.copy(list = false)
        listOf(Touch.TAP, Touch.CLOSE_LIST, Touch.BACK).forEach { assertEquals(TouchStep(closed), open.after(it), "$it") }
    }

    @Test
    fun closingADrawerThatIsNotOpenChangesNothing() {
        assertEquals(TouchStep(TouchState()), TouchState().after(Touch.CLOSE_LIST))
    }
}
