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
