package io.github.zimbrel.qorvel.ui.guide

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.core.catchup.keptReplayDays
import io.github.zimbrel.qorvel.core.db.GuideWindow
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.EffectiveGroup
import io.github.zimbrel.qorvel.core.overlay.EffectiveList
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.groups_title
import io.github.zimbrel.qorvel.resources.guide_now
import io.github.zimbrel.qorvel.resources.guide_today
import io.github.zimbrel.qorvel.resources.guide_tonight
import io.github.zimbrel.qorvel.resources.hidden_items_group
import io.github.zimbrel.qorvel.resources.list_empty
import io.github.zimbrel.qorvel.resources.list_no_guide
import io.github.zimbrel.qorvel.resources.live_back_to_channel
import io.github.zimbrel.qorvel.resources.live_blocked
import io.github.zimbrel.qorvel.resources.live_loading
import io.github.zimbrel.qorvel.resources.live_pause_action
import io.github.zimbrel.qorvel.resources.live_play_action
import io.github.zimbrel.qorvel.resources.live_refreshing
import io.github.zimbrel.qorvel.resources.menu_remove_recent
import io.github.zimbrel.qorvel.resources.short_menu_guide
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.live.LiveReplay
import io.github.zimbrel.qorvel.tv.live.failureText
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.HeightClass
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.LocalUiFormats
import io.github.zimbrel.qorvel.ui.PreparingScreen
import io.github.zimbrel.qorvel.ui.Sign
import io.github.zimbrel.qorvel.ui.SignImage
import io.github.zimbrel.qorvel.ui.WidthClass
import io.github.zimbrel.qorvel.ui.WindowSizeClass
import io.github.zimbrel.qorvel.ui.keys.LocalKeyAim
import io.github.zimbrel.qorvel.ui.lineOf
import io.github.zimbrel.qorvel.ui.live.EditTold
import io.github.zimbrel.qorvel.ui.live.ListEdits
import io.github.zimbrel.qorvel.ui.live.LiveSession
import io.github.zimbrel.qorvel.ui.live.Named
import io.github.zimbrel.qorvel.ui.live.Notice
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.live.title
import io.github.zimbrel.qorvel.ui.providerName
import io.github.zimbrel.qorvel.ui.rememberWindowSizeClass
import io.github.zimbrel.qorvel.ui.reminders.ProgrammeReminders
import io.github.zimbrel.qorvel.ui.reminders.rememberProgrammeReminders
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.flow.flowOf
import org.jetbrains.compose.resources.stringResource

/** What plays while the guide is read: its [session], its picture, which [video] draws, and the way back to its screen. */
@Stable
class GuidePlaying(val session: LiveSession<Channel>, val video: @Composable (Modifier) -> Unit, val onOpen: () -> Unit)

/**
 * The guide: the channels of a group, a line each, over the hours. A touch on a channel plays it, one on a programme opens its sheet. What
 * plays goes on: reduced to a bar over the grid of a phone held upright, away when it is held sideways, whole over that of a small tablet,
 * and beside what is said of a programme in a wide window. No size of the window opens its stream again.
 *
 * @param onWatch a channel is to be watched, among those of the group shown.
 * @param gaps the screen where the guide of a channel is chosen, and what closes it.
 * @param edits takes a channel out of those watched last, and tells it; null where the list is not changed.
 * @param pictureAlone the window is the small one of the system, which no finger reaches inside: nothing but the picture and what is said of it.
 */
@Composable
fun GuideScreen(
    source: GuideSource,
    held: HeldGuide,
    grouping: ListGrouping,
    playing: GuidePlaying?,
    onWatch: (Channel, group: EffectiveGroup) -> Unit,
    onReplay: (Channel, LiveReplay, group: EffectiveGroup) -> Unit,
    gaps: @Composable (onClose: () -> Unit) -> Unit,
    modifier: Modifier = Modifier,
    sizeClass: WindowSizeClass = rememberWindowSizeClass(),
    pictureAlone: Boolean = false,
    edits: ListEdits? = null,
) {
    val list by produceState<EffectiveList?>(null, source, grouping) { source.list(grouping).collect { value = it } }
    val now = produceState(source.clock.now(), source) { source.now.collect { value = it } }
    val lines = remember(source) { GuideLines(source.windows) }
    val reminders = rememberProgrammeReminders(source.reminders)
    // Moved with the layout, never made again: the surface of the engine is bound once, whatever the size of the window.
    val picture = remember(playing?.session) { playing?.let { movableContentOf { m: Modifier -> it.video(m) } } }
    if (pictureAlone && playing != null && picture != null) return Box(modifier.fillMaxSize().background(Color.Black)) {
        picture(Modifier.fillMaxSize())
        Notice(playing.session.playback.collectAsState().value, playing.session, offersChoices = false)
    }
    val shown = list ?: return PreparingScreen(modifier)
    if (held.panel == GuidePanel.GAPS) return Box(modifier) { gaps { held.panel = GuidePanel.NONE } }
    val groups = remember(shown) { shown.groups.filter { it.channels.isNotEmpty() } }
    val current = playing?.session?.state?.collectAsState()?.value?.channel?.let { shown.lineOf(it) ?: it }
    val opensOn = remember(shown, held.opensOn) { held.opensOn.firstNotNullOfOrNull(shown::lineOf) }
    val group = remember(groups, held.group, current, opensOn) {
        // The channels watched last are shown when they are asked for: a channel has its neighbours in a group of its own.
        val own = groups.filter { it.container != OrderContainer.Recent }
        groups.firstOrNull { it.key == held.group } ?: own.firstOrNull { current in it.channels } ?: own.firstOrNull { opensOn in it.channels } ?: own.firstOrNull()
    }
    if (group == null) return Box(modifier.fillMaxSize().padding(24.dp), Alignment.Center) {
        BasicText(stringResource(Res.string.list_empty), style = text(15, CadranColors.TextSecondary, align = TextAlign.Center))
    }
    LaunchedEffect(group.key) { held.settle(group.key) }
    val watch = { channel: Channel -> held.panel = GuidePanel.NONE; held.placedOn = channel; onWatch(channel, group) }
    val replay = { channel: Channel, programme: LiveReplay -> held.panel = GuidePanel.NONE; held.placedOn = channel; onReplay(channel, programme, group) }
    val aims = LocalKeyAim.current
    // Offered of a programme chosen among them alone, and not of what plays.
    val leaveRecent = held.chosen?.takeIf { edits != null && group.container == OrderContainer.Recent && it.channel in group.channels }?.let { (channel, programme) ->
        {
            val at = group.channels.indexOf(channel)
            held.putAwayChosen()
            // The keys go to the line that takes its place.
            val next = group.channels.getOrNull(at + 1) ?: group.channels.getOrNull(at - 1)
            if (aims.isOn && next != null) held.aim = GridAim(next, maxOf(programme.start, held.from ?: now.value))
            edits?.make(OrganizeGesture.RemoveFromRecent(setOf(channel)), Named(channel = shown.channels[channel]?.name)) ?: Unit
        }
    }
    val kept = remember(shown) { shown.channels.values.maxOfOrNull { keptReplayDays(it.hasReplay, it.replayDays) } ?: 0 }
    val span by remember(kept) { derivedStateOf { guideSpan(now.value, kept = kept) } }
    LaunchedEffect(held, span) { held.keepIn(span) }
    val isShort = sizeClass.height == HeightClass.SHORT
    val isWide = sizeClass.width == WidthClass.EXPANDED && !isShort
    val isNarrow = sizeClass.width == WidthClass.COMPACT && !isShort
    // What plays: a programme seen again, or what is on.
    val shows = playing?.let {
        val state by it.session.state.collectAsState()
        val onAir = onAirOf(shown.lineOf(state.channel) ?: state.channel, source, now)
        state.replay?.let { replay -> ListedProgramme(replay.slot.start, replay.slot.end, replay.title) } ?: onAir
    }
    // Large texts have their names cut in the middle of the words otherwise; beyond, no room would be left to the programmes.
    val nameScale = LocalDensity.current.fontScale.coerceIn(1f, 1.55f)
    val grid: @Composable (Modifier) -> Unit = { m ->
        GuideGrid(
            held, group.channels, shown.channels, lines, reminders, now, current,
            opensOn = opensOn,
            channelWidth = (if (isNarrow) 92.dp else 150.dp) * nameScale, dpPerMinute = if (isWide) 3.8f else 3.3f,
            onWatch = watch, onProgramme = { held.touched(it, isDescribedBeside = isWide) }, onNoGuide = { held.panel = GuidePanel.GAPS }, m, shown.showsNumbers, kept,
        )
    }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val pictureHeight = maxHeight * 0.41f
        Column(Modifier.fillMaxSize().under(held.panel != GuidePanel.NONE), horizontalAlignment = Alignment.CenterHorizontally) {
            when {
                isShort -> Unit
                isWide -> {
                    val described = held.chosen ?: shows?.let { Airing(current!!, it) }
                    if (described != null || playing != null) Described(described, shown.channels, source, reminders, now, playing, picture, watch, replay, leaveRecent)
                }
                playing == null || picture == null -> Unit
                isNarrow -> PlayingBar(playing, picture, shown.channels[current].title(), shows?.title)
                else -> picture(Modifier.heightIn(max = pictureHeight).aspectRatio(16f / 9f).leadsBack(playing, shown.channels[current].title()))
            }
            if (!isNarrow) Commands(held, group, now)
            grid(Modifier.weight(1f))
            // Under the thumb of the hand that holds the phone.
            if (isNarrow) Commands(held, group, now)
            edits?.let { EditTold(it) }
        }
        when (held.panel) {
            GuidePanel.NONE, GuidePanel.GAPS -> Unit
            GuidePanel.GROUPS -> Groups(groups, group, held)
            GuidePanel.DAYS -> Days(held, now.value, kept)
            GuidePanel.PROGRAMME -> held.chosen?.let {
                ProgrammePanel(it, shown.channels[it.channel], source.programme, reminders, now.value, watch, replay, onClose = { held.panel = GuidePanel.NONE }, leaveRecent)
            }
        }
    }
}

/** What [channel] shows, as the guide has it; null as long as nothing is known. */
@Composable
private fun onAirOf(channel: Channel, source: GuideSource, now: State<Instant>): ListedProgramme? {
    val half by remember { derivedStateOf { halfHourOf(now.value) } }
    val read by produceState<List<ListedProgramme>>(emptyList(), source, channel, half) {
        source.windows(flowOf(GuideWindow(listOf(channel), half, half + 1.hours))).collect { value = it.rows.single() }
    }
    val shown by remember { derivedStateOf { now.value.let { at -> read.lastOrNull { it.start <= at }?.takeIf { at < it.stop } } } }
    return shown
}

/** What plays, over the grid of a phone: its picture made small, what it is, and its pause. A touch goes back to its screen. */
@Composable
private fun PlayingBar(playing: GuidePlaying, picture: @Composable (Modifier) -> Unit, name: String, title: String?) {
    val state by playing.session.state.collectAsState()
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).background(CadranColors.Banner)
            .clickable(onClickLabel = stringResource(Res.string.live_back_to_channel), role = Role.Button, onClick = playing.onOpen),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        picture(Modifier.size(114.dp, 64.dp).background(Color.Black))
        Column(Modifier.weight(1f)) {
            val said = playing.said()
            val line = said ?: title?.let { providerName(it) }
            BasicText(line ?: providerName(name), style = text(15, CadranColors.Text, FontWeight.Bold), maxLines = if (said != null) 2 else 1, overflow = TextOverflow.Ellipsis)
            if (line != null) BasicText(providerName(name), style = text(13, CadranColors.TextSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val label = stringResource(if (state.paused) Res.string.live_play_action else Res.string.live_pause_action)
        Box(Modifier.size(56.dp).clickable(role = Role.Button, onClick = playing.session::togglePause).semantics { contentDescription = label }, Alignment.Center) {
            SignImage(if (state.paused) Sign.PLAY else Sign.PAUSE, CadranColors.Text, 26.sp)
        }
    }
}

/** What is said of the channel when it does not play: a small picture says nothing. */
@Composable
private fun GuidePlaying.said(): String? = when (val playback = session.playback.collectAsState().value) {
    LivePlayback.Loading, LivePlayback.Reconnecting -> stringResource(Res.string.live_loading)
    LivePlayback.Refreshing -> stringResource(Res.string.live_refreshing)
    is LivePlayback.Failed -> failureText(playback.cause, isReplay = session.state.collectAsState().value.replay != null)
    // Its own screen asks for the PIN: a touch leads there.
    is LivePlayback.Blocked -> stringResource(Res.string.live_blocked)
    else -> null
}

/** Over the grid of a wide window: the programme chosen, or the one that plays, and the picture beside it. */
@Composable
private fun Described(
    airing: Airing?, channels: Map<Channel, EffectiveChannel>, source: GuideSource, reminders: ProgrammeReminders, now: State<Instant>, playing: GuidePlaying?, picture: (@Composable (Modifier) -> Unit)?,
    onWatch: (Channel) -> Unit, onReplay: (Channel, LiveReplay) -> Unit, onLeaveRecent: (() -> Unit)?,
) = Row(Modifier.fillMaxWidth().height(212.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.2f)).padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(16.dp)) {
    Column(Modifier.weight(1f)) {
        if (airing == null) {
            BasicText(stringResource(Res.string.list_no_guide), style = text(15, CadranColors.TextSecondary))
        } else {
            // In large texts what is said goes under the finger: what may be done stays in sight.
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) { ProgrammeText(airing, channels[airing.channel], source.programme, titleSize = 24, summaryLines = 2) }
            ReminderSaid(airing, reminders, Modifier.padding(top = 6.dp))
            FlowRow(Modifier.padding(top = 10.dp), Arrangement.spacedBy(10.dp), Arrangement.spacedBy(8.dp)) {
                ProgrammeActions(airing, channels[airing.channel], reminders, now.value, onWatch, onReplay)
                onLeaveRecent?.let { GuideButton(stringResource(Res.string.menu_remove_recent), isMain = false, it) }
            }
        }
    }
    if (playing != null && picture != null) {
        picture(Modifier.width(270.dp).aspectRatio(16f / 9f).leadsBack(playing, channels[channels.lineOf(playing.session.state.collectAsState().value.channel)].title()))
    }
}

/** The picture of what plays: a touch goes back to its screen; [name] is its channel, for who does not see it. */
@Composable
private fun Modifier.leadsBack(playing: GuidePlaying, name: String): Modifier =
    clickable(onClickLabel = stringResource(Res.string.live_back_to_channel), role = Role.Button, onClick = playing.onOpen).semantics { contentDescription = name }

/** The group, the day, and the two hours one goes to: now, and the evening. */
@Composable
private fun Commands(held: HeldGuide, group: EffectiveGroup, now: State<Instant>) {
    val formats = LocalUiFormats.current
    val day by remember(held) { derivedStateOf { dayShown(held.from, now.value) } }
    val isToday by remember(held) { derivedStateOf { day == dayStart(now.value) } }
    FlowRow(Modifier.fillMaxWidth().background(CadranColors.Surface).padding(horizontal = 6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        val title = group.title()
        // Where one line is too short for all of them, two by two; the day goes under the name of the group rather than cut it.
        FlowRow {
            Command(title, "${stringResource(Res.string.hidden_items_group)}, $title", LocalUiAppColors.current.accent, isList = true) { held.panel = GuidePanel.GROUPS }
            val today = stringResource(Res.string.guide_today)
            Command(if (isToday) today else formats.shortDay(day), if (isToday) today else formats.day(day), CadranColors.Text, isList = true) { held.panel = GuidePanel.DAYS }
        }
        Row {
            val onAir = stringResource(Res.string.guide_now)
            Command(onAir, onAir, if (held.from == null) CadranColors.TextSecondary else CadranColors.Text) { held.goTo(null) }
            val tonight = stringResource(Res.string.guide_tonight)
            Command(tonight, tonight, CadranColors.Text) { held.goTo(evening(now.value) - BEFORE_THE_EVENING) }
        }
    }
}

@Composable
private fun Command(label: String, said: String, color: Color, isList: Boolean = false, onClick: () -> Unit) = Row(
    Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 9.dp).semantics(mergeDescendants = true) { contentDescription = said },
    Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
) {
    BasicText(label, Modifier.weight(1f, fill = false), style = text(15, color, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (isList) SignImage(Sign.OPEN, CadranColors.TextSecondary, 18.sp)
}

/** The name of the group, as the list calls it. */
@Composable
internal fun EffectiveGroup.title(): String = LiveGroup(key, name, emptyList()).title()

@Composable
private fun Groups(groups: List<EffectiveGroup>, shown: EffectiveGroup, held: HeldGuide) = Panel(stringResource(Res.string.groups_title), { held.panel = GuidePanel.NONE }) {
    val formats = LocalUiFormats.current
    PanelTitle(stringResource(Res.string.groups_title))
    LazyColumn {
        items(groups, key = { it.key }) { group -> Choice(providerName(group.title()), formats.number(group.channels.size), group.key == shown.key) { held.show(group.key) } }
    }
}

@Composable
private fun Days(held: HeldGuide, now: Instant, kept: Int) {
    val chosen = remember { FocusRequester() }
    Panel(stringResource(Res.string.short_menu_guide), { held.panel = GuidePanel.NONE }, chosen) { DaysList(held, now, kept, chosen) }
}

/** The one that shows has [chosen]. */
@Composable
private fun DaysList(held: HeldGuide, now: Instant, kept: Int, chosen: FocusRequester) {
    val formats = LocalUiFormats.current
    val today = dayStart(now)
    val from = held.from
    val shown = dayShown(from, now)
    PanelTitle(stringResource(Res.string.short_menu_guide))
    val days = guideDays(now, kept = kept)
    val scroll = rememberScrollState()
    val heights = remember(days.size) { IntArray(days.size) }
    val opening = remember { booleanArrayOf(true) }
    Column(
        Modifier.layout { measurable, constraints ->
            val list = measurable.measure(constraints)
            // Once, as soon as the days are measured and before they are drawn.
            if (opening[0]) {
                opening[0] = false
                scroll.dispatchRawDelta(daysOpenAt(heights.asList(), days.indexOf(shown), list.height, (CHOICE_HEIGHT / 2).roundToPx()).toFloat())
            }
            layout(list.width, list.height) { list.place(0, 0) }
        }.verticalScroll(scroll),
    ) {
        days.forEachIndexed { index, day ->
            Choice(
                if (day == today) stringResource(Res.string.guide_today) else formats.day(day), formats.shortDay(day).takeIf { day == today }, day == shown,
                Modifier.onSizeChanged { heights[index] = it.height }.then(if (day == shown) Modifier.focusRequester(chosen) else Modifier),
            ) { held.goTo(if (day == today) null else startOn(day, from, now)) }
        }
    }
}

/**
 * How far down days of these [heights] are opened in a window of [height], for the one at [chosen] to be whole in it: with the two before it where there is
 * room, and under the last [part] of another, which tells that there are more above. None is cut where all of those before fit.
 */
internal fun daysOpenAt(heights: List<Int>, chosen: Int, height: Int, part: Int): Int {
    val tops = heights.runningFold(0, Int::plus)
    val last = (tops.last() - height).coerceAtLeast(0)
    val isSeenFromTheTop = tops[chosen + 1] <= height
    if (isSeenFromTheTop && chosen <= DAYS_BEFORE + 1) return 0
    // Fewer before it in a low window, more near the end of the list.
    val cut = ((chosen - DAYS_BEFORE - 1).coerceAtLeast(0)..<chosen) + (chosen - DAYS_BEFORE - 2 downTo 0)
    return cut.map { tops[it + 1] - part }.firstOrNull { it <= last && tops[chosen + 1] <= it + height } ?: if (isSeenFromTheTop) 0 else minOf(tops[chosen], last)
}

@Composable
private fun PanelTitle(title: String) = BasicText(title, Modifier.padding(start = 18.dp, end = 18.dp, bottom = 8.dp), style = text(18, CadranColors.Text, FontWeight.ExtraBold))

@Composable
private fun Choice(label: String, beside: String?, isChosen: Boolean, modifier: Modifier = Modifier, onChoose: () -> Unit) = Row(
    modifier.fillMaxWidth().heightIn(min = CHOICE_HEIGHT).background(if (isChosen) CadranColors.SurfaceActive else Color.Transparent)
        .selectable(isChosen, role = Role.RadioButton, onClick = onChoose).padding(horizontal = 18.dp, vertical = 6.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    BasicText(label, Modifier.weight(1f), style = text(16, if (isChosen) LocalUiAppColors.current.accent else CadranColors.Text, FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis)
    beside?.let { BasicText(it, style = text(14, CadranColors.TextSecondary)) }
}

private val BEFORE_THE_EVENING = 5.minutes
private const val DAYS_BEFORE = 2

/** Half of it goes through the last words of a choice, be they on one line or two. */
private val CHOICE_HEIGHT = 52.dp
