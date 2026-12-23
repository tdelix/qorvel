package io.github.zimbrel.qorvel.tv.organize

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.CadranRadius
import io.github.zimbrel.qorvel.tv.ui.theme.cadranFocusColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText

/** A line of a panel: [title], what it is [aside], [detail] under it, and the [action] of OK, told on the line the remote is on. */
internal class PanelLine(val aside: String, val title: String, val detail: String?, val action: String)

/** What to read aloud of it. */
internal fun PanelLine.spoken(): String = listOfNotNull(listOf(aside, title).filter { it.isNotEmpty() }.joinToString(" : "), detail, action).joinToString(", ")

/** A panel called [title] with [count] lines, the remote being on the one at [selected]; [none] in place of them when there is none. */
@Composable
internal fun PanelLines(
    title: String,
    count: Int,
    line: (index: Int) -> PanelLine?,
    none: String,
    selected: Int,
    level: RenderLevel,
    heightScale: Float,
    asideWidth: Dp,
    modifier: Modifier = Modifier,
    lineHeight: Dp = LINE_HEIGHT,
) = OrganizePanel(
    title, count.coerceAtLeast(1), selected, lineHeight, level, heightScale, modifier,
    selectedHeight = { width -> line(selected)?.let { heightOf(it, asideWidth * heightScale, width) } ?: 0.dp },
) { index, place ->
    val shown = line(index)
    if (shown != null) Line(shown, index == selected, level, asideWidth * heightScale, place) else Text(
        none, place.padding(horizontal = 8.dp, vertical = 6.dp),
        color = CadranColors.TextSecondary, style = cadranText(12.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

/** What [line] takes under the remote, where nothing of it is cut, in a panel whose lines are [width] wide: measured as [Line] lays it out. */
@Composable
private fun heightOf(line: PanelLine, asideWidth: Dp, width: Dp): Dp {
    val measurer = rememberTextMeasurer()
    val title = titleStyle(isSelected = true)
    val detail = detailStyle()
    val action = actionStyle()
    return with(LocalDensity.current) {
        val beside = START * 2 + SPACING + if (asideWidth > 0.dp) asideWidth + SPACING else 0.dp
        // A pixel or two less than there is: the paddings are rounded one by one.
        val room = Constraints(maxWidth = (width.roundToPx() - beside.roundToPx() - measurer.measure(line.action, action, maxLines = 1).size.width - 2).coerceAtLeast(0))
        val texts = measurer.measure(line.title, title, maxLines = WHOLE_LINES, constraints = room).size.height +
            (line.detail?.let { measurer.measure(it, detail, maxLines = WHOLE_LINES, constraints = room).size.height } ?: 0)
        texts.toDp()
    }
}

@Composable
private fun titleStyle(isSelected: Boolean) = cadranText(12.5.sp).copy(fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal)

@Composable
private fun detailStyle() = cadranText(9.5.sp)

@Composable
private fun actionStyle() = cadranText(10.sp).copy(fontWeight = FontWeight.Bold)

@Composable
private fun Line(line: PanelLine, isSelected: Boolean, level: RenderLevel, asideWidth: Dp, modifier: Modifier) {
    val colors = cadranFocusColors()
    val corner = RoundedCornerShape(if (level == RenderLevel.LIGHT) 0.dp else CadranRadius.RowMax)
    val lines = if (isSelected) WHOLE_LINES else 1
    val faint = if (isSelected) colors.focusedContent else CadranColors.TextSecondary
    Row(
        modifier
            .fillMaxWidth()
            .then(if (isSelected) Modifier.testTag(PANEL_CURSOR_TAG).background(colors.focusedContainer, corner) else Modifier)
            .semantics(mergeDescendants = true) { selected = isSelected }
            .padding(horizontal = START),
        Arrangement.spacedBy(SPACING),
        Alignment.CenterVertically,
    ) {
        if (asideWidth > 0.dp) Text(line.aside, Modifier.width(asideWidth), color = faint, style = cadranText(10.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Column(Modifier.weight(1f)) {
            Text(
                line.title, color = if (isSelected) colors.focusedContent else CadranColors.Text,
                style = titleStyle(isSelected), maxLines = lines, overflow = TextOverflow.Ellipsis,
            )
            line.detail?.let { Text(it, color = faint, style = detailStyle(), maxLines = lines, overflow = TextOverflow.Ellipsis) }
        }
        if (isSelected) Text(line.action, color = colors.focusedContent, style = actionStyle(), maxLines = 1)
    }
}

private val START = 8.dp
private val SPACING = 8.dp

/** Enough for the longest names on the line the remote is on. */
private const val WHOLE_LINES = 4

/** Room for a second line of small text. */
private val LINE_HEIGHT = 32.dp

/** Where most lines have that second one. */
internal val TALL_LINE_HEIGHT = 38.dp

/** On the line the remote is on. */
internal const val PANEL_CURSOR_TAG = "panel-cursor"
