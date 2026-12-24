package io.github.zimbrel.qorvel.tv.channels

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.tv.ui.actsAt
import io.github.zimbrel.qorvel.tv.ui.progress
import io.github.zimbrel.qorvel.tv.ui.text.countryTitle
import io.github.zimbrel.qorvel.tv.ui.text.groupTitle
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.CadranRadius
import kotlin.time.Instant

/** How a line of a column stands: under the remote, moved by it, the one it opened a menu on, or the one it would come back to. */
internal enum class LineMark {
    NONE, SELECTED, FOCUSED, MOVING, ORIGIN;

    val isUnderRemote: Boolean get() = this == FOCUSED || this == MOVING || this == ORIGIN
}

/**
 * A line of the channels or of the programmes: the accent on its side tells the one under the remote, all around it the one that moves. Read aloud in one go, from
 * [content]. Its corners are square on the lightest [level]. It is as high as [height], or more where it [grows] with what is in it.
 */
@Composable
internal fun ListLine(mark: LineMark, level: RenderLevel, height: Dp, modifier: Modifier = Modifier, grows: Boolean = false, content: @Composable RowScope.() -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    Row(
        modifier
            .fillMaxWidth()
            .then(if (grows) Modifier.heightIn(min = height) else Modifier.height(height))
            .listCursor(mark)
            .drawBehind {
                if (mark == LineMark.NONE) return@drawBehind
                val corner = CornerRadius(if (level == RenderLevel.LIGHT) 0f else CadranRadius.RowMin.toPx())
                val bar = if (mark == LineMark.FOCUSED) BAR.toPx() else 0f
                if (bar > 0f) drawRoundRect(accent, cornerRadius = corner)
                val isLtr = layoutDirection == LayoutDirection.Ltr
                val color = if (mark.isUnderRemote) CadranColors.SurfaceActive else CadranColors.SurfaceSelected
                drawRoundRect(color, topLeft = Offset(if (isLtr) bar else 0f, 0f), size = Size(size.width - bar, size.height), cornerRadius = corner)
                if (mark == LineMark.MOVING) {
                    val edge = MOVING_EDGE.toPx()
                    drawRoundRect(accent, Offset(edge / 2, edge / 2), Size(size.width - edge, size.height - edge), corner, Stroke(edge))
                }
            },
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** The title of the group at [index], with its country where there are two levels. */
@Composable
internal fun RankedList.fullTitle(index: Int): String = fullTitle(container(index), name(index))

@Composable
internal fun fullTitle(container: OrderContainer, name: String?): String {
    val title = groupTitle(container, name)
    return if (container is CountryTheme) "${countryTitle(container.country)} · $title" else title
}

/** Says where the remote is to what reads the screen, and takes OK from it there: the system's focus stays on the list itself. */
@Composable
internal fun Modifier.listCursor(mark: LineMark): Modifier = this
    .then(if (mark.isUnderRemote) Modifier.testTag(LIST_CURSOR_TAG).actsAt() else Modifier)
    .semantics(mergeDescendants = true) { selected = mark != LineMark.NONE }

/** How much of a programme has aired. It reads [now] when it draws: the time that passes composes nothing. */
@Composable
internal fun ProgressLine(start: Instant, stop: Instant?, now: State<Instant>, modifier: Modifier = Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    Spacer(
        modifier.fillMaxWidth().height(2.dp).drawBehind {
            drawRect(TRACK)
            val width = size.width * ((stop ?: return@drawBehind).let { progress(start, it, now.value) } ?: return@drawBehind)
            drawRect(accent, topLeft = Offset(if (layoutDirection == LayoutDirection.Ltr) 0f else size.width - width, 0f), size = Size(width, size.height))
        },
    )
}

/** A slice of [size] lines among [count], with [selected] in it, as [ChannelLines.windowStart] does for lines of one height. */
internal fun windowOf(count: Int, selected: Int, size: Int): IntRange {
    val start = (selected - size / 2).coerceAtMost(count - size).coerceAtLeast(0)
    return start until minOf(start + size, count)
}

/**
 * Lines of any height, one under the other, [gap] apart, as many as there is room for around the one at [selected] of them. What it takes more
 * than the others is taken from the end: those before it stay where they are, unless nothing is left after it.
 */
@Composable
internal fun LinesAround(selected: Int, gap: Dp, modifier: Modifier = Modifier, lines: @Composable () -> Unit) = Layout(lines, modifier) { measurables, constraints ->
    val placed = measurables.map { it.measure(Constraints(maxWidth = constraints.maxWidth)) }
    val between = gap.roundToPx()
    val shown = aroundWithin(placed.map { it.height }, selected, between, constraints.maxHeight)
    layout(constraints.maxWidth, constraints.constrainHeight(shown.sumOf { placed[it].height + between } - between)) {
        var top = 0
        for (index in shown) {
            placed[index].placeRelative(0, top)
            top += placed[index].height + between
        }
    }
}

/** Those of lines of these [heights], [between] apart, that hold in [room] pixels with [selected] among them. */
internal fun aroundWithin(heights: List<Int>, selected: Int, between: Int, room: Int): IntRange {
    var shown = heights.indices
    // Each height is rounded by itself: a pixel for each is no lack of room.
    fun isTooMuch() = shown.sumOf { heights[it] + between } - between > room + heights.size
    while (shown.last > selected && isTooMuch()) shown = shown.first..<shown.last
    while (shown.first < selected && isTooMuch()) shown = shown.first + 1..shown.last
    return shown
}

private val BAR = 3.dp
internal val MOVING_EDGE = 2.dp
private val TRACK = Color(0xFF39434F)
