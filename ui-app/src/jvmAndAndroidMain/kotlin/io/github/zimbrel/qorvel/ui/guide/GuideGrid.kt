package io.github.zimbrel.qorvel.ui.guide

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.horizontalScrollAxisRange
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.db.GuideWindow
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.app_choose
import io.github.zimbrel.qorvel.resources.guide_watch
import io.github.zimbrel.qorvel.resources.list_no_guide
import io.github.zimbrel.qorvel.resources.list_no_title
import io.github.zimbrel.qorvel.resources.reminder_tag
import io.github.zimbrel.qorvel.tv.ui.TextOnTimeLine
import io.github.zimbrel.qorvel.tv.ui.drawTimeLine
import io.github.zimbrel.qorvel.tv.ui.outlinedOnTimeLine
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.timeLineReach
import io.github.zimbrel.qorvel.ui.ChannelLogo
import io.github.zimbrel.qorvel.ui.LogoImage
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.LocalUiFormats
import io.github.zimbrel.qorvel.ui.LogoReads
import io.github.zimbrel.qorvel.ui.lineKey
import io.github.zimbrel.qorvel.ui.lineOf
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.picture
import io.github.zimbrel.qorvel.ui.numbered
import io.github.zimbrel.qorvel.ui.providerName
import io.github.zimbrel.qorvel.ui.rememberLogoReads
import io.github.zimbrel.qorvel.ui.reminders.ProgrammeReminders
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import org.jetbrains.compose.resources.stringResource

/**
 * The time the grid shows: from [from] on, over a width in pixels, [pxPerMinute] of them for a minute. Read as the lines are placed and
 * drawn: moving along the hours composes nothing but the programmes that come in.
 */
@Stable
internal class GuideTime(private val held: HeldGuide, private val now: State<Instant>, val pxPerMinute: Float, private val width: Float, private val kept: Int) {
    val visible: Duration = (width / pxPerMinute * 60_000).toLong().milliseconds

    val span: ClosedRange<Instant> by derivedStateOf { guideSpan(now.value, kept = kept) }

    /** On what is on, the grid does not run with the clock: it starts where a half hour lets it. */
    private val onNow = Snapshot.withoutReadObservation { startFor(now.value) }

    val from: Instant get() = (held.from ?: onNow).within(span, visible)

    fun xOf(at: Instant): Float = px(at - from)

    fun px(time: Duration): Float = time.inWholeMilliseconds / 60_000f * pxPerMinute

    /** Moves by [px] towards what is to come; tells how many it went. */
    fun moveBy(px: Float): Float = px(held.move((px / pxPerMinute * 60_000).toLong().milliseconds, from, visible, span))

    /** What is read of the guide: more than what shows, for what comes in to be there, and the same one for half an hour. */
    val read: ClosedRange<Instant> by derivedStateOf { halfHourOf(from).let { (it - READ_AROUND)..(it + visible + READ_AROUND + HALF_HOUR) } }

    val showsNow: Boolean by derivedStateOf { now.value >= from && now.value < from + visible }
}

/**
 * The hours, then a line for each of [channels]: what it is, which a touch plays, and its programmes, each as long as it lasts, which a
 * touch opens. It goes along the hours and through the channels under the finger.
 */
@Composable
internal fun GuideGrid(
    held: HeldGuide,
    channels: List<Channel>,
    details: Map<Channel, EffectiveChannel>,
    lines: GuideLines,
    reminders: ProgrammeReminders,
    now: State<Instant>,
    current: Channel?,
    opensOn: Channel?,
    channelWidth: Dp,
    dpPerMinute: Float,
    onWatch: (Channel) -> Unit,
    onProgramme: (Airing) -> Unit,
    onNoGuide: () -> Unit,
    modifier: Modifier = Modifier,
    showsNumbers: Boolean = false,
    /** The days of the deepest replay of the list. */
    kept: Int = 0,
) = BoxWithConstraints(modifier.fillMaxSize()) {
    val density = LocalDensity.current
    val width = with(density) { (maxWidth - channelWidth).toPx() }
    val pxPerMinute = dpPerMinute * density.density
    val isOnNow by remember(held) { derivedStateOf { held.from == null } }
    val time = remember(held, isOnNow, held.nowAsked, width, pxPerMinute, kept) { GuideTime(held, now, pxPerMinute, width, kept) }
    val isMirrored = LocalLayoutDirection.current == LayoutDirection.Rtl
    // Under a finger that goes back towards the start of the line, what is to come comes in.
    val along = if (isMirrored) 1f else -1f
    val latest by rememberUpdatedState(time)
    val hours = rememberScrollableState { delta -> latest.moveBy(delta * along) * along }
    Reading(held, channels, lines, time)
    GridAims(held, channels, current) { latest.from.coerceAtLeast(now.value) }
    LaunchedEffect(held.group, channels.isEmpty()) {
        // Another channel plays since, chosen on another screen: its line is brought in as the first one was.
        val isInSight = held.isPlaced && (details.lineOf(held.placedOn) == current || current !in channels)
        if (isInSight || channels.isEmpty()) return@LaunchedEffect
        held.lines.scrollToItem(channels.indexOf(current ?: opensOn).coerceAtLeast(0))
        held.isPlaced = true
        held.placedOn = current
    }
    val logos = rememberLogoReads(held.lines, details)
    val lineHeight = LINE_HEIGHT * density.fontScale.coerceAtLeast(1f)
    val hoursHeight = HOURS_HEIGHT * density.fontScale.coerceAtLeast(1f)
    val linesHeight = with(density) { minOf(lineHeight.roundToPx() * channels.size, constraints.maxHeight - hoursHeight.roundToPx()).coerceAtLeast(0) }
    NowLine(time, now, linesHeight, Modifier.padding(start = channelWidth, top = hoursHeight - NOW_HEAD))
    Column(
        Modifier.fillMaxSize().gridKeys(held, channels, lines, { latest }, isMirrored).scrollable(hours, Orientation.Horizontal).semantics {
            val whole = { time.px(time.span.endInclusive - time.span.start - time.visible) }
            horizontalScrollAxisRange = ScrollAxisRange({ time.px(time.from - time.span.start) }, whole)
            scrollBy { x, _ -> time.moveBy(x * -along); true }
        },
    ) {
        Hours(time, channelWidth, hoursHeight)
        LazyColumn(Modifier.fillMaxSize(), held.lines) {
            itemsIndexed(channels, key = { _, it -> lineKey(it, details[it]?.variants.orEmpty().map { quality -> quality.channel }) }) { _, channel ->
                Line(held, channel, details[channel], logos, lines, reminders, time, now, channel == current, held.chosen, channelWidth, lineHeight, showsNumbers, onWatch, onProgramme, onNoGuide)
            }
        }
    }
    NothingThen(held, channels, lines, time, now, lineHeight, Modifier.padding(start = channelWidth, top = hoursHeight))
}

/**
 * Where the past has no programme of any channel in sight, it is said: a provider may send less of it than its replay keeps. It is said on the
 * line nearest to the middle that has a guide, which is empty then: a channel without any says so on its own.
 */
@Composable
private fun NothingThen(held: HeldGuide, channels: List<Channel>, lines: GuideLines, time: GuideTime, now: State<Instant>, lineHeight: Dp, modifier: Modifier) {
    val at by remember(held, channels, lines, time, now) {
        derivedStateOf {
            val from = time.from
            val until = from + time.visible
            if (until > now.value) return@derivedStateOf null
            val layout = held.lines.layoutInfo
            val shown = layout.visibleItemsInfo.mapNotNull { line -> channels.getOrNull(line.index)?.let { line to it } }
            if (!lines.hasRead(shown.map { it.second }, from, until)) return@derivedStateOf null
            val guided = shown.filter { (_, channel) -> !lines.of(channel).isNullOrEmpty() }
            if (guided.any { (_, channel) -> lines.of(channel).orEmpty().any { it.start < until && it.stop > from } }) return@derivedStateOf null
            guided.minByOrNull { (line, _) -> abs(line.offset + line.size / 2 - layout.viewportSize.height / 2) }?.first?.index
        }
    }
    at?.let { index ->
        Box(modifier.fillMaxSize().clipToBounds()) {
            Box(
                Modifier.offset { IntOffset(0, held.lines.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.offset ?: 0) }
                    .fillMaxWidth().height(lineHeight).padding(horizontal = NO_GUIDE_PADDING),
                Alignment.Center,
            ) {
                BasicText(stringResource(Res.string.list_no_guide), style = text(14, CadranColors.TextSecondary), maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * The time, a line from under the hours down to the last channel, where the past of the programmes on air ends. It is under the lines: it
 * shows between the programmes and where there is none, and each programme it crosses draws its part of it, under its title. It is drawn
 * once: the time that passes, as the grid that goes along the hours, only moves its layer.
 *
 * @param linesHeight what the channels take of the screen, in pixels.
 */
@Composable
private fun NowLine(time: GuideTime, now: State<Instant>, linesHeight: Int, modifier: Modifier) {
    val accent = LocalUiAppColors.current.accent
    val isMirrored = LocalLayoutDirection.current == LayoutDirection.Rtl
    val density = LocalDensity.current
    val halfWidth = with(density) { (NOW_HEAD / 2).roundToPx() }
    // Cut at the edge of the channels, which it slides under as the grid moves.
    Box(modifier.fillMaxWidth().height(with(density) { (NOW_HEAD.roundToPx() + linesHeight).toDp() }).clipToBounds()) {
        Spacer(
            Modifier.width(with(density) { (halfWidth * 2).toDp() }).fillMaxHeight()
                .graphicsLayer {
                    // On a whole pixel: it is sharp. At another time of the days it is out of the window, which cuts it.
                    val x = time.xOf(now.value).coerceIn(-size.width, time.px(time.visible) + size.width).roundToInt() - halfWidth
                    translationX = (if (isMirrored) -x else x).toFloat()
                }
                .drawBehind {
                    val middle = halfWidth.toFloat()
                    if (linesHeight > 0) drawTimeLine(middle, accent, top = middle)
                    drawCircle(accent, middle, Offset(middle, middle))
                },
        )
    }
}

/** [x] from the start of what is drawn, from its left. */
private fun DrawScope.fromLeft(x: Int): Float = if (layoutDirection == LayoutDirection.Ltr) x.toFloat() else size.width - x

/** Has what the screen shows read, a few lines more on each side, while the grid is there. */
@Composable
private fun Reading(held: HeldGuide, channels: List<Channel>, lines: GuideLines, time: GuideTime) {
    LaunchedEffect(lines) { lines.run() }
    LaunchedEffect(lines, channels, time) {
        snapshotFlow {
            val shown = held.lines.layoutInfo.visibleItemsInfo
            val first = ((shown.firstOrNull()?.index ?: held.lines.firstVisibleItemIndex) - LINES_AROUND).coerceAtLeast(0)
            val last = ((shown.lastOrNull()?.index ?: (first + LINES_AT_FIRST)) + LINES_AROUND).coerceAtMost(channels.lastIndex)
            GuideWindow(if (first <= last) channels.subList(first, last + 1).toList() else emptyList(), time.read.start, time.read.endInclusive)
        }.collect(lines::want)
    }
}

/** The half hours. */
@Composable
private fun Hours(time: GuideTime, channelWidth: Dp, height: Dp) {
    val shown = time.read
    val halves = remember(shown) { generateSequence(shown.start) { it + HALF_HOUR }.takeWhile { it <= shown.endInclusive }.toList() }
    val formats = LocalUiFormats.current
    Layout(
        content = {
            halves.forEach { BasicText(formats.time(it), style = text(13, CadranColors.TextSecondary, FontWeight.Bold), maxLines = 1, softWrap = false) }
        },
        Modifier.fillMaxWidth().height(height).padding(start = channelWidth).clipToBounds(),
    ) { hours, constraints ->
        val placed = hours.map { it.measure(Constraints()) }
        // One half hour in two, or in more, where the texts are too large for each: always the same ones, wherever the grid goes.
        val step = ceil((placed.maxOf { it.width } + HOURS_APART.toPx()) / time.px(HALF_HOUR)).toInt().coerceAtLeast(1)
        layout(constraints.maxWidth, constraints.maxHeight) {
            placed.forEachIndexed { index, hour -> if (numberOf(halves[index]).mod(step) == 0) hour.placeRelative((time.xOf(halves[index]) + 4.dp.toPx()).roundToInt(), (constraints.maxHeight - hour.height) / 2) }
        }
    }
}

@Composable
private fun Line(
    held: HeldGuide, channel: Channel, details: EffectiveChannel?, logos: LogoReads?, lines: GuideLines, reminders: ProgrammeReminders, time: GuideTime, now: State<Instant>, isCurrent: Boolean, chosen: Airing?,
    channelWidth: Dp, height: Dp, showsNumbers: Boolean, onWatch: (Channel) -> Unit, onProgramme: (Airing) -> Unit, onNoGuide: () -> Unit,
) = Row(Modifier.fillMaxWidth().height(height)) {
    val name = details.title()
    ChannelCell(channel, name, details?.number ?: 0, showsNumbers, logos, isCurrent, hasRoomForBoth = channelWidth >= ROOM_FOR_BOTH, { onWatch(channel) }, Modifier.width(channelWidth).fillMaxHeight().aimedCell(held, GridAim(channel, null)) { it.time == null })
    val programmes = lines.of(channel)
    val chosenHere = chosen?.takeIf { it.channel == channel }?.programme?.start
    when {
        programmes == null -> Spacer(Modifier.weight(1f))
        // It leads to the choice of one.
        programmes.isEmpty() -> NoGuide(time, now, onNoGuide, Modifier.weight(1f).fillMaxHeight().aimedCell(held, GridAim(channel, time.from)) { it.time != null })
        else -> Programmes(held, channel, name, programmes, details, reminders, time, now, chosenHere, onProgramme, Modifier.weight(1f).fillMaxHeight())
    }
}

/** The line of a channel without any programme, over the line of the time. */
@Composable
private fun NoGuide(time: GuideTime, now: State<Instant>, onNoGuide: () -> Unit, modifier: Modifier) = Row(
    modifier.clickable(role = Role.Button, onClick = onNoGuide).padding(horizontal = NO_GUIDE_PADDING), Arrangement.spacedBy(NO_GUIDE_GAP), Alignment.CenterVertically,
) {
    val lineAt by remember(time, now) { derivedStateOf { time.xOf(now.value).roundToInt() } }
    val told = remember { TextOnTimeLine() }
    val command = remember { TextOnTimeLine(isOfItsColour = true) }
    BasicText(
        stringResource(Res.string.list_no_guide),
        Modifier.weight(1f, fill = false).outlinedOnTimeLine(told, { CadranColors.Night }) { fromLeft(lineAt - NO_GUIDE_PADDING.roundToPx()) },
        style = text(14, CadranColors.TextSecondary), onTextLayout = told::onLayout, maxLines = 2, overflow = TextOverflow.Ellipsis,
    )
    BasicText(
        stringResource(Res.string.app_choose),
        Modifier.outlinedOnTimeLine(command, { CadranColors.Night }) { fromLeft(lineAt - NO_GUIDE_PADDING.roundToPx() - told.width - NO_GUIDE_GAP.roundToPx()) },
        style = text(14, LocalUiAppColors.current.accent, FontWeight.Bold), onTextLayout = command::onLayout, maxLines = 1,
    )
}

/** What the guide calls a channel, as the list does: its number when its provider gives it no name. */
internal fun EffectiveChannel?.title(): String = this?.name?.ifBlank { null } ?: this?.number?.toString().orEmpty()

/** What the channel of a line is: its logo and its name, or in a narrow column the first where there is one. */
@Composable
private fun ChannelCell(channel: Channel, name: String, number: Int, showsNumber: Boolean, logos: LogoReads?, isCurrent: Boolean, hasRoomForBoth: Boolean, onWatch: () -> Unit, modifier: Modifier) {
    val accent = LocalUiAppColors.current.accent
    val watch = stringResource(Res.string.guide_watch)
    Box(
        modifier.drawBehind {
            if (!isCurrent) return@drawBehind
            val mark = 3.dp.toPx()
            drawRect(accent, Offset(if (layoutDirection == LayoutDirection.Ltr) 0f else size.width - mark, 0f), Size(mark, size.height))
        }.clickable(role = Role.Button, onClickLabel = watch, onClick = onWatch).semantics { selected = isCurrent }.padding(start = 9.dp, end = 6.dp),
        Alignment.CenterStart,
    ) {
        val named = @Composable {
            BasicText(
                if (showsNumber) name.numbered(number, isShown = true) else providerName(name), style = text(13, if (isCurrent) accent else CadranColors.Text, FontWeight.Bold),
                maxLines = 3, overflow = TextOverflow.Ellipsis,
            )
        }
        when {
            logos == null -> named()
            hasRoomForBoth -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { ChannelLogo(channel, name, number, logos); named() }
            else -> when (val picture = logos.picture(channel)) {
                null -> named()
                else -> {
                    LogoImage(picture, contentDescription = providerName(name), Modifier.align(Alignment.Center))
                    if (showsNumber) BasicText(number.toString(), Modifier.align(Alignment.TopStart).padding(top = 2.dp), style = text(11, CadranColors.TextSecondary), maxLines = 1)
                }
            }
        }
    }
}

/** The programmes of a line. As the grid moves they are placed again, not composed again; the one cut by the edge keeps its title in sight. */
@Composable
private fun Programmes(
    held: HeldGuide, channel: Channel, name: String, programmes: List<ListedProgramme>, details: EffectiveChannel?, reminders: ProgrammeReminders, time: GuideTime, now: State<Instant>,
    chosen: Instant?, onProgramme: (Airing) -> Unit, modifier: Modifier,
) {
    val read = time.read
    val shown = remember(programmes, read) { programmes.filter { it.start < read.endInclusive && it.stop > read.start } }
    Layout(
        content = { shown.forEach { key(it.start) { Programme(held, channel, name, it, details, reminders, time, now, it.start == chosen, onProgramme) } } },
        modifier.padding(vertical = 2.dp).clipToBounds(),
    ) { cells, constraints ->
        val gap = 3.dp.roundToPx()
        val placed = cells.mapIndexed { index, cell ->
            val from = time.xOf(shown[index].start).roundToInt()
            val to = time.xOf(shown[index].stop).roundToInt() - gap
            if (to <= 0 || from >= constraints.maxWidth) return@mapIndexed null
            val start = from.coerceAtLeast(0)
            // One that goes far past the window is not laid out for hours that nobody sees.
            start to cell.measure(Constraints.fixed((to - start).coerceIn(1, constraints.maxWidth * 2), constraints.maxHeight))
        }
        layout(constraints.maxWidth, constraints.maxHeight) { placed.forEach { cell -> cell?.let { (x, programme) -> programme.placeRelative(x, 0) } } }
    }
}

@Composable
private fun Programme(
    held: HeldGuide, channel: Channel, name: String, programme: ListedProgramme, details: EffectiveChannel?, reminders: ProgrammeReminders, time: GuideTime, now: State<Instant>, isChosen: Boolean,
    onProgramme: (Airing) -> Unit,
) {
    val kind by remember(programme, details) { derivedStateOf { kindOf(programme, details, now.value) } }
    val lineReach = with(LocalDensity.current) { timeLineReach() }
    // From where the cell starts to show, null where the line does not touch it: what it does not reach draws nothing for it.
    val lineAt by remember(time, now, programme, lineReach) {
        derivedStateOf {
            val at = time.xOf(now.value).roundToInt()
            val from = time.xOf(programme.start).roundToInt().coerceAtLeast(0)
            if (at in from - lineReach..time.xOf(programme.stop).roundToInt() + lineReach) at - from else null
        }
    }
    val laid = remember { TextOnTimeLine() }
    val accent = LocalUiAppColors.current.accent
    val formats = LocalUiFormats.current
    val title = programme.title ?: stringResource(Res.string.list_no_title)
    val said = "${providerName(title)}, ${providerName(name)}, ${formats.shortDay(programme.start)}, ${formats.time(programme.start)} – ${formats.time(programme.stop)}"
    val open = { onProgramme(Airing(channel, programme)) }
    val isReminded by remember(reminders, programme) { derivedStateOf { reminders.isSet(channel, programme.start) } }
    val tag = stringResource(Res.string.reminder_tag)
    Box(
        Modifier.aimedCell(held, GridAim(channel, programme.start)) { it.isIn(programme) }
            .drawBehind {
                val corner = CornerRadius(CELL_RADIUS.toPx())
                drawRoundRect(if (isChosen) accent else toneOf(kind), cornerRadius = corner)
                val at = lineAt ?: return@drawBehind
                if (kind == ProgrammeKind.ON_AIR) {
                    // Its past ends right under the line of the time.
                    val elapsed = at.toFloat().coerceIn(0f, size.width)
                    val from = if (layoutDirection == LayoutDirection.Ltr) 0f else size.width - elapsed
                    clipRect(left = from, right = from + elapsed) { drawRoundRect(if (isChosen) CadranColors.SelectedElapsed else CadranColors.ProgrammeElapsed, cornerRadius = corner) }
                }
                // Under the title, which stays whole. Not cut by the round corners: it is the same there as between the programmes.
                clipRect { drawTimeLine(fromLeft(at), accent) }
            }
            .clip(RoundedCornerShape(CELL_RADIUS))
            .drawWithContent {
                drawContent()
                if (!isReminded) return@drawWithContent
                // Where the cell starts to show: its end may be far from the window.
                val from = 7.dp.toPx()
                drawCircle(if (isChosen) CadranColors.OnAccent else accent, 3.dp.toPx(), Offset(if (layoutDirection == LayoutDirection.Ltr) from else size.width - from, from))
            }
            .clickable(role = Role.Button, onClick = open)
            .clearAndSetSemantics { contentDescription = if (isReminded) "$said, $tag" else said; role = Role.Button; selected = isChosen; onClick { open(); true } }
            .padding(horizontal = CELL_PADDING),
        Alignment.CenterStart,
    ) {
        BasicText(
            providerName(title),
            if (kind != ProgrammeKind.ON_AIR) Modifier
            else Modifier.outlinedOnTimeLine(laid, { if (isChosen) accent else CadranColors.Night }) { lineAt?.let { fromLeft(it - CELL_PADDING.roundToPx()) } },
            onTextLayout = if (kind == ProgrammeKind.ON_AIR) laid::onLayout else null,
            style = text(
                14,
                when {
                    isChosen -> CadranColors.OnAccent
                    kind == ProgrammeKind.OVER -> CadranColors.TextSecondary
                    kind == ProgrammeKind.REPLAYABLE -> CadranColors.TagText
                    else -> CadranColors.Text
                },
                FontWeight.Bold,
            ),
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun toneOf(kind: ProgrammeKind) = when (kind) {
    ProgrammeKind.OVER, ProgrammeKind.REPLAYABLE -> CadranColors.ProgrammePast
    ProgrammeKind.ON_AIR -> CadranColors.ProgrammeOnAir
    ProgrammeKind.TO_COME -> CadranColors.ProgrammeToCome
}

private val HALF_HOUR = 30.minutes
private val READ_AROUND = 60.minutes

/** The lines read beyond the screen on each side, and those before it is known how many show. */
private const val LINES_AROUND = 4
private const val LINES_AT_FIRST = 12
private val LINE_HEIGHT = 58.dp

/** A column narrower than that has the logo alone. */
private val ROOM_FOR_BOTH = 120.dp
private val HOURS_HEIGHT = 28.dp
private val HOURS_APART = 8.dp

/** What the line of the time starts with, under the hours: as wide as high. */
private val NOW_HEAD = 6.dp
private val CELL_RADIUS = 5.dp
private val CELL_PADDING = 8.dp
private val NO_GUIDE_PADDING = 12.dp
private val NO_GUIDE_GAP = 12.dp
