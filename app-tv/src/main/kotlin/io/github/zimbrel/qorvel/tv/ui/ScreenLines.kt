package io.github.zimbrel.qorvel.tv.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ListItem
import androidx.tv.material3.ListItemColors
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.tv.channels.MOVING_EDGE
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.CadranRadius
import io.github.zimbrel.qorvel.tv.ui.theme.cadranFocusColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle

/** A column the remote leaves by its sides alone; it scrolls where large texts need more room. */
@Composable
internal fun LineColumn(modifier: Modifier, content: @Composable () -> Unit) = Column(
    modifier
        .padding(top = LINES_TOP, bottom = 34.dp)
        .focusProperties { onExit = { if (requestedFocusDirection == FocusDirection.Up || requestedFocusDirection == FocusDirection.Down) cancelFocusChange() } }
        .focusGroup()
        .verticalScroll(rememberScrollState()),
    verticalArrangement = Arrangement.spacedBy(6.dp),
) { content() }

/**
 * One line the remote can reach; [isSelected] says that what shows beside it is its own, [isMoving] that the arrows move it, or
 * that a menu they go through is open on it, and [isTrouble] that [about] says what is wrong: in red, but under the remote,
 * on whose colour it could not be read.
 */
@Composable
internal fun ScreenLine(level: RenderLevel, isSelected: Boolean, onClick: () -> Unit, modifier: Modifier, title: String, about: String? = null, value: String? = null, isMoving: Boolean = false, isTrouble: Boolean = false) {
    val interactions = remember { MutableInteractionSource() }
    val isFocused by interactions.collectIsFocusedAsState()
    val aboutColor = if (isTrouble && !isFocused) MaterialTheme.colorScheme.error else Color.Unspecified
    val corner = RoundedCornerShape(if (level == RenderLevel.LIGHT) 0.dp else CadranRadius.RowMax)
    ListItem(
        selected = isSelected,
        onClick = onClick,
        headlineContent = { Text(title, style = cadranTitle(15.sp)) },
        supportingContent = about?.let { { Text(it, color = aboutColor, style = cadranText(12.sp)) } },
        trailingContent = value?.let { { Text(it, style = cadranText(13.sp)) } },
        modifier = if (isMoving) modifier.border(MOVING_EDGE, MaterialTheme.colorScheme.primary, corner) else modifier,
        colors = if (isMoving) movingColors() else lineColors(),
        shape = ListItemDefaults.shape(corner),
        // It would be cut by the edge of its column.
        scale = ListItemDefaults.scale(focusedScale = 1f),
        interactionSource = interactions,
    )
}

/** Those of a group of the list on its way: the edge says that it moves. */
@Composable
private fun movingColors(): ListItemColors = ListItemDefaults.colors(
    containerColor = CadranColors.SurfaceActive,
    contentColor = MaterialTheme.colorScheme.primary,
    focusedContainerColor = CadranColors.SurfaceActive,
    focusedContentColor = MaterialTheme.colorScheme.primary,
    pressedContainerColor = CadranColors.SurfaceActive,
    pressedContentColor = MaterialTheme.colorScheme.primary,
    selectedContainerColor = CadranColors.SurfaceActive,
    selectedContentColor = MaterialTheme.colorScheme.primary,
    focusedSelectedContainerColor = CadranColors.SurfaceActive,
    focusedSelectedContentColor = MaterialTheme.colorScheme.primary,
    pressedSelectedContainerColor = CadranColors.SurfaceActive,
    pressedSelectedContentColor = MaterialTheme.colorScheme.primary,
)

/** Those of the list of the channels: the accent alone says where the remote is. */
@Composable
private fun lineColors(): ListItemColors {
    val colors = cadranFocusColors()
    return ListItemDefaults.colors(
        containerColor = Color.Transparent,
        contentColor = CadranColors.TagText,
        focusedContainerColor = colors.focusedContainer,
        focusedContentColor = colors.focusedContent,
        pressedContainerColor = colors.focusedContainer,
        pressedContentColor = colors.focusedContent,
        selectedContainerColor = CadranColors.SurfaceActive,
        selectedContentColor = MaterialTheme.colorScheme.primary,
        focusedSelectedContainerColor = colors.focusedContainer,
        focusedSelectedContentColor = colors.focusedContent,
        pressedSelectedContainerColor = colors.focusedContainer,
        pressedSelectedContentColor = colors.focusedContent,
    )
}

/** Under the name of the app. */
internal val LINES_TOP = 58.dp
