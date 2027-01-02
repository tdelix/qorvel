package io.github.zimbrel.qorvel.tv.channels

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.PlaylistChannel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.channel_qualities
import io.github.zimbrel.qorvel.resources.list_empty
import io.github.zimbrel.qorvel.resources.list_group_channels
import io.github.zimbrel.qorvel.resources.list_group_empty
import io.github.zimbrel.qorvel.resources.list_no_title
import io.github.zimbrel.qorvel.resources.list_on_screen
import io.github.zimbrel.qorvel.resources.list_playlist_empty
import io.github.zimbrel.qorvel.resources.list_playlist_missing
import io.github.zimbrel.qorvel.resources.list_then
import io.github.zimbrel.qorvel.resources.live_replay
import io.github.zimbrel.qorvel.tv.live.Look
import io.github.zimbrel.qorvel.tv.live.PICTOGRAM_GAP
import io.github.zimbrel.qorvel.tv.live.PICTOGRAM_HEIGHT
import io.github.zimbrel.qorvel.tv.live.Pictogram
import io.github.zimbrel.qorvel.tv.live.SeveralSign
import io.github.zimbrel.qorvel.tv.logo.ChannelLogo
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.ui.ReplaySign
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import kotlin.time.Instant
import kotlinx.coroutines.flow.collectLatest
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** What every row needs, the same for all of them. */
@Immutable
internal class RowContext(
    val lists: ChannelLists,
    val reads: RowReads,
    val guide: RowGuide,
    val logos: RowReads.Logos,
    val loader: LogoLoader?,
    val language: String,
    val now: State<Instant>,
    val level: RenderLevel,
    val heightScale: Float,
    /** The room for when a programme starts and ends, the same on every line. */
    val timesWidth: Dp,
    /** The channel in the window, null when nothing plays there: read line by line, for only those it leaves and reaches to change. */
    val shown: State<Channel?>,
    val onPlay: (Channel, group: String?) -> Unit,
    /** The names of the sources, by their identifiers. */
    val providers: Map<String, String> = emptyMap(),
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
        // Whole lines alone: what is left under them would show the top of one more.
        val shown = heights.shownIn(constraints.maxHeight - heights.heading)
        // Nothing is taken from outside: the list may be replaced before this composes again.
        val start by remember(cursor, shown) {
            derivedStateOf { cursor.line?.let { line -> cursor.lines?.windowStart(line, shown) } ?: 0 }
        }
        LaunchedEffect(cursor, context.guide, context.reads, context.now, shown) {
            snapshotFlow { RowGuide.windowOf(cursor.channelsAround(start, shown), context.now.value) }.collectLatest { window ->
                context.reads.awaitRest()
                context.guide.want(window)
            }
        }
        Column {
            PinnedHeading(ranked, lines.group, context.heightScale)
            Lines(cursor, ranked, lines, context, heights, shown, start)
        }
    }
}

/** The channels of the [shown] lines from [start] on, and of a few around them for the next keys to find them read. */
private fun ChannelListCursor.channelsAround(start: Int, shown: Int): List<Channel> {
    val channels = lines?.let { ranked.groups[it.group].channels }.orEmpty()
    val end = (start + shown + LINES_AHEAD).coerceAtMost(channels.size)
    return channels.subList((start - LINES_AHEAD).coerceIn(0, end), end).toList()
}

/** In pixels, the space under each line counted: a [card] for the selected line, a [row] for the others. */
@Immutable
private class LineHeights(density: Density, scale: Float) {
    val heading = with(density) { headingHeight(scale).roundToPx() }
    val card = with(density) { (CARD_HEIGHT * scale + GAP).roundToPx() }
    val row = with(density) { (ROW_HEIGHT * scale + GAP).roundToPx() }
    val gap = with(density) { GAP.roundToPx() }

    /** How many lines [room] has whole, the card among them. */
    fun shownIn(room: Int): Int = 1 + (room - card).coerceAtLeast(0) / row

    /** What [shown] lines take. */
    fun of(shown: Int): Int = card + (shown - 1) * row
}

/** The [shown] lines from [start] on. */
@Composable
private fun Lines(cursor: ChannelListCursor, ranked: RankedList, lines: ChannelLines, context: RowContext, heights: LineHeights, shown: Int, start: Int) {
    val state = rememberLazyListState(initialFirstVisibleItemIndex = start)
    // Before the next layout: the list would otherwise keep the line that was first, wherever a new list puts it.
    SideEffect { state.requestScrollToItem(start) }
    val density = LocalDensity.current
    LazyColumn(
        Modifier.height(with(density) { heights.of(shown).toDp() }),
        state = state,
        userScrollEnabled = false,
        // Room for any line to come first: a short list would otherwise scroll back to the heading already said above it.
        contentPadding = PaddingValues(bottom = with(density) { (heights.of(shown) - heights.row).toDp() }),
    ) {
        items(lines.size, key = lines::key, contentType = { lines[it]::class }) { index -> Line(cursor, ranked, lines, index, context, heights) }
    }
}

@Composable
private fun Line(cursor: ChannelListCursor, ranked: RankedList, lines: ChannelLines, index: Int, context: RowContext, heights: LineHeights) {
    val line = remember(lines, index) { lines[index] }
    val density = LocalDensity.current
    val mark = markOf(cursor, index)
    // Wherever the remote is: the lines would otherwise move as it leaves the column.
    val isCard = line is ChannelLine.Row && mark != LineMark.NONE
    val height = with(density) { ((if (isCard) heights.card else heights.row) - heights.gap).toDp() }
    Box(Modifier.padding(bottom = with(density) { heights.gap.toDp() })) {
        when (line) {
            is ChannelLine.Empty -> EmptyLine(cursor, ranked.groups[line.group].playlist, mark, context.level, height)
            is ChannelLine.Row -> {
                val group = ranked.groups[line.group]
                val channel = group.channels[line.channel]
                val tick by remember(cursor, channel) { derivedStateOf { cursor.ticked?.let { if (channel in it.channels) Tick.ALL else Tick.NONE } } }
                val playlist = if (group.playlist) context.lists.playlistOf(group.key) else null
                val its = playlist?.lineAt(line.channel, channel)
                val provider = playlist?.providerOf(channel, context.providers)
                if (its?.isMissing == true) MissingRow(its, mark, context.lists.showsNumbers, context.level, height, context.heightScale, provider = provider)
                else ChannelRow(channel, group.key, mark, cursor.ranking == ChannelRanking.THEME, context, height, tick, its, provider)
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

/** The group shown, with its country where there are two levels, and how many channels it has. */
@Composable
private fun PinnedHeading(ranked: RankedList, group: Int, heightScale: Float) = Row(
    Modifier.fillMaxWidth().padding(start = 8.dp, bottom = HEADING_GAP).height(HEADING_HEIGHT * heightScale),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    Text(
        ranked.fullTitle(group),
        Modifier.weight(1f, fill = false).alignByBaseline(),
        color = MaterialTheme.colorScheme.primary,
        style = cadranTitle(21.sp),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    val channels = ranked.groups[group].channels.size
    val missing = ranked.groups[group].missing.size
    // The line under it says that there is none.
    if (channels > 0) {
        Text(
            listOfNotNull(
                pluralStringResource(Res.plurals.list_group_channels, channels, LocalFormats.current.number(channels)),
                if (missing > 0) pluralStringResource(Res.plurals.list_playlist_missing, missing, LocalFormats.current.number(missing)) else null,
            ).joinToString(" · "),
            Modifier.alignByBaseline(),
            color = CadranColors.TextSecondary,
            style = cadranText(11.5.sp),
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** Under a menu or a panel, which would cover the end of what it says, nothing is said. */
@Composable
private fun EmptyLine(cursor: ChannelListCursor, isPlaylist: Boolean, mark: LineMark, level: RenderLevel, height: Dp) = ListLine(mark, level, height) {
    if (cursor.menu == null && cursor.hiddenItems == null && cursor.selectionPanel == null) EmptyGroup(isPlaylist, Modifier.padding(start = 15.dp))
}

@Composable
private fun EmptyGroup(isPlaylist: Boolean, modifier: Modifier) = Message(stringResource(if (isPlaylist) Res.string.list_playlist_empty else Res.string.list_group_empty), modifier)

@Composable
internal fun Message(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, color = CadranColors.TextSecondary, style = cadranText(12.sp), overflow = TextOverflow.Ellipsis)

/**
 * A channel: its number where the profile wants it, its logo and its name, with what it shows on the card of the selected one. On [line] of a playlist, its
 * number is that of the playlist, and where it comes from is said: its [provider], and the number it has there.
 */
@Composable
private fun ChannelRow(channel: Channel, group: String, mark: LineMark, showsCountry: Boolean, context: RowContext, height: Dp, tick: Tick?, line: PlaylistChannel?, provider: String?) {
    val delivered = context.lists.channels[channel] ?: return
    val details = delivered.numberedAs(line)
    val onPlay by rememberUpdatedState(context.onPlay)
    val isCard = mark != LineMark.NONE
    // While ticking, nothing plays: OK ticks the row. Under the remote, it does what the key does there.
    val plays = if (tick == null && !mark.isUnderRemote) Modifier.semantics { onClick { onPlay(channel, group); true } } else Modifier
    ListLine(mark, context.level, height, plays.ticked(tick?.let { tickSpoken(it) })) {
        if (tick != null) TickBox(tick, if (mark.isUnderRemote || tick.isWhole) MaterialTheme.colorScheme.primary else CadranColors.TextSecondary, Modifier.padding(start = 6.dp))
        val number = details.shownNumber(context.lists.showsNumbers)
        number?.toString()?.let { digits ->
            Text(
                digits,
                Modifier.padding(start = 3.dp).width(NUMBER_WIDTH * context.heightScale),
                color = if (mark.isUnderRemote) MaterialTheme.colorScheme.primary else CadranColors.TextSecondary,
                style = cadranTitle(if (digits.length <= USUAL_DIGITS) 11.sp else (LONG_NUMBER / digits.length).sp),
                textAlign = TextAlign.End,
                maxLines = 1,
                softWrap = false,
            )
        }
        val logo by context.reads.logoUrl(channel, context.logos)
        // As wide on the card, for the names to be under each other. Its name is told by the row.
        ChannelLogo(
            logo, details.name, number, context.loader, if (isCard) CARD_LOGO else ROW_LOGO, readSize = LOGO_READ_SIZE,
            Modifier.padding(start = LOGO_START).clearAndSetSemantics {}, beforeAsking = context.reads::awaitRest,
        )
        Column(Modifier.weight(1f).padding(start = LOGO_GAP, end = TEXT_END)) {
            val isOnScreen by remember(context, channel) { derivedStateOf { context.shown.value == channel } }
            Name(details, isCard, showsCountry, isOnScreen, context.heightScale)
            if (isCard) NowAndNext(channel, context) else OnAirLine(channel, context)
        }
        if (line != null) FromProvider(provider, delivered.shownNumber(context.lists.showsNumbers).takeIf { delivered.isProviderNumber }, Modifier.padding(end = 10.dp))
    }
}

/** The name, and what tells the channel from one of the same name; on the card, what the line can do as well, at its end. */
@Composable
private fun Name(details: EffectiveChannel, isCard: Boolean, showsCountry: Boolean, isOnScreen: Boolean, heightScale: Float) =
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            if (showsCountry) details.place.country?.let { CountryChip(it) }
            Text(
                details.name,
                Modifier.weight(1f, fill = false),
                color = CadranColors.Text,
                style = cadranText(if (isCard) 15.5.sp else 13.5.sp).copy(fontWeight = FontWeight.Bold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!isCard) details.mark?.let { Mark(it) }
            if (isOnScreen) {
                val said = stringResource(Res.string.list_on_screen)
                Spacer(Modifier.size(ON_SCREEN_SIZE).background(CadranColors.OnAir, CircleShape).semantics { contentDescription = said })
            }
        }
        if (isCard) Signs(details, PICTOGRAM_HEIGHT * heightScale)
    }

/** The quality its provider declares, that the line stands for several, and its replay, as the banner of the live screen draws them. */
@Composable
private fun Signs(details: EffectiveChannel, height: Dp) {
    val hasSeveral = details.variants.size > 1
    val quality = details.quality ?: details.mark
    if (quality != null || hasSeveral) {
        Row(horizontalArrangement = Arrangement.spacedBy(PICTOGRAM_GAP)) {
            quality?.let { Pictogram(it, Look.PLATE, height) }
            if (hasSeveral) SeveralSign(stringResource(Res.string.channel_qualities, details.variants.size.toString()), height)
        }
    }
    if (details.hasReplay) {
        val said = stringResource(Res.string.live_replay)
        ReplaySign(MaterialTheme.colorScheme.primary, REPLAY_SIZE, Modifier.semantics { contentDescription = said })
    }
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

/** When what the channel shows starts and ends, and its title if it has one, by itself for no other part of its line to be composed again with it; nothing where none is known. */
@Composable
private fun OnAirLine(channel: Channel, context: RowContext) {
    val onAir by remember(channel, context.guide, context.reads, context.now) {
        derivedStateOf {
            val now = context.now.value
            context.guide.onAir(channel, now)?.let { Shown(it.start, it.stop, it.title) }?.takeIf { it.title != null }
                ?: context.reads.onAirFromProvider(channel, now)?.let { Shown(it.start, it.stop, it.title) }
                ?: context.guide.onAir(channel, now)?.let { Shown(it.start, it.stop, it.title) }
        }
    }
    onAir?.let { TimesAndTitle(it, it.title.orEmpty(), CadranColors.TextSecondary, context.timesWidth) }
}

private data class Shown(val start: Instant, val stop: Instant?, val title: String?)

/** When a programme starts and ends, then its [title]: the titles are under each other, whatever the times. */
@Composable
private fun TimesAndTitle(programme: Shown, title: String, color: Color, timesWidth: Dp, modifier: Modifier = Modifier) = Row(modifier, Arrangement.spacedBy(TIMES_GAP)) {
    val formats = LocalFormats.current
    val times = remember(programme.start, programme.stop, formats) { listOfNotNull(programme.start, programme.stop).joinToString(TIMES_SEPARATOR, transform = formats::time) }
    val style = cadranText(TITLE_SIZE)
    Text(times, Modifier.width(timesWidth), color = if (color == CadranColors.TextSecondary) CadranColors.TagText else color, style = timesStyle(), maxLines = 1, softWrap = false)
    if (title.isNotEmpty()) Text(title, Modifier.weight(1f), color = color, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun timesStyle() = cadranText(TITLE_SIZE).copy(fontWeight = FontWeight.Bold)

/** What the longest times take, measured once for all the lines: a clock of 12 hours says more than its digits. */
@Composable
internal fun rememberTimesWidth(): Dp {
    val formats = LocalFormats.current
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val style = timesStyle()
    return remember(formats, density, measurer, style) {
        with(density) { formats.longestTimes().maxOf { measurer.measure("$it$TIMES_SEPARATOR$it", style, maxLines = 1, softWrap = false).size.width }.toDp() }
    }
}

/**
 * The programme on air, how far it is and the one after it; the room is kept, for nothing on the card to move when its guide comes. Until
 * then, the programme its line showed stays.
 */
@Composable
private fun NowAndNext(channel: Channel, context: RowContext) {
    val now = context.now
    val onAir by context.reads.onAir(channel, context.language)
    val before by remember(channel, context.guide, now) { derivedStateOf { context.guide.onAir(channel, now.value)?.let { Shown(it.start, it.stop, it.title) } } }
    val current = onAir.let { read -> if (read == null) before else read.current?.let { Shown(it.start, it.stop, it.title) } }
    val next = onAir?.next?.firstOrNull()
    val noTitle = stringResource(Res.string.list_no_title)
    val style = cadranText(TITLE_SIZE)
    if (current != null) TimesAndTitle(current, current.title ?: noTitle, CadranColors.Text, context.timesWidth, Modifier.padding(top = 2.dp))
    else Text("", Modifier.padding(top = 2.dp), style = style)
    Row(Modifier.padding(top = 5.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        if (current != null) ProgressLine(current.start, current.stop, now, Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
        if (next == null) Text("", style = style) else Text(
            stringResource(Res.string.list_then, LocalFormats.current.time(next.start), next.title ?: noTitle),
            Modifier.weight(NEXT_SHARE, fill = false),
            color = CadranColors.TextSecondary,
            style = style,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Lines read on each side of those on the screen, for the next key to find its line read. */
private const val LINES_AHEAD = 3

/** Of what is on, under the name: as large as it may be and stay smaller than it. */
internal val TITLE_SIZE = 13.25.sp
private const val TIMES_SEPARATOR = " – "
private val TIMES_GAP = 6.dp
private val HEADING_HEIGHT = 38.dp
private val HEADING_GAP = 2.dp

/** What the heading takes over the first line. */
internal fun headingHeight(heightScale: Float): Dp = HEADING_HEIGHT * heightScale + HEADING_GAP
private val CARD_HEIGHT = 88.dp
private val ROW_HEIGHT = 46.dp
private val GAP = 4.dp

/** As wide as it may be without the names and the times losing any of their room. */
private val LOGO_WIDTH = 48.dp

/** The room of a logo on a line: the guide gives it the same. */
internal val ROW_LOGO = DpSize(LOGO_WIDTH, 40.dp)
private val CARD_LOGO = DpSize(LOGO_WIDTH, 60.dp)

/** What every logo of a line or of a card is read in, here and in the guide: one picture is kept of it, not two. */
internal val LOGO_READ_SIZE = CARD_LOGO.height
private val LOGO_START = 6.dp
private val LOGO_GAP = 8.dp

/** Where the names start, after the number. */
internal val TEXT_START = LOGO_START + LOGO_WIDTH + LOGO_GAP
internal val TEXT_END = 8.dp
private val REPLAY_SIZE = 12.dp
private val ON_SCREEN_SIZE = 7.dp

/** The most the next programme takes, for one part of how far the current one is: that stays readable beside it, however narrow the line. */
private const val NEXT_SHARE = 3f
internal val NUMBER_WIDTH = 29.dp
private const val USUAL_DIGITS = 4

/** The size of a longer number for it to keep all its digits in [NUMBER_WIDTH], times how many it has. */
private const val LONG_NUMBER = 42f
