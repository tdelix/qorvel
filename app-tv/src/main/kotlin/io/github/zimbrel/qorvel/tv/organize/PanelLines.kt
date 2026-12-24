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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.tv.channels.LocalMeasured
import io.github.zimbrel.qorvel.tv.channels.TICK_SIZE
import io.github.zimbrel.qorvel.tv.channels.Tick
import io.github.zimbrel.qorvel.tv.channels.TickBox
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.CadranRadius
import io.github.zimbrel.qorvel.tv.ui.theme.cadranFocusColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.withAction

/**
 * A line of a panel: [title], what it is [aside], [detail] under it, and the [action] of OK, told on the line the remote is on; [tick] while OK ticks.
 * [isStruck]: it is gone, but for that action.
 */
internal class PanelLine(val aside: String, val title: String, val detail: String?, val action: String, val tick: Tick? = null, val isStruck: Boolean = false)

/** What to read aloud of it, once the remote is on it. */
@Composable
internal fun PanelLine.spoken(): String = withAction(listOfNotNull(listOf(aside, title).filter { it.isNotEmpty() }.joinToString(" : "), detail).joinToString(", "), action)

/** A panel called [title] with [count] lines, the remote being on the one at [selected]; [none] in place of them when there is none. */
@Composable
internal fun PanelLines(
    title: String,
    count: Int,
    line: @Composable (index: Int) -> PanelLine?,
    none: String,
    selected: Int,
    level: RenderLevel,
    heightScale: Float,
    asideWidth: Dp,
    modifier: Modifier = Modifier,
    lineHeight: Dp = LINE_HEIGHT,
    isHeldToo: Boolean = false,
) = OrganizePanel(
    title, count.coerceAtLeast(1), selected, lineHeight, level, heightScale, modifier,
    selectedHeight = { width -> line(selected)?.let { heightOf(it, asideWidth * heightScale, width) } ?: 0.dp },
    acts = count > 0, isHeldToo,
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
    val density = LocalDensity.current
    val onMeasure = LocalMeasured.current ?: {}
    // The remote moves from line to line: what is the same is not measured again.
    return remember(measurer, line.title, line.detail, line.action, line.tick == null, asideWidth, width, density, title, detail, action) {
        with(density) {
            fun measured(text: String, style: TextStyle, lines: Int, constraints: Constraints = Constraints()): IntSize {
                onMeasure()
                return measurer.measure(text, style, maxLines = lines, constraints = constraints).size
            }
            val beside = START * 2 + SPACING + (if (asideWidth > 0.dp) asideWidth + SPACING else 0.dp) + if (line.tick != null) TICK_SIZE + SPACING else 0.dp
            // A pixel or two less than there is: the paddings are rounded one by one.
            val room = Constraints(maxWidth = (width.roundToPx() - beside.roundToPx() - measured(line.action, action, 1).width - 2).coerceAtLeast(0))
            val texts = measured(line.title, title, WHOLE_LINES, room).height + (line.detail?.let { measured(it, detail, WHOLE_LINES, room).height } ?: 0)
            texts.toDp()
        }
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
        line.tick?.let { TickBox(it, faint, mark = if (isSelected) colors.focusedContainer else CadranColors.Surface) }
        if (asideWidth > 0.dp) Text(line.aside, Modifier.width(asideWidth), color = faint, style = cadranText(10.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Column(Modifier.weight(1f)) {
            Text(
                line.title, color = if (isSelected) colors.focusedContent else CadranColors.Text,
                style = titleStyle(isSelected).copy(textDecoration = if (line.isStruck) TextDecoration.LineThrough else null), maxLines = lines, overflow = TextOverflow.Ellipsis,
            )
            line.detail?.let { Text(it, color = faint, style = detailStyle(), maxLines = lines, overflow = TextOverflow.Ellipsis) }
        }
        if (isSelected && line.action.isNotEmpty()) Text(line.action, color = colors.focusedContent, style = actionStyle(), maxLines = 1)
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
