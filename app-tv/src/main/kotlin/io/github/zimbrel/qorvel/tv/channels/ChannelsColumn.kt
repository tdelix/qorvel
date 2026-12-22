package io.github.zimbrel.qorvel.tv.channels

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.channel_qualities
import io.github.zimbrel.qorvel.resources.channel_quality_and_count
import io.github.zimbrel.qorvel.resources.list_empty
import io.github.zimbrel.qorvel.resources.list_group_empty
import io.github.zimbrel.qorvel.tv.logo.ChannelLogo
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.ui.ReplaySign
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

/** What every row needs, the same for all of them. */
@Immutable
internal class RowContext(
    val lists: ChannelLists,
    val reads: RowReads,
    val logos: RowReads.Logos,
    val loader: LogoLoader?,
    val language: String,
    val now: State<Instant>,
    val level: RenderLevel,
    val heightScale: Float,
    val onPlay: (Channel, group: String?) -> Unit,
)

/**
 * The channels of one group, named above them where it does not scroll: another group is chosen in their column. Only the remote
 * moves it, a line at a time and without an animation, the selected row in sight.
 */
@Composable
internal fun ChannelsColumn(cursor: ChannelListCursor, context: RowContext, modifier: Modifier = Modifier) = Column(modifier) {
    val ranked = cursor.ranked
    val lines = cursor.lines
    if (lines == null) {
        Message(stringResource(Res.string.list_empty), Modifier.padding(top = HEADING_HEIGHT))
        return@Column
    }
    val density = LocalDensity.current
    val heights = remember(density, context.heightScale) { LineHeights(density, context.heightScale) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val room = constraints.maxHeight - heights.heading
        // Nothing is taken from outside: the list may be replaced before this composes again.
        val start by remember(cursor, room, heights) {
            derivedStateOf { cursor.line?.let { line -> cursor.lines?.windowStart(line, room) { heights.row } } ?: 0 }
        }
        Column {
            PinnedHeading(ranked, lines.group, context.heightScale)
            Lines(cursor, ranked, lines, context, heights, room, start)
        }
    }
}

/** In pixels, the space under each line counted. */
@Immutable
private class LineHeights(density: Density, scale: Float) {
    private val pixels = with(density) { listOf(HEADING_HEIGHT, ROW_HEIGHT).map { (it * scale + GAP).roundToPx() } }
    val heading get() = pixels[0]
    val row get() = pixels[1]

    fun gap(density: Density) = with(density) { GAP.roundToPx() }
}

/** The lines from [start] on, in the [room] they have, in pixels. */
@Composable
private fun Lines(cursor: ChannelListCursor, ranked: RankedList, lines: ChannelLines, context: RowContext, heights: LineHeights, room: Int, start: Int) {
    val state = rememberLazyListState(initialFirstVisibleItemIndex = start)
    // Before the next layout: the list would otherwise keep the line that was first, wherever a new list puts it.
    SideEffect { state.requestScrollToItem(start) }
    val density = LocalDensity.current
    LazyColumn(
        state = state,
        userScrollEnabled = false,
        // Room for any line to come first: a short list would otherwise scroll back to the heading already said above it.
        contentPadding = PaddingValues(bottom = with(density) { (room - heights.row).coerceAtLeast(heights.row).toDp() }),
    ) {
        items(lines.size, key = lines::key, contentType = { lines[it]::class }) { index -> Line(cursor, ranked, lines, index, context, heights) }
    }
}

@Composable
private fun Line(cursor: ChannelListCursor, ranked: RankedList, lines: ChannelLines, index: Int, context: RowContext, heights: LineHeights) {
    val line = remember(lines, index) { lines[index] }
    val density = LocalDensity.current
    val gap = heights.gap(density)
    val height = with(density) { (heights.row - gap).toDp() }
    Box(Modifier.padding(bottom = with(density) { gap.toDp() })) {
        when (line) {
            is ChannelLine.Empty -> EmptyLine(markOf(cursor, index), context.level, height)
            is ChannelLine.Row -> {
                val group = ranked.groups[line.group]
                val channel = group.channels[line.channel]
                val tick by remember(cursor, channel) { derivedStateOf { cursor.ticked?.let { if (channel in it.channels) Tick.ALL else Tick.NONE } } }
                ChannelRow(channel, group.key, markOf(cursor, index), cursor.ranking == ChannelRanking.THEME, context, height, tick)
            }
        }
    }
}

@Composable
private fun markOf(cursor: ChannelListCursor, index: Int): LineMark = remember(cursor, index) {
    derivedStateOf {
        when {
            cursor.line != index -> LineMark.NONE
            cursor.focus != ChannelListFocus.CHANNELS -> LineMark.SELECTED
            cursor.isMoving -> LineMark.MOVING
            else -> LineMark.FOCUSED
        }
    }
}.value

/** The group shown, with its country where there are two levels. */
@Composable
private fun PinnedHeading(ranked: RankedList, group: Int, heightScale: Float) {
    Box(Modifier.padding(bottom = GAP)) {
        Heading(ranked.fullTitle(group), Modifier.height(HEADING_HEIGHT * heightScale))
    }
}

@Composable
private fun Heading(title: String, modifier: Modifier) = Box(
    modifier
        .fillMaxWidth()
        .drawBehind { drawLine(CadranColors.HairlineStrong, Offset(0f, size.height), Offset(size.width, size.height), 0.5.dp.toPx()) }
        .padding(start = 8.dp, bottom = 3.dp),
    contentAlignment = Alignment.BottomStart,
) {
    Text(title, color = MaterialTheme.colorScheme.primary, style = cadranTitle(13.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun EmptyLine(mark: LineMark, level: RenderLevel, height: Dp) = ListLine(mark, level, height) {
    Message(stringResource(Res.string.list_group_empty), Modifier.padding(start = 15.dp))
}

@Composable
internal fun Message(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, color = CadranColors.TextSecondary, style = cadranText(12.sp), overflow = TextOverflow.Ellipsis)

@Composable
private fun ChannelRow(channel: Channel, group: String, mark: LineMark, showsCountry: Boolean, context: RowContext, height: Dp, tick: Tick?) {
    val details = context.lists.channels[channel] ?: return
    val onPlay by rememberUpdatedState(context.onPlay)
    // While ticking, nothing plays: OK ticks the row.
    val plays = if (tick == null) Modifier.semantics { onClick { onPlay(channel, group); true } } else Modifier
    ListLine(mark, context.level, height, plays.ticked(tick?.let { tickSpoken(it) })) {
        if (tick != null) TickBox(tick, if (mark.isUnderRemote || tick.isWhole) MaterialTheme.colorScheme.primary else CadranColors.TextSecondary, Modifier.padding(start = 6.dp))
        val number = details.number.toString()
        Text(
            number,
            Modifier.padding(start = 3.dp).width(NUMBER_WIDTH * context.heightScale),
            color = if (mark.isUnderRemote) MaterialTheme.colorScheme.primary else CadranColors.TextSecondary,
            style = cadranTitle(if (number.length <= USUAL_DIGITS) 11.sp else (LONG_NUMBER / number.length).sp),
            textAlign = TextAlign.End,
            maxLines = 1,
            softWrap = false,
        )
        val logo by context.reads.logoUrl(channel, context.logos)
        // Its name is told by the row.
        ChannelLogo(logo, details.name, details.number, context.loader, LOGO_SIZE, Modifier.padding(start = 8.dp).clearAndSetSemantics {})
        Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
            val onAir by context.reads.onAir(channel, context.language)
            Name(details, showsCountry)
            NowShown(onAir, context.now)
        }
    }
}

@Composable
private fun Name(details: EffectiveChannel, showsCountry: Boolean) = Row(
    horizontalArrangement = Arrangement.spacedBy(5.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (showsCountry) details.place.country?.let { CountryChip(it) }
    Text(
        details.name,
        Modifier.weight(1f, fill = false),
        color = CadranColors.Text,
        style = cadranText(12.sp).copy(fontWeight = FontWeight.Bold, lineHeight = 14.sp),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    if (details.variants.size > 1) Qualities(details) else details.mark?.let { Mark(it) }
    if (details.hasReplay) ReplaySign(MaterialTheme.colorScheme.primary, size = 8.dp)
}

/** The mark of the quality the line plays first, and how many it stands for. */
@Composable
private fun Qualities(details: EffectiveChannel) {
    val count = details.variants.size.toString()
    Text(
        details.quality?.let { stringResource(Res.string.channel_quality_and_count, it, count) } ?: stringResource(Res.string.channel_qualities, count),
        color = CadranColors.TextSecondary,
        style = cadranText(9.sp).copy(lineHeight = 11.sp),
        maxLines = 1,
        softWrap = false,
    )
}

/** The mark of the quality of a line, when it alone tells it from another of the same name in its group. */
@Composable
private fun Mark(mark: String) = Text(
    mark,
    color = CadranColors.TextSecondary,
    style = cadranText(9.sp).copy(lineHeight = 11.sp),
    maxLines = 1,
    softWrap = false,
)

/** The code of the country, where the groups do not tell it. */
@Composable
private fun CountryChip(code: String) = Text(
    code,
    Modifier.border(0.5.dp, CadranColors.TagBorder, RoundedCornerShape(2.dp)).padding(horizontal = 2.dp),
    color = CadranColors.TagText,
    style = cadranText(8.sp).copy(fontWeight = FontWeight.Bold, lineHeight = 11.sp),
    maxLines = 1,
)

/** The programme on air and how far it is; the room is kept, for a row does not move when its guide comes. */
@Composable
private fun NowShown(onAir: OnAir?, now: State<Instant>) {
    val programme = onAir?.current
    Text(
        programme?.title.orEmpty(),
        color = CadranColors.TextSecondary,
        style = cadranText(10.sp).copy(lineHeight = 13.sp),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    if (programme != null) ProgressLine(programme.start, programme.stop, now, Modifier.padding(top = 1.dp)) else Box(Modifier.height(3.dp))
}

private val HEADING_HEIGHT = 24.dp
private val ROW_HEIGHT = 33.dp
private val GAP = 2.dp
private val LOGO_SIZE = 22.dp
private val NUMBER_WIDTH = 29.dp
private const val USUAL_DIGITS = 4

/** The size of a longer number for it to keep all its digits in [NUMBER_WIDTH], times how many it has. */
private const val LONG_NUMBER = 42f
