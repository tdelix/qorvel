package io.github.zimbrel.qorvel.ui.live

/**
 * What the live screen shows of its controls and whether the picture fills the window. [list] is the drawer of the channels over the picture
 * of a phone held sideways, whose picture fills the window whatever [fullscreen] says.
 */
data class TouchState(val controls: Boolean = true, val fullscreen: Boolean = false, val list: Boolean = false)

/** What a finger, a key, the Back of the system or the clock asks of the live screen. */
enum class Touch { TAP, ENTER_FULLSCREEN, LEAVE_FULLSCREEN, BACK, CONTROLS_TIMEOUT, SHOW_CONTROLS, OPEN_LIST, CLOSE_LIST }

/** The state after a touch. [leaves] is Back with nothing left to close on this screen, the app then goes to the one before. */
data class TouchStep(val state: TouchState, val leaves: Boolean = false)

/**
 * The drawer of the channels goes first, by a tap beside it or by Back. A tap shows the controls or takes them away; Back first leaves the
 * fullscreen, then the screen: out of the fullscreen the controls have their own line, there is nothing over the picture to take away.
 */
fun TouchState.after(touch: Touch): TouchStep = when (touch) {
    Touch.TAP -> if (list) TouchStep(closed()) else TouchStep(copy(controls = !controls))
    Touch.ENTER_FULLSCREEN -> TouchStep(copy(fullscreen = true, controls = false))
    Touch.LEAVE_FULLSCREEN -> TouchStep(copy(fullscreen = false, controls = true))
    Touch.BACK -> if (list) TouchStep(closed()) else if (fullscreen) TouchStep(copy(fullscreen = false, controls = true)) else TouchStep(this, leaves = true)
    Touch.CONTROLS_TIMEOUT -> TouchStep(copy(controls = false))
    // Under the drawer there are none.
    Touch.SHOW_CONTROLS -> TouchStep(if (list) this else copy(controls = true))
    Touch.OPEN_LIST -> TouchStep(copy(list = true, controls = false))
    Touch.CLOSE_LIST -> TouchStep(if (list) closed() else this)
}

/** The picture alone, the drawer of the channels away. */
private fun TouchState.closed() = copy(list = false, controls = false)
