package io.github.zimbrel.qorvel.tv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics

/**
 * What the keys do on lines that a cursor goes through, the focus of the system staying on the screen itself: a screen reader that keeps OK
 * for itself asks the line for it.
 *
 * @param onStep Up when it is negative, else Down, that many times.
 * @param onOk null where the lines say by themselves what OK does.
 * @param onHeld OK held down.
 */
internal class LineKeys(val onOk: (() -> Unit)?, val onHeld: (() -> Unit)? = null, val onStep: (by: Int) -> Unit = {})

/** None where the lines have nothing to be asked for. */
internal val LocalLineKeys = staticCompositionLocalOf<LineKeys?> { null }

/** The same one from one composition to the next, for the lines not to be composed again with it. */
@Composable
internal fun rememberLineKeys(onOk: (() -> Unit)?, onHeld: (() -> Unit)? = null, onStep: (by: Int) -> Unit = {}): LineKeys {
    val ok by rememberUpdatedState(onOk)
    val held by rememberUpdatedState(onHeld)
    val step by rememberUpdatedState(onStep)
    return remember(onOk != null, onHeld != null) {
        LineKeys(if (onOk != null) ({ ok?.invoke() }) else null, if (onHeld != null) ({ held?.invoke() }) else null) { step(it) }
    }
}

/** [keys] on the line that is [by] lines after the one the remote is on: it goes there first. */
internal fun SemanticsPropertyReceiver.actOn(keys: LineKeys, by: Int = 0, isHeldToo: Boolean = true) {
    keys.onOk?.let { ok -> onClick { go(keys, by); ok(); true } }
    keys.onHeld?.takeIf { isHeldToo }?.let { held -> onLongClick { go(keys, by); held(); true } }
}

private fun go(keys: LineKeys, by: Int) {
    if (by != 0) keys.onStep(by)
}

/** [actOn] with the keys of the screen it is on. */
@Composable
internal fun Modifier.actsAt(by: Int = 0, isHeldToo: Boolean = true): Modifier {
    val keys = LocalLineKeys.current ?: return this
    return semantics { actOn(keys, by, isHeldToo) }
}
