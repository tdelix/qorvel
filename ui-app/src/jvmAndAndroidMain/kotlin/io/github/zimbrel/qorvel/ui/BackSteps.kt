package io.github.zimbrel.qorvel.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.rememberUpdatedState

/** What the system's Back closes within a screen before the screen itself, the last opened first. Where the device has no Back, nothing asks it. */
class BackSteps {
    private val steps = mutableStateListOf<() -> Unit>()

    /** Whether Back has something to close, read as a state. */
    val isOpen: Boolean get() = steps.isNotEmpty()

    /** Closes the last opened; false when nothing is open. */
    fun back(): Boolean {
        steps.lastOrNull()?.invoke() ?: return false
        return true
    }

    private val leavings = mutableStateListOf<(() -> Unit) -> Unit>()

    /** Goes elsewhere by [go]: at once, or when the user says so where something of the screen would be lost by it, and never if they stay. */
    fun leave(go: () -> Unit) {
        val asks = leavings.lastOrNull() ?: return go()
        asks(go)
    }

    internal fun asked(asks: (() -> Unit) -> Unit) {
        leavings += asks
    }

    internal fun askedNoMore(asks: (() -> Unit) -> Unit) {
        leavings -= asks
    }

    internal fun open(close: () -> Unit) {
        steps += close
    }

    internal fun closed(close: () -> Unit) {
        steps -= close
    }
}

/** Those of the screen around, null where nothing gives any. */
val LocalBackSteps = compositionLocalOf<BackSteps?> { null }

/** While [isOpen], the system's Back does [close] rather than leave the screen. */
@Composable
internal fun BackStep(isOpen: Boolean, close: () -> Unit) {
    val steps = LocalBackSteps.current ?: return
    if (!isOpen) return
    val latest by rememberUpdatedState(close)
    DisposableEffect(steps) {
        val step = { latest() }
        steps.open(step)
        onDispose { steps.closed(step) }
    }
}

/** While it is there, [ask] gets each way out of the screen by [BackSteps.leave], to take at once or later. */
@Composable
internal fun LeaveStep(ask: (go: () -> Unit) -> Unit) {
    val steps = LocalBackSteps.current ?: return
    val latest by rememberUpdatedState(ask)
    DisposableEffect(steps) {
        val asks: (() -> Unit) -> Unit = { latest(it) }
        steps.asked(asks)
        onDispose { steps.askedNoMore(asks) }
    }
}
