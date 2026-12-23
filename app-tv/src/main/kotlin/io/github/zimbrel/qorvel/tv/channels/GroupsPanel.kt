package io.github.zimbrel.qorvel.tv.channels

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors

/**
 * The column of the groups over the start of a screen, that of the list and that of the guide. It is there at once, whatever the device.
 *
 * @param hasRemote false while the main menu before it has the keys.
 * @param modifier where it is: the main menu may be before it.
 * @param bottom what is left free under the groups, for what shows over them there.
 */
@Composable
internal fun GroupsPanel(column: GroupsColumnState, level: RenderLevel, heightScale: Float, hasRemote: Boolean, modifier: Modifier = Modifier, bottom: Dp = 12.dp, hasMenu: Boolean = false) = Box(
    modifier
        .width(GROUPS_PANEL_WIDTH)
        .fillMaxHeight()
        .background(MaterialTheme.colorScheme.background)
        .drawBehind {
            val x = if (layoutDirection == LayoutDirection.Ltr) size.width - 1.dp.toPx() else 0f
            drawRect(CadranColors.HairlineStrong, Offset(x, 0f), Size(1.dp.toPx(), size.height))
        },
) {
    GroupsColumn(column, level, heightScale, hasRemote, Modifier.padding(start = 15.dp, end = 15.dp, bottom = bottom), hasMenu = hasMenu)
}

/** That of the main menu, and of the channels of the guide. */
internal val GROUPS_PANEL_WIDTH = 180.dp
