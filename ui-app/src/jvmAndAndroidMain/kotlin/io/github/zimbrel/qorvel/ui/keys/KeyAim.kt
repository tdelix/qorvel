package io.github.zimbrel.qorvel.ui.keys

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned

/** Whether the viewer goes about with the keys: what has the focus is then shown, and what opens takes it. A press of the mouse ends it. */
@Stable
class KeyAim {
    var isOn by mutableStateOf(false)
}

/** That of the window; never on where nothing follows the keys. */
val LocalKeyAim = staticCompositionLocalOf { KeyAim() }

/** Where an arrow goes, as it is drawn on the key; null for any other key. */
val KeyEvent.arrow: FocusDirection?
    get() = when (key) {
        Key.DirectionUp -> FocusDirection.Up
        Key.DirectionDown -> FocusDirection.Down
        Key.DirectionLeft -> FocusDirection.Left
        Key.DirectionRight -> FocusDirection.Right
        else -> null
    }

/** The arrows go from one thing to another within what is over the window, where nothing else follows them. */
internal fun Modifier.arrows(focus: FocusManager): Modifier = onKeyEvent { event ->
    val to = event.arrow ?: return@onKeyEvent false
    if (event.type == KeyEventType.KeyDown) focus.moveFocus(to)
    true
}

/** The last press of a mouse, until it is released: where it was in the window, and the keys held with it. Nothing of a finger is noted. */
internal class MousePress {
    var at: Offset? = null
        private set
    var ticks = false
        private set
    var extends = false
        private set
    private var place: LayoutCoordinates? = null

    private fun forget() {
        at = null
        ticks = false
        extends = false
    }

    fun noted(modifier: Modifier): Modifier = modifier.onGloballyPositioned { place = it }.onPreviewKeyEvent { forget(); false }.pointerInput(this) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.Press) {
                    forget()
                    val press = event.changes.firstOrNull { it.type == PointerType.Mouse } ?: continue
                    at = place?.takeIf { it.isAttached }?.localToWindow(press.position)
                    ticks = event.keyboardModifiers.isCtrlPressed || event.keyboardModifiers.isMetaPressed
                    extends = event.keyboardModifiers.isShiftPressed
                } else if (event.type == PointerEventType.Release) {
                    // Once what was clicked has heard of it.
                    awaitPointerEvent(PointerEventPass.Final)
                    forget()
                }
            }
        }
    }
}
