package io.github.zimbrel.qorvel.desktop

import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.awt.Toolkit
import kotlin.math.roundToInt

/** What of each screen the system leaves to the windows, the main one first. */
internal fun screens(): List<Rectangle> {
    val all = GraphicsEnvironment.getLocalGraphicsEnvironment()
    return (listOf(all.defaultScreenDevice) + all.screenDevices).distinct().map { device ->
        val screen = device.defaultConfiguration
        val kept = Toolkit.getDefaultToolkit().getScreenInsets(screen)
        screen.bounds.let { Rectangle(it.x + kept.left, it.y + kept.top, it.width - kept.left - kept.right, it.height - kept.top - kept.bottom) }
    }
}

/** The window as [state] has it, and what it was before it took the whole screen: that is what it is given back, and what is kept of it. */
internal class PlacedWindow(private val state: WindowState, private var own: WindowSize) {
    private var before = WindowPlacement.Floating

    /** The size and the place of the window by itself, neither maximised nor fullscreen. */
    val kept: WindowSize get() = own

    private val isFull get() = state.placement == WindowPlacement.Fullscreen

    /** Follows the window as the viewer moves it, until cancelled. */
    suspend fun follow() = snapshotFlow { current().takeIf { state.placement == WindowPlacement.Floating && !state.isMinimized } }.collect { if (it != null) own = it }

    private fun current(): WindowSize {
        val place = state.position
        val isKnown = place is WindowPosition.Absolute
        return WindowSize(state.size.width.value.roundToInt(), state.size.height.value.roundToInt(), if (isKnown) place.x.value.roundToInt() else null, if (isKnown) place.y.value.roundToInt() else null)
    }

    fun showFullscreen(isAsked: Boolean) {
        if (isAsked == isFull) return
        if (isAsked) {
            before = state.placement
            if (before == WindowPlacement.Floating) own = current()
            state.placement = WindowPlacement.Fullscreen
            return
        }
        val back = own
        state.placement = before
        if (before == WindowPlacement.Floating) back.giveTo(state)
    }
}

internal fun WindowSize.giveTo(state: WindowState) {
    state.size = DpSize(width.dp, height.dp)
    if (x != null && y != null) state.position = WindowPosition(x.dp, y.dp)
}
