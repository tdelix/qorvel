package io.github.zimbrel.qorvel.tv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

/**
 * The arrow to the start of the line, Left most often, as a way back from where it leads nowhere else: [goesOn] takes it there first, and
 * returns false when nothing is.
 *
 * It acts as the key is let go, and only on a press that began here: held, it goes up one level alone, and the screen that comes back has
 * none of its repeats.
 */
internal class StepBack(private val arrow: Key, private val goesOn: () -> Boolean, private val onBack: () -> Unit) {

    private var isDown = false

    /**
     * For [androidx.compose.ui.input.key.onKeyEvent].
     *
     * @param isAtTheStart nothing is on that side, whatever [goesOn] would find there.
     */
    fun onKey(event: KeyEvent, isAtTheStart: Boolean = false): Boolean {
        if (event.key != arrow) return false
        if (event.type == KeyEventType.KeyDown) {
            if (event.nativeKeyEvent.repeatCount == 0) {
                isDown = isAtTheStart || !goesOn()
                return true
            }
            return isDown
        }
        val began = isDown
        isDown = false
        if (began && event.type == KeyEventType.KeyUp && !event.nativeKeyEvent.isCanceled) onBack()
        return began
    }
}

@Composable
internal fun rememberStepBack(onBack: () -> Unit): StepBack = rememberStepBack(goesOn = { false }, onBack = onBack)

/** @param goesOn takes the arrow where it leads first, if anywhere. */
@Composable
internal fun rememberStepBack(goesOn: () -> Boolean, onBack: () -> Unit): StepBack {
    val arrow = if (LocalLayoutDirection.current == LayoutDirection.Ltr) Key.DirectionLeft else Key.DirectionRight
    val back by rememberUpdatedState(onBack)
    val on by rememberUpdatedState(goesOn)
    return remember(arrow) { StepBack(arrow, goesOn = { on() }) { back() } }
}

/** The same from among what can have the focus: the arrow goes to what is on its side first. */
@Composable
internal fun rememberStepBackPast(onBack: () -> Unit): StepBack {
    val isLeft = LocalLayoutDirection.current == LayoutDirection.Ltr
    val focus = LocalFocusManager.current
    val back by rememberUpdatedState(onBack)
    return remember(isLeft, focus) {
        StepBack(
            if (isLeft) Key.DirectionLeft else Key.DirectionRight,
            goesOn = { focus.moveFocus(if (isLeft) FocusDirection.Left else FocusDirection.Right) },
        ) { back() }
    }
}

/** That of the dialog around, for a field, which keeps the arrows to itself: it hands over those that lead nowhere in it. */
internal val LocalStepBack = staticCompositionLocalOf<StepBack?> { null }
