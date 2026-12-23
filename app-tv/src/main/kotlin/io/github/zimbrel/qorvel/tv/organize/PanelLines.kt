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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
) = OrganizePanel(title, count.coerceAtLeast(1), selected, lineHeight, level, heightScale, modifier) { index, place ->
    val shown = line(index)
    if (shown != null) Line(shown, index == selected, level, asideWidth * heightScale, place) else Text(
        none, place.padding(horizontal = 8.dp, vertical = 6.dp),
        color = CadranColors.TextSecondary, style = cadranText(12.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun Line(line: PanelLine, isSelected: Boolean, level: RenderLevel, asideWidth: Dp, modifier: Modifier) {
    val colors = cadranFocusColors()
    val corner = RoundedCornerShape(if (level == RenderLevel.LIGHT) 0.dp else CadranRadius.RowMax)
    val faint = if (isSelected) colors.focusedContent else CadranColors.TextSecondary
    Row(
        modifier
            .fillMaxWidth()
            .then(if (isSelected) Modifier.testTag(PANEL_CURSOR_TAG).background(colors.focusedContainer, corner) else Modifier)
            .semantics(mergeDescendants = true) { selected = isSelected }
            .padding(horizontal = 8.dp),
        Arrangement.spacedBy(8.dp),
        Alignment.CenterVertically,
    ) {
        if (asideWidth > 0.dp) Text(line.aside, Modifier.width(asideWidth), color = faint, style = cadranText(10.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Column(Modifier.weight(1f)) {
            Text(
                line.title, color = if (isSelected) colors.focusedContent else CadranColors.Text,
                style = cadranText(12.5.sp).copy(fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            line.detail?.let { Text(it, color = faint, style = cadranText(9.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        if (isSelected) Text(line.action, color = colors.focusedContent, style = cadranText(10.sp).copy(fontWeight = FontWeight.Bold), maxLines = 1)
    }
}

/** Room for a second line of small text. */
private val LINE_HEIGHT = 32.dp

/** Where most lines have that second one. */
internal val TALL_LINE_HEIGHT = 38.dp

/** On the line the remote is on. */
internal const val PANEL_CURSOR_TAG = "panel-cursor"
