package io.github.zimbrel.qorvel.tv.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ButtonColors
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ListItemBorder
import androidx.tv.material3.ListItemColors
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.MaterialTheme

/**
 * Colours of an element the remote can reach, shared by every screen: the user's accent under the focus.
 * tv-material's own defaults (`onSurface`, `inverseSurface`) do not follow the accent.
 */
data class CadranFocusColors(
    val container: Color,
    val content: Color,
    val focusedContainer: Color,
    val focusedContent: Color,
)

@Composable
@ReadOnlyComposable
fun cadranFocusColors(): CadranFocusColors = with(MaterialTheme.colorScheme) {
    CadranFocusColors(container = surfaceVariant, content = onSurface, focusedContainer = primary, focusedContent = onPrimary)
}

/** [cadranFocusColors] for tv-material's `ListItem`; the selected item, as the pressed one, keeps the colours of the focus. */
@Composable
fun cadranListItemColors(): ListItemColors {
    val colors = cadranFocusColors()
    return ListItemDefaults.colors(
        containerColor = colors.container,
        contentColor = colors.content,
        focusedContainerColor = colors.focusedContainer,
        focusedContentColor = colors.focusedContent,
        pressedContainerColor = colors.focusedContainer,
        pressedContentColor = colors.focusedContent,
        selectedContainerColor = colors.focusedContainer,
        selectedContentColor = colors.focusedContent,
    )
}

/** Outlines the focused `ListItem`: next to a selected one, of the same colours, it must stay visible. */
@Composable
fun cadranListItemBorder(): ListItemBorder =
    ListItemDefaults.border(focusedBorder = Border(BorderStroke(2.dp, MaterialTheme.colorScheme.onSurface)))

/** [cadranFocusColors] for tv-material's `Button`; a pressed button keeps the colours of the focus. */
@Composable
fun cadranButtonColors(): ButtonColors {
    val colors = cadranFocusColors()
    return ButtonDefaults.colors(
        containerColor = colors.container,
        contentColor = colors.content,
        focusedContainerColor = colors.focusedContainer,
        focusedContentColor = colors.focusedContent,
        pressedContainerColor = colors.focusedContainer,
        pressedContentColor = colors.focusedContent,
    )
}
