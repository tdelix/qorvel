package io.github.zimbrel.qorvel.tv.guide

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.PlaylistChannel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.guide_group_fill
import io.github.zimbrel.qorvel.resources.guide_playlist_fill
import io.github.zimbrel.qorvel.resources.list_group_empty
import io.github.zimbrel.qorvel.resources.list_no_title
import io.github.zimbrel.qorvel.resources.list_playlist_empty
import io.github.zimbrel.qorvel.resources.playlist_missing
import io.github.zimbrel.qorvel.tv.channels.Message
import io.github.zimbrel.qorvel.tv.channels.ProgrammeKind
import io.github.zimbrel.qorvel.tv.channels.fullTitle
import io.github.zimbrel.qorvel.tv.channels.shownName
import io.github.zimbrel.qorvel.tv.channels.shownNumber
import io.github.zimbrel.qorvel.tv.logo.ChannelLogo
import io.github.zimbrel.qorvel.tv.reminders.ScreenReminders
import io.github.zimbrel.qorvel.tv.ui.LineKeys
import io.github.zimbrel.qorvel.tv.ui.LocalLineKeys
import io.github.zimbrel.qorvel.tv.ui.ReminderSign
import io.github.zimbrel.qorvel.tv.ui.ReplaySign
import io.github.zimbrel.qorvel.tv.ui.ScreenBand
import io.github.zimbrel.qorvel.tv.ui.actOn
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.CadranRadius
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * The hours, then the lines, all of one height, as many as fit up to [MAX_LINES]: fewer where the texts are larger. Only the remote moves
 * them, at once, the selected one in the middle where it can be.
 *
 * @param onCount composed with how many lines there are.
 */
@Composable
internal fun GuideGrid(cursor: GuideCursor, context: GuideContext, reminders: ScreenReminders, onCount: @Composable (Int) -> Unit, modifier: Modifier = Modifier) = BoxWithConstraints(modifier.fillMaxSize()) {
    // Whole pixels: a fraction lost on each line would let one more show at the bottom.
    val height = with(LocalDensity.current) { (LINE_HEIGHT * context.heightScale).roundToPx().toDp() }
    val count = ((maxHeight - HEADER_HEIGHT) / height).toInt().coerceIn(1, MAX_LINES)
    onCount(count)
    Header(cursor)
    Lines(cursor, count, context, reminders, height, Modifier.padding(top = HEADER_HEIGHT).height(height * count))
    if (cursor.lines.groupKey != null && cursor.lines.size == 0) EmptyGroup(isPlaylist = cursor.lines.playlist != null, Modifier.padding(start = TIMES_START, top = HEADER_HEIGHT + 8.dp, end = TIMES_END))
    NowMark(cursor, context, Modifier.padding(start = TIMES_START, top = HEADER_HEIGHT - NOW_HEIGHT, end = TIMES_END).height(NOW_HEIGHT))
}

/** In the place of the lines, clear of the column. */
@Composable
private fun EmptyGroup(isPlaylist: Boolean, modifier: Modifier) = Column(modifier, Arrangement.spacedBy(4.dp)) {
    Text(stringResource(if (isPlaylist) Res.string.list_playlist_empty else Res.string.list_group_empty), color = CadranColors.Text, style = cadranText(13.sp).copy(fontWeight = FontWeight.Bold))
    Message(stringResource(if (isPlaylist) Res.string.guide_playlist_fill else Res.string.guide_group_fill))
}

/** The name of the group shown, and the half hours. */
@Composable
private fun Header(cursor: GuideCursor) = Box(Modifier.fillMaxWidth().height(HEADER_HEIGHT)) {
    val lines = cursor.lines
    Text(
        lines.group?.let { lines.ranked.fullTitle(it) }.orEmpty(),
        Modifier.padding(start = LINE_START).width(TIMES_START - LINE_START - 30.dp).testTag(GUIDE_GROUP_TAG),
        color = MaterialTheme.colorScheme.primary,
        style = cadranTitle(12.sp),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    BoxWithConstraints(Modifier.padding(start = TIMES_START, end = TIMES_END).fillMaxWidth()) {
        val slot = maxWidth / SLOTS
        // Centred on its time, which lets the first one out on the side of the channels.
        repeat(SLOTS) { index ->
            Text(
                LocalFormats.current.time(cursor.window.from + HALF_HOUR * index),
                Modifier.offset(slot * index - slot / 2).width(slot),
                color = MaterialTheme.colorScheme.primary,
                style = cadranTitle(11.sp),
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun Lines(cursor: GuideCursor, count: Int, context: GuideContext, reminders: ScreenReminders, height: Dp, modifier: Modifier) {
    val lines = cursor.lines
    val start by remember(cursor, count) { derivedStateOf { cursor.firstLine(count) } }
    val state = rememberLazyListState(initialFirstVisibleItemIndex = start)
    // Before the next layout: the grid would otherwise keep the line that was first, wherever a new list puts it.
    SideEffect { state.requestScrollToItem(start) }
    LazyColumn(modifier, state, userScrollEnabled = false) {
        items(lines.size, key = { lines.channel(it).encode() }) { line -> GuideLine(cursor, lines, line, context, reminders, height) }
    }
}

@Composable
private fun GuideLine(cursor: GuideCursor, lines: GuideLines, line: Int, context: GuideContext, reminders: ScreenReminders, height: Dp) {
    val channel = lines.channel(line)
    Box(
        Modifier.fillMaxWidth().height(height).drawBehind {
            if (cursor.line == line) {
                // Behind the channel only: the programmes have tones of their own.
                val start = (LINE_START - 8.dp).toPx()
                val width = (TIMES_START - LINE_GAP).toPx() - start
                val corner = CornerRadius(if (context.level == RenderLevel.LIGHT) 0f else CadranRadius.RowMax.toPx())
                drawRoundRect(SELECTED_LINE, Offset(if (layoutDirection == LayoutDirection.Ltr) start else size.width - start - width, 0f), Size(width, size.height), corner)
            }
        },
    ) {
        ChannelCell(cursor, lines, line, channel, context, Modifier.padding(start = LINE_START).width(TIMES_START - LINE_START - LINE_GAP - 8.dp).fillMaxHeight())
        Programmes(cursor, lines, line, channel, context, reminders, Modifier.padding(start = TIMES_START, top = CELL_MARGIN, end = TIMES_END, bottom = CELL_MARGIN).fillMaxSize())
    }
}

/** The country, the logo, the number where the profile wants it, and the name of a channel. */
@Composable
private fun ChannelCell(cursor: GuideCursor, lines: GuideLines, line: Int, channel: Channel, context: GuideContext, modifier: Modifier) {
    lines.inPlaylist(line)?.takeIf { it.isMissing }?.let { return MissingCell(cursor, it, line, context, modifier) }
    val details = lines.details(line) ?: return
    val keys = LocalLineKeys.current
    val isSelected by remember(cursor, line) { derivedStateOf { cursor.line == line } }
    Row(modifier.semantics(mergeDescendants = true) { sayWhere(isSelected, keys, context) }, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        val accent = MaterialTheme.colorScheme.primary
        details.place.country?.let { code ->
            Text(
                code,
                Modifier.border(1.dp, accent, RoundedCornerShape(3.dp)).padding(horizontal = 3.dp),
                color = accent,
                style = cadranText(9.sp).copy(fontWeight = FontWeight.Bold, lineHeight = 13.sp),
                maxLines = 1,
                softWrap = false,
            )
        }
        val logo by context.reads.logoUrl(channel, context.logos)
        val number = details.shownNumber(context.showsNumbers)
        ChannelLogo(logo, details.name, number, context.loader, 22.dp, Modifier.clearAndSetSemantics {}, beforeAsking = context.reads::awaitRest)
        Column(Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                number?.let { Text(it.toString(), Modifier.alignByBaseline(), color = CadranColors.Text, style = cadranTitle(11.sp), maxLines = 1, softWrap = false) }
                Text(
                    details.name,
                    Modifier.alignByBaseline().weight(1f),
                    color = if (isSelected) CadranColors.Text else CadranColors.TextSecondary,
                    style = cadranText(11.5.sp).copy(lineHeight = 15.sp),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** The same for a channel that its playlist keeps while its provider does not deliver it: greyed, without what is not known any more. */
@Composable
private fun MissingCell(cursor: GuideCursor, missing: PlaylistChannel, line: Int, context: GuideContext, modifier: Modifier) {
    val isSelected by remember(cursor, line) { derivedStateOf { cursor.line == line } }
    val keys = LocalLineKeys.current
    Row(modifier.semantics(mergeDescendants = true) { sayWhere(isSelected, keys, context) }, Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
        if (context.showsNumbers) Text(missing.number.toString(), color = CadranColors.TextSecondary, style = cadranTitle(11.sp), maxLines = 1, softWrap = false)
        Text(missing.shownName(), Modifier.weight(1f), color = CadranColors.TextSecondary, style = cadranText(11.5.sp).copy(lineHeight = 15.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** The programmes of a channel, each as long as it lasts in the window. When this moves, they are placed again, not composed again. */
@Composable
private fun Programmes(cursor: GuideCursor, lines: GuideLines, line: Int, channel: Channel, context: GuideContext, reminders: ScreenReminders, modifier: Modifier) {
    if (lines.isMissing(line)) {
        Box(modifier, Alignment.CenterStart) {
            Text(stringResource(Res.string.playlist_missing), Modifier.padding(horizontal = 7.dp), color = CadranColors.TextSecondary, style = cadranText(12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        return
    }
    val shown by remember(cursor, channel) { derivedStateOf { cursor.shownOn(channel) } }
    val programmes = shown
    Layout(content = { programmes.forEach { key(it.start) { Programme(cursor, lines, line, channel, it, context, reminders) } } }, modifier) { cells, constraints ->
        val window = cursor.window
        fun xOf(at: Instant) = (constraints.maxWidth * (at - window.from).coerceIn(0.minutes, window.until - window.from).div(window.until - window.from)).roundToInt()
        val gap = CELL_GAP.roundToPx()
        val placed = cells.mapIndexed { index, cell ->
            val from = xOf(programmes[index].start)
            from to cell.measure(Constraints.fixed((xOf(programmes[index].stop) - from - gap).coerceAtLeast(gap), constraints.maxHeight))
        }
        layout(constraints.maxWidth, constraints.maxHeight) { placed.forEach { (x, cell) -> cell.placeRelative(x, 0) } }
    }
}

@Composable
private fun Programme(cursor: GuideCursor, lines: GuideLines, line: Int, channel: Channel, programme: ListedProgramme, context: GuideContext, reminders: ScreenReminders) {
    val details = remember(lines, line) { lines.details(line) }
    val kind by remember(cursor, details, programme) { derivedStateOf { kindOf(programme, details, context.now.value) } }
    val isSelected by remember(cursor, line, programme) { derivedStateOf { cursor.line == line && cursor.selected?.start == programme.start } }
    val isReminded by remember(reminders, channel, programme) { derivedStateOf { kind == ProgrammeKind.TO_COME && reminders.stateOf(channel, programme.start) != null } }
    val accent = MaterialTheme.colorScheme.primary
    val keys = LocalLineKeys.current
    // Read when they draw, as the cell: a key along the line composes nothing.
    val isUnderRemote = { isSelected && context.hasRemote.value }
    val sign = { if (isUnderRemote()) CadranColors.OnAccent else accent }
    Row(
        Modifier
            .drawBehind {
                val elapsed = if (kind == ProgrammeKind.ON_AIR) elapsedWidth(programme, cursor.window, context.now.value) else 0f
                drawCell(toneOf(kind, isOnSelectedLine = cursor.line == line), accent.takeIf { isUnderRemote() }, elapsed, context.level)
                if (isSelected && !isUnderRemote()) drawKept(accent, context.level)
            }
            .semantics(mergeDescendants = true) { sayWhere(isSelected, keys, context) }
            .fillMaxSize()
            .padding(horizontal = 7.dp),
        Arrangement.spacedBy(5.dp),
        Alignment.CenterVertically,
    ) {
        if (kind == ProgrammeKind.REPLAYABLE) ReplaySign(sign, size = 8.dp, Modifier.testTag(GUIDE_REPLAY_TAG))
        if (isReminded) ReminderSign(sign, size = 9.dp)
        BasicText(
            programme.title ?: stringResource(Res.string.list_no_title),
            Modifier.weight(1f),
            color = {
                when {
                    isUnderRemote() -> CadranColors.OnAccent
                    kind == ProgrammeKind.OVER -> CadranColors.Text.copy(alpha = OVER_ALPHA)
                    kind == ProgrammeKind.REPLAYABLE -> CadranColors.TagText
                    else -> CadranColors.Text
                }
            },
            style = cadranText(12.sp).copy(fontWeight = FontWeight.Bold, lineHeight = 16.sp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Where the remote is, for what reads the screen, which asks the cell for what OK does there. */
private fun SemanticsPropertyReceiver.sayWhere(isSelected: Boolean, keys: LineKeys?, context: GuideContext) {
    selected = isSelected
    if (isSelected && keys != null && context.hasRemote.value) actOn(keys)
}

private fun toneOf(kind: ProgrammeKind, isOnSelectedLine: Boolean): Color = when (kind) {
    ProgrammeKind.OVER, ProgrammeKind.REPLAYABLE -> CadranColors.ProgrammePast
    ProgrammeKind.ON_AIR -> CadranColors.ProgrammeOnAir
    ProgrammeKind.TO_COME -> if (isOnSelectedLine) CadranColors.ProgrammeToComeSelectedLine else CadranColors.ProgrammeToCome
}

/** How much of the cell of [programme] is past at [now], of the part [window] shows: it ends right under the mark of the time. */
private fun DrawScope.elapsedWidth(programme: ListedProgramme, window: TimeWindow, now: Instant): Float {
    val from = maxOf(programme.start, window.from)
    val until = minOf(programme.stop, window.until)
    if (now <= from || until <= from) return 0f
    return ((size.width + CELL_GAP.toPx()) * ((now - from) / (until - from)).toFloat()).roundToInt().toFloat().coerceAtMost(size.width)
}

/** The edge of the programme the remote comes back to, once it is on the main menu or on the groups. */
private fun DrawScope.drawKept(accent: Color, level: RenderLevel) {
    val edge = KEPT_EDGE.toPx()
    val corner = CornerRadius(if (level == RenderLevel.LIGHT) 0f else CELL_RADIUS.toPx())
    drawRoundRect(accent, Offset(edge / 2, edge / 2), Size(size.width - edge, size.height - edge), corner, Stroke(edge))
}

/** A block without edge: [tone], or the accent of the [selected] one, and its past, [elapsed] wide, from the side it starts on. */
private fun DrawScope.drawCell(tone: Color, selected: Color?, elapsed: Float, level: RenderLevel) {
    val corner = CornerRadius(if (level == RenderLevel.LIGHT) 0f else CELL_RADIUS.toPx())
    drawRoundRect(selected ?: tone, cornerRadius = corner)
    if (elapsed <= 0f) return
    val left = if (layoutDirection == LayoutDirection.Ltr) 0f else size.width - elapsed
    // The whole block again, cut at the time: its corners stay those of the block, and the cut is straight.
    clipRect(left, 0f, left + elapsed, size.height) {
        drawRoundRect(if (selected != null) CadranColors.SelectedElapsed else CadranColors.ProgrammeElapsed, cornerRadius = corner)
    }
}

/** The time, a mark under the hours: on the lines, the programme on air is filled up to it. It reads it when it draws: the time that passes composes nothing. */
@Composable
private fun NowMark(cursor: GuideCursor, context: GuideContext, modifier: Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    Spacer(
        modifier.fillMaxWidth().drawBehind {
            val window = cursor.window
            val now = context.now.value
            if (now < window.from || now >= window.until) return@drawBehind
            // On a whole pixel, as the edge of what is past: both are sharp, one under the other.
            val x = (size.width * ((now - window.from) / (window.until - window.from)).toFloat()).roundToInt().toFloat()
            drawRect(accent, Offset(if (layoutDirection == LayoutDirection.Ltr) x else size.width - x, 0f), Size(1.dp.toPx(), size.height))
        },
    )
}

private const val MAX_LINES = 9
private const val SLOTS = 5
private val HALF_HOUR = 30.minutes
private val HEADER_HEIGHT = 21.dp

/** The height of the hours above the lines, and of the name of the group. */
internal val GUIDE_HEADER_HEIGHT = HEADER_HEIGHT
private val LINE_HEIGHT = 34.dp
/** The channels start after the band of the groups and of the main menu, which nothing of the grid covers. */
private val LINE_START = ScreenBand.WIDTH + 12.dp

internal val SLOT_WIDTH = 116.dp

/** The times start where five half hours of [SLOT_WIDTH] end before [TIMES_END]. */
internal val TIMES_START = 960.dp - 20.dp - SLOT_WIDTH * SLOTS

internal val TIMES_END = 20.dp
private val LINE_GAP = 5.dp
private val CELL_GAP = 3.dp
private val CELL_MARGIN = 1.5.dp
private val CELL_RADIUS = 3.dp
private val NOW_HEIGHT = 6.dp
private const val OVER_ALPHA = 0.5f
private val KEPT_EDGE = 1.5.dp
private val SELECTED_LINE = Color(0xFF13233A)

internal const val GUIDE_GROUP_TAG = "guide-group"
internal const val GUIDE_REPLAY_TAG = "guide-replay"
