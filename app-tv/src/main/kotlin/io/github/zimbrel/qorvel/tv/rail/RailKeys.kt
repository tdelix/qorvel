package io.github.zimbrel.qorvel.tv.rail

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.LayoutDirection

/** What a key is to the rail and to the pages it leads to. */
internal enum class RailKey { UP, DOWN, OK, EDGE, SCREEN }

/** Right to left, the rail is on the right: each arrow goes to what it points at, [RailKey.EDGE] out of the app and [RailKey.SCREEN] into it. */
internal fun railKeyOf(key: Key, direction: LayoutDirection): RailKey? = when (key) {
    Key.DirectionUp -> RailKey.UP
    Key.DirectionDown -> RailKey.DOWN
    Key.DirectionLeft -> if (direction == LayoutDirection.Ltr) RailKey.EDGE else RailKey.SCREEN
    Key.DirectionRight -> if (direction == LayoutDirection.Ltr) RailKey.SCREEN else RailKey.EDGE
    Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.ButtonA -> RailKey.OK
    else -> null
}

/**
 * One press, one level: Up and Down move as the key goes down, repeats included; the others lead elsewhere, and only as the key is let go, if it
 * went down here. What is left of the press that opened the rail does nothing in it, and where it leads has none of the repeats.
 */
internal class RailPresses(private val onMove: (offset: Int, isHeld: Boolean) -> Unit, private val onPress: (RailKey) -> Unit) {

    private var down: Key? = null

    /** For [androidx.compose.ui.input.key.onPreviewKeyEvent]: no arrow is left to the search for a focus, which would find the screen under the rail. */
    fun onKey(event: KeyEvent, direction: LayoutDirection): Boolean {
        val key = railKeyOf(event.key, direction) ?: return false
        if (event.type == KeyEventType.KeyDown) {
            val isHeld = event.nativeKeyEvent.repeatCount > 0
            if (!isHeld) down = event.key
            if (down == event.key) {
                if (key == RailKey.UP) onMove(-1, isHeld)
                if (key == RailKey.DOWN) onMove(1, isHeld)
            }
        } else if (event.type == KeyEventType.KeyUp) {
            val began = down == event.key
            down = null
            if (began && !event.nativeKeyEvent.isCanceled && key != RailKey.UP && key != RailKey.DOWN) onPress(key)
        }
        return true
    }
}
