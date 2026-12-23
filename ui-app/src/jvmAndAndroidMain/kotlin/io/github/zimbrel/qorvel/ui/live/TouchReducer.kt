package io.github.zimbrel.qorvel.ui.live

/** What the live screen shows of its controls and whether the picture fills the window. */
data class TouchState(val controls: Boolean = true, val fullscreen: Boolean = false)

/** What a finger, the Back of the system or the clock asks of the live screen. */
enum class Touch { TAP, SWIPE_NEXT, SWIPE_PREVIOUS, ENTER_FULLSCREEN, LEAVE_FULLSCREEN, BACK, CONTROLS_TIMEOUT }

/**
 * The state after a touch. [zap] is the way of the channel change it asks for (true: the next one), null for none; [leaves] is Back with
 * nothing left to close on this screen, the app then goes to the one before.
 */
data class TouchStep(val state: TouchState, val zap: Boolean? = null, val leaves: Boolean = false)

/**
 * A tap shows the controls or takes them away; a swipe zaps and shows them, which the clock then takes away; Back first leaves the
 * fullscreen, then takes the controls away, and only then leaves the screen.
 */
fun TouchState.after(touch: Touch): TouchStep = when (touch) {
    Touch.TAP -> TouchStep(copy(controls = !controls))
    Touch.SWIPE_NEXT -> TouchStep(copy(controls = true), zap = true)
    Touch.SWIPE_PREVIOUS -> TouchStep(copy(controls = true), zap = false)
    Touch.ENTER_FULLSCREEN -> TouchStep(copy(fullscreen = true, controls = false))
    Touch.LEAVE_FULLSCREEN -> TouchStep(copy(fullscreen = false, controls = true))
    Touch.BACK -> when {
        fullscreen -> TouchStep(copy(fullscreen = false, controls = true))
        controls -> TouchStep(copy(controls = false))
        else -> TouchStep(this, leaves = true)
    }
    Touch.CONTROLS_TIMEOUT -> TouchStep(copy(controls = false))
}
