package io.github.zimbrel.qorvel.tv.channels

import androidx.compose.ui.unit.dp

/**
 * Where the parts of the list are, on a screen of 960 × 540: its channels at the start, the window and the programmes of the selected one
 * at the end. The heights of the lines are multiplied by the text scale, these are not.
 */
internal object ListGeometry {
    val TOP = 58.dp
    val BOTTOM = 26.dp

    /** Over the bar of what is ticked. */
    val SELECTION_BOTTOM = 84.dp
    val NOTICE_BOTTOM = 36.dp

    val CHANNELS_START = 28.dp
    val CHANNELS_WIDTH = 440.dp

    /** The end of the channels, before the window: what the open column of the groups darkens. */
    val VEIL_WIDTH = 480.dp

    /** The width of the window too, which the programmes are under. */
    val PROGRAMMES_WIDTH = 440.dp
    val END = 20.dp
    val WINDOW_TOP = 18.dp
    val WINDOW_GAP = 14.dp

    val HELP_START = 36.dp
    val HELP_BOTTOM = 6.dp

    /** From the edge of the open column to what is written beside it. */
    val PANEL_GAP = 15.dp

    /** The menus, clear of the open column. */
    val MENU_START = 300.dp
    val MENU_WIDTH = 320.dp
    val HIDDEN_START = 230.dp
    val HIDDEN_WIDTH = 440.dp
}
