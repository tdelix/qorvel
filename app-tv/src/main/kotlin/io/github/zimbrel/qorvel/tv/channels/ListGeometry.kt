package io.github.zimbrel.qorvel.tv.channels

import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.tv.ui.ScreenBand

/**
 * Where the parts of the list are, on a screen of 960 × 540, side by side: the band of the groups, which the main menu takes the place of, the
 * channels, then the window and the programmes of the selected one at the end. The heights of the lines are multiplied by the text scale, these
 * are not.
 */
internal object ListGeometry {
    /** That of the window: the name of the group is beside its top. */
    val TOP = 18.dp
    val BOTTOM = 26.dp

    /** Over the bar of what is ticked. */
    val SELECTION_BOTTOM = 84.dp
    val NOTICE_BOTTOM = 36.dp

    val END = 20.dp
    val WINDOW_TOP = 18.dp
    val WINDOW_GAP = 14.dp

    /** The width of the window too, which the programmes are under. */
    val PROGRAMMES_WIDTH = 368.dp

    val CHANNELS_START = ScreenBand.WIDTH + 8.dp
    val CHANNELS_WIDTH = 960.dp - CHANNELS_START - WINDOW_GAP - PROGRAMMES_WIDTH - END

    val HELP_START = ScreenBand.WIDTH + ScreenBand.HELP_GAP
    val HELP_BOTTOM = 6.dp

    /** The menus, clear of the groups and of the window. */
    val MENU_START = 240.dp
    val MENU_WIDTH = 320.dp
    val HIDDEN_START = CHANNELS_START
    val HIDDEN_WIDTH = CHANNELS_WIDTH
}
