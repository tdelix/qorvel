package io.github.zimbrel.qorvel.tv.ui

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ListItem
import androidx.tv.material3.ListItemColors
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.tv.channels.endingAfterHyphens
import io.github.zimbrel.qorvel.tv.channels.withWordsCut
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.CadranRadius
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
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
 * The lines of a [ScreenBand], whose [titles] go to the next line between words: in large texts, theirs, of that [style], grow no further than their
 * longest word has the [room] for. One without that room in the usual size, which its line cuts, holds nothing back. [content] is given what
 * heights are to be multiplied by.
 */
@Composable
internal fun WithBandText(
    titles: List<String>,
    style: TextStyle = titleStyle(),
    room: Dp = LINE_ROOM,
    content: @Composable (heightScale: Float) -> Unit,
) = WithBoundedText {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val words = remember(titles, style, room, density, measurer) {
        val usual = Density(density.density)
        val fits = with(usual) { room.toPx() - 1f }
        titles.flatMap { it.split(BETWEEN_WORDS) }.distinct().sortedByDescending { it.length }.asSequence()
            .filter { measurer.measure(it, style, maxLines = 1, softWrap = false, density = usual).size.width <= fits }.take(MEASURED).toList()
    }
    WithWholeWords(words, style, room, content)
}

/** Where a line may end. */
private val BETWEEN_WORDS = Regex("\\s+|(?<=-)")

/** The widest word is among those of the most letters: a provider may have hundreds of categories. */
private const val MEASURED = 8

@Composable
private fun titleStyle() = cadranTitle(15.sp)

/**
 * One line the remote can reach; [isSelected] says that what shows beside it is its own, and [isTrouble] that [about] says what is wrong: in red,
 * but under the remote, on whose colour it could not be read. [isInBand], it takes the room of a line of a [ScreenBand], where a word too wide
 * ends with a sign and is said whole.
 */
@Composable
internal fun ScreenLine(level: RenderLevel, isSelected: Boolean, onClick: () -> Unit, modifier: Modifier, title: String, about: String? = null, value: String? = null, isInBand: Boolean = false, isTrouble: Boolean = false) {
    val interactions = remember { MutableInteractionSource() }
    val isFocused by interactions.collectIsFocusedAsState()
    val aboutColor = if (isTrouble && !isFocused) MaterialTheme.colorScheme.error else Color.Unspecified
    val corner = RoundedCornerShape(if (level == RenderLevel.LIGHT) 0.dp else CadranRadius.RowMax)
    val shown = if (isInBand) cutToTheBand(title) else title
    val place = if (isInBand) Modifier.closerToTheEdges(ITEM_PADDING - ScreenBand.LINE_PADDING) else Modifier
    ListItem(
        selected = isSelected,
        onClick = onClick,
        headlineContent = { Text(shown, if (shown == title) place else place.semantics { contentDescription = title }, style = titleStyle()) },
        supportingContent = about?.let { { Text(it, place, color = aboutColor, style = cadranText(12.sp)) } },
        trailingContent = value?.let { { Text(it, style = cadranText(13.sp)) } },
        modifier = modifier,
        colors = lineColors(),
        shape = ListItemDefaults.shape(corner),
        // It would be cut by the edge of its column.
        scale = ListItemDefaults.scale(focusedScale = 1f),
        interactionSource = interactions,
    )
}

@Composable
private fun cutToTheBand(title: String): String {
    val measurer = rememberTextMeasurer()
    val style = titleStyle()
    val density = LocalDensity.current
    return remember(measurer, title, style, density) {
        val room = with(density) { LINE_ROOM.roundToPx() }
        val cut = measurer.withWordsCut(title, style, room)
        if (cut.split(' ').any { measurer.measure(it, style, maxLines = 1, softWrap = false).size.width > room }) cut.endingAfterHyphens() else cut
    }
}

/** What a line of a [ScreenBand] has for its texts. */
private val LINE_ROOM = ScreenBand.WIDTH - (ScreenBand.MARGIN + ScreenBand.LINE_PADDING) * 2

/** Takes [by] more on each side: the padding of a [ListItem] is not to be chosen. */
private fun Modifier.closerToTheEdges(by: Dp) = layout { measurable, constraints ->
    val more = by.roundToPx()
    val placed = measurable.measure(constraints.copy(minWidth = 0, maxWidth = constraints.maxWidth + more * 2))
    layout((placed.width - more * 2).coerceAtLeast(constraints.minWidth), placed.height) { placed.placeRelative(-more, 0) }
}

/** That of a [ListItem], on each side. */
private val ITEM_PADDING = 16.dp

/** Those of the list of the channels: the accent alone says where the remote is. */
@Composable
internal fun lineColors(): ListItemColors {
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

/** What shows beside the band, named above what starts at [LINES_TOP], as high as the category above its movies. A longer one is smaller, on two lines. */
@Composable
internal fun TitleAboveLines(title: String, modifier: Modifier) = BoxWithConstraints(modifier.height(LINES_TOP).padding(bottom = 11.dp), Alignment.BottomStart) {
    val measurer = rememberTextMeasurer()
    val usual = cadranTitle(20.sp).copy(lineHeight = 1.25.em)
    val isLong = measurer.measure(title, usual, maxLines = 1, softWrap = false).size.width > constraints.maxWidth
    Text(title, color = CadranColors.Text, style = if (isLong) usual.copy(fontSize = 14.sp) else usual, maxLines = if (isLong) 2 else 1, overflow = TextOverflow.Ellipsis)
}

/** Under the name of the app. */
internal val LINES_TOP = 58.dp
