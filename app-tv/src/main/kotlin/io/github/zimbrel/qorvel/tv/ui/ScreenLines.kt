package io.github.zimbrel.qorvel.tv.ui

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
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

/** One line the remote can reach; [isSelected] says that what shows beside it is its own. */
@Composable
internal fun ScreenLine(level: RenderLevel, isSelected: Boolean, onClick: () -> Unit, modifier: Modifier, title: String, about: String? = null, value: String? = null, leading: (@Composable () -> Unit)? = null) {
    val corner = RoundedCornerShape(if (level == RenderLevel.LIGHT) 0.dp else CadranRadius.RowMax)
    ListItem(
        selected = isSelected,
        onClick = onClick,
        headlineContent = { Text(title, style = cadranTitle(15.sp)) },
        supportingContent = about?.let { { Text(it, style = cadranText(12.sp)) } },
        leadingContent = leading?.let { { it() } },
        trailingContent = value?.let { { Text(it, style = cadranText(13.sp)) } },
        modifier = modifier,
        colors = lineColors(),
        shape = ListItemDefaults.shape(corner),
        // It would be cut by the edge of its column.
        scale = ListItemDefaults.scale(focusedScale = 1f),
    )
}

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
