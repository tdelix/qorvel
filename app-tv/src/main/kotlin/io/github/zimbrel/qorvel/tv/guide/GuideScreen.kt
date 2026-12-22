package io.github.zimbrel.qorvel.tv.guide

import androidx.compose.foundation.focusable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import io.github.zimbrel.qorvel.resources.profile_in_use
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey
import io.github.zimbrel.qorvel.tv.channels.ChannelListOutcome
import io.github.zimbrel.qorvel.tv.channels.ChannelListState
import io.github.zimbrel.qorvel.tv.channels.GroupsColumn
import io.github.zimbrel.qorvel.tv.channels.ProfileInUse
import io.github.zimbrel.qorvel.tv.channels.columnSpoken
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.db.GuideRows
import io.github.zimbrel.qorvel.core.db.GuideWindow
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.ShownProgramme
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelNumbers
import io.github.zimbrel.qorvel.core.overlay.NumberedChannel
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.guide_help
import io.github.zimbrel.qorvel.resources.guide_help_groups
import io.github.zimbrel.qorvel.resources.guide_sheet_help
import io.github.zimbrel.qorvel.resources.guide_sheet_help_further
import io.github.zimbrel.qorvel.resources.list_empty
import io.github.zimbrel.qorvel.resources.list_no_guide
import io.github.zimbrel.qorvel.resources.list_no_title
import io.github.zimbrel.qorvel.resources.settings_remote_key_left
import io.github.zimbrel.qorvel.resources.settings_remote_key_right
import io.github.zimbrel.qorvel.tv.channels.Brand
import io.github.zimbrel.qorvel.tv.channels.ChannelLists
import io.github.zimbrel.qorvel.tv.channels.InsetShows
import io.github.zimbrel.qorvel.tv.channels.ListNotice
import io.github.zimbrel.qorvel.tv.channels.Message
import io.github.zimbrel.qorvel.tv.channels.RowReads
import io.github.zimbrel.qorvel.tv.channels.spokenKind
import io.github.zimbrel.qorvel.tv.live.InsetPlaceholder
import io.github.zimbrel.qorvel.tv.live.LiveInset
import io.github.zimbrel.qorvel.tv.live.backgroundAround
import io.github.zimbrel.qorvel.tv.live.nameOf
import io.github.zimbrel.qorvel.tv.live.numberPlace
import io.github.zimbrel.qorvel.tv.live.rememberNumberTyping
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.reminders.ReminderSource
import io.github.zimbrel.qorvel.tv.reminders.ScreenReminders
import io.github.zimbrel.qorvel.tv.reminders.rememberReminders
import io.github.zimbrel.qorvel.tv.remote.RemoteBack
import io.github.zimbrel.qorvel.tv.remote.rememberGestureDetector
import io.github.zimbrel.qorvel.tv.remote.remoteKeys
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.language.LocaleFormats
import io.github.zimbrel.qorvel.tv.ui.rememberNow
import io.github.zimbrel.qorvel.tv.ui.text.countryTitle
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import org.jetbrains.compose.resources.stringResource

/** What the guide takes from the app. */
class GuideSource(
    /** What each of the windows asked for holds, the titles in a language (BCP 47). To be kept as long as the guide is open: from one window to the next it reads only what comes in. */
    val windows: (shown: Flow<GuideWindow>, language: String) -> Flow<GuideRows>,
    /** All that is known of the programme a channel shows from that time on. */
    val programme: suspend (channel: Channel, start: Instant, language: String) -> ShownProgramme?,
    /** The address of its logo, which may hold credentials. */
    val logoUrl: suspend (channel: Channel) -> String?,
    val logos: suspend () -> LogoLoader,
    val clock: Clock,
    val renderLevel: Flow<RenderLevel>,
    val reminders: ReminderSource = ReminderSource.NONE,
)

/** What every line needs, the same for all of them. */
@Immutable
internal class GuideContext(
    val reads: RowReads,
    val logos: RowReads.Logos,
    val loader: LogoLoader?,
    val now: State<Instant>,
    val level: RenderLevel,
    val heightScale: Float,
)

/**
 * The guide on the whole screen: the channels of a group of [lists] in [ranking], a line each, over three hours, under the name of the
 * group; what is said of the selected programme above; its sheet. Left at the start of the grid unfolds the column of the groups of the
 * list over it, which leads to the grid of another group and folds again. It opens on what [openOn] shows now, on its line in the group
 * with the key [group]. [lists] may be replaced while it is open. Back goes up one level at a time: from the sheet to the grid, to the
 * column on the group shown, to its country where it is folded under it, then to [onClose].
 *
 * Written for a slow device, as the list of the channels: the remote has one focus, that of the whole screen, and moves a cursor, in the
 * grid or in the column. A key draws again the programmes it leaves and reaches; of the grid, it composes only what it brings in; of the
 * column, nothing while it is folded.
 *
 * @param onPlay a channel is to be watched in the window, in the group with that key.
 * @param onReplay the same for a programme of the past.
 * @param onClose Back was pressed at the top of the column of the groups, where nothing in the guide is left to go up to.
 * @param onSearch the search was asked for, the remote being on that channel, in the group with that key; [onProfiles], the profiles.
 * @param inset where the channel that plays on under it has its picture: nothing is painted there but the sheet and its veil.
 * @param shown what the window shows, null when nothing plays in it: OK on that again is [onFullScreen], as are the buttons of the sheet.
 * @param isWindowEmpty nothing plays under [inset]: the window says which channel OK would put there.
 * @param onRanking another ranking was chosen in the column, the same as that of the list.
 * @param onSettings the settings were asked for from the column, the remote being on that channel, in the group with that key; null
 * where there are none.
 * @param profile the name of the one in use, shown above the column for [onProfiles] to be reached from there; null where it cannot be changed.
 */
@Composable
fun GuideScreen(
    lists: ChannelLists,
    ranking: ChannelRanking,
    openOn: Channel?,
    group: String?,
    source: GuideSource,
    onPlay: (Channel, group: String?) -> Unit,
    onReplay: (Channel, group: String?, programme: ListedProgramme) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    inset: LiveInset? = null,
    onSearch: (Channel?, group: String?) -> Unit = { _, _ -> },
    onProfiles: () -> Unit = {},
    shown: InsetShows<Channel>? = null,
    onFullScreen: () -> Unit = {},
    isWindowEmpty: Boolean = false,
    onRanking: (ChannelRanking) -> Unit = {},
    onSettings: ((Channel?, group: String?) -> Unit)? = null,
    profile: String? = null,
) {
    val now = rememberNow(source.clock)
    val shownLists = rememberUpdatedState(lists)
    val column = remember {
        GuideColumn(ChannelListState(ranking, ChannelListFocus.CHANNELS, openOn, group), shownLists, hasProfile = profile != null, hasSettings = onSettings != null)
    }
    val lines = remember(column) {
        // The same lines as long as they show the same: the column follows the remote down the grid.
        var last: GuideLines? = null
        derivedStateOf {
            val ranked = column.ranked
            val group = column.group
            val channels = shownLists.value.channels
            last?.takeIf { it.ranked === ranked && it.group == group && it.channels === channels } ?: GuideLines(ranked, group, channels).also { last = it }
        }
    }
    val cursor = remember { GuideCursor(lines, now, openOn) }
    val reads = remember(source) { RowReads(onAirOf = { _, _ -> emptyFlow() }, source.logoUrl) }
    LaunchedEffect(reads) { reads.run() }
    val language = LocalConfiguration.current.locales[0].toLanguageTag()

    val currentOnPlay by rememberUpdatedState(onPlay)
    val currentOnReplay by rememberUpdatedState(onReplay)
    val currentOnClose by rememberUpdatedState(onClose)
    val currentOnSearch by rememberUpdatedState(onSearch)
    val currentShown by rememberUpdatedState(shown)
    val currentOnFullScreen by rememberUpdatedState(onFullScreen)
    val currentOnRanking by rememberUpdatedState(onRanking)
    val currentOnSettings by rememberUpdatedState(onSettings)
    val currentOnProfiles by rememberUpdatedState(onProfiles)
    val notice = remember { ListNotice() }
    val reminders = rememberReminders(source.reminders, language, notice, now)
    val inColumn = { key: ChannelListKey ->
        val ranking = column.ranking
        val outcome = column.press(key, currentShown)
        if (column.ranking != ranking) currentOnRanking(column.ranking)
        if (!column.isOpen) cursor.fromColumn(source.clock.now())
        when (outcome) {
            ChannelListOutcome.Top -> currentOnClose()
            ChannelListOutcome.Search -> currentOnSearch(cursor.channel, cursor.group)
            ChannelListOutcome.Profiles -> currentOnProfiles()
            ChannelListOutcome.Settings -> currentOnSettings?.invoke(cursor.channel, cursor.group)
            else -> Unit
        }
    }
    val leave = { exit: GuideExit ->
        val before = cursor.where
        column.follow(cursor.channel, cursor.group, cursor.line)
        if (exit == GuideExit.COLUMN) cursor.toColumn()
        column.press(exit.columnKey, currentShown)
        if (exit != GuideExit.COLUMN) cursor.inAnotherGroup(before, source.clock.now())
    }
    val inGrid = inGrid@{ key: GuideKey, isFirst: Boolean ->
        val channel = cursor.channel
        val programme = cursor.selected
        val wasOpen = cursor.isSheetOpen
        val kind = programme?.let { kindOf(it, channel?.let(cursor.lines.channels::get), source.clock.now()) }
        val actions = kind?.let { SheetAction.of(it, reminders.stateOf(checkNotNull(channel), programme.start) != null, cursor.wasToCome) }.orEmpty()
        val button = cursor.sheetButton.coerceAtMost(actions.lastIndex)
        val action = actions.getOrNull(button).takeIf { wasOpen }
        // Kept down, Left goes to the first button and stays there: only a press of its own closes the sheet.
        if (wasOpen && !isFirst && key == GuideKey.LEFT && button <= 0) return@inGrid
        val ok = if (key == GuideKey.OK && !wasOpen && channel != null) {
            guideOk(channel, kind, programme?.start?.toEpochMilliseconds(), cursor.isRead, currentShown)
        } else {
            null
        }
        // OK on a closed sheet leaves it so: the long one opens it.
        if (key != GuideKey.OK || wasOpen) cursor.press(key, source.clock.now(), actions.size)
        when {
            // An empty list shows no column.
            key == GuideKey.BACK && !wasOpen -> if (column.ranked.groups.all { it.channels.isEmpty() }) currentOnClose() else leave(GuideExit.COLUMN)
            key != GuideKey.OK || channel == null -> Unit
            ok?.fullScreen == true -> currentOnFullScreen()
            ok is GuideOk.Live -> currentOnPlay(channel, cursor.group)
            ok is GuideOk.Again && programme != null -> currentOnReplay(channel, cursor.group, programme)
            action == SheetAction.WATCH -> {
                currentOnPlay(channel, cursor.group)
                currentOnFullScreen()
            }
            action == SheetAction.WATCH_AGAIN && programme != null -> {
                currentOnReplay(channel, cursor.group, programme)
                currentOnFullScreen()
            }
            (action == SheetAction.REMIND || action == SheetAction.FORGET) && programme != null -> reminders.toggle(channel, programme)
        }
    }
    // A key held down goes through the time, never out of the grid: only its first press may leave it.
    val press = { key: GuideKey, isFirst: Boolean ->
        reads.onMove()
        notice.hide()
        val exit = if (column.isOpen || (key == GuideKey.LEFT && !isFirst)) null else cursor.exitOf(key, source.clock.now())
        when {
            column.isOpen -> inColumn(columnKeyOf(key))
            exit != null -> leave(exit)
            else -> {
                inGrid(key, isFirst)
                // The column goes on knowing the channel, to find its group again if the list loses the one shown.
                column.follow(cursor.channel, cursor.group, cursor.line)
            }
        }
    }
    val sheet = sheet@{
        // Open already, it has the remote, and closes by Back.
        if (column.isOpen || cursor.isSheetOpen) return@sheet
        reads.onMove()
        notice.hide()
        if (cursor.channel != null && cursor.selected != null) cursor.press(GuideKey.OK, source.clock.now())
    }
    val remind = {
        val channel = cursor.channel
        val programme = cursor.selected
        // The sheet says what OK does there.
        if (channel != null && programme != null && programme.start > source.clock.now() && !cursor.isSheetOpen && !column.isOpen) {
            notice.hide()
            reminders.toggle(channel, programme)
        }
    }
    // The channel under the remote stands for the one playing: its source and its group come first.
    fun find(number: Int): NumberedChannel? = ChannelNumbers.find(number, column.ranked.effective, shownLists.value.channels, cursor.channel, cursor.group)
    val typing = rememberNumberTyping { number ->
        val found = find(number)
        if (found != null) {
            // The window plays on: only the remote moves, to the same time.
            val before = cursor.where
            column.goTo(found.channel, found.group)
            cursor.toChannel(found.channel, before, source.clock.now())
            column.follow(cursor.channel, cursor.group, cursor.line)
        }
        found != null
    }
    val takesNumbers = { !cursor.isSheetOpen && shownLists.value.channels.isNotEmpty() }
    val detector = rememberGestureDetector(onPress = typing::onPress) { action, keyCode ->
        if (action == RemoteAction.NUMBER_ENTRY && !takesNumbers()) return@rememberGestureDetector
        if (typing.take(action, keyCode, heldOk = RemoteAction.PROGRAM_INFO)) {
            reads.onMove()
            notice.hide()
            return@rememberGestureDetector
        }
        when (action) {
            RemoteAction.SEARCH -> currentOnSearch(cursor.channel, cursor.group)
            RemoteAction.REMINDER_OR_RECORD -> remind()
            RemoteAction.PROGRAM_INFO -> sheet()
            RemoteAction.SWITCH_PROFILE -> currentOnProfiles()
            else -> KEYS[action]?.let { press(it, true) }
        }
    }
    RemoteBack(RemoteContext.GUIDE, detector)
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    val direction = LocalLayoutDirection.current
    val arrow = remember { HeldArrow() }
    // The repeats of a key that went from the grid to the column, or back, or closed the sheet, are not for where it arrived.
    var hasCrossed = false
    val move = move@{ key: GuideKey, event: KeyEvent ->
        val isSideways = key == GuideKey.LEFT || key == GuideKey.RIGHT
        val isFirst = event.nativeKeyEvent.repeatCount == 0
        if (isFirst) hasCrossed = false else if (hasCrossed) return@move
        val wasOpen = column.isOpen
        val hadSheet = cursor.isSheetOpen
        when (if (isSideways && !cursor.isSheetOpen && !column.isOpen) with(event.nativeKeyEvent) { arrow.moveOf(downTime, eventTime) } else ArrowMove.PROGRAMME) {
            ArrowMove.PROGRAMME -> press(key, isFirst)
            ArrowMove.DAY -> {
                reads.onMove()
                notice.hide()
                cursor.jump(forward = key == GuideKey.RIGHT, source.clock.now())
            }
            ArrowMove.NOTHING -> Unit
        }
        if (column.isOpen != wasOpen || cursor.isSheetOpen != hadSheet) hasCrossed = true
    }

    val level by source.renderLevel.collectAsState(RenderLevel.STANDARD)
    // Those of the former level are closed.
    val loader by produceState<LogoLoader?>(null, source, level) { value = source.logos() }
    val logos = remember(lists) { RowReads.Logos() }

    Box(
        modifier
            .fillMaxSize()
            .backgroundAround(inset.takeUnless { isWindowEmpty })
            .testTag(GUIDE_TAG)
            .remoteKeys(RemoteContext.GUIDE, detector)
            .onKeyEvent { event -> event.moves(direction)?.let { typing.drop(); move(it, event); true } == true }
            .focusRequester(focus)
            .focusable(),
    ) {
        WithBoundedText { scale ->
            Brand(Modifier.padding(start = 32.dp, top = 22.dp))
            if (column.ranked.groups.all { it.channels.isEmpty() }) {
                Message(stringResource(Res.string.list_empty), Modifier.padding(start = 40.dp, top = SUMMARY_TOP))
                return@WithBoundedText
            }
            val about = rememberAbout(cursor, reads, source, language)
            val context = remember(reads, logos, loader, now, level, scale) { GuideContext(reads, logos, loader, now, level, scale) }
            Summary(cursor, about, now, column.isOpen, scale, Modifier.padding(start = 40.dp, end = inset?.let { it.end + it.width + 30.dp } ?: 40.dp))
            GuideGrid(cursor, context, reminders, onCount = { count -> Reads(cursor, count, source, language) }, Modifier.padding(top = GRID_TOP))
            if (inset != null && isWindowEmpty) EmptyWindow(inset, cursor, lists, context)
            if (column.isOpen) GroupsPanel(column, profile, level, scale)
            if (cursor.isSheetOpen) Sheet(cursor, about, context, reminders)
            Announcer(cursor, column, reminders, profile.orEmpty())
            notice.Content(onGone = {}, Modifier.align(Alignment.BottomCenter).padding(horizontal = 28.dp).padding(bottom = 20.dp))
            typing.Shown({ typed -> find(typed.value)?.let { lists.channels.nameOf(it) } }, Modifier.align(Alignment.TopEnd).numberPlace(inset))
        }
    }
}

/** The actions of the remote the guide reacts to, the arrows aside, which are no action ([moves]). */
private val KEYS = mapOf(
    RemoteAction.PLAY_OR_PROGRAM_DETAILS to GuideKey.OK,
    RemoteAction.NEXT_GROUP to GuideKey.NEXT_GROUP,
    RemoteAction.PREVIOUS_GROUP to GuideKey.PREVIOUS_GROUP,
    RemoteAction.GO_BACK to GuideKey.BACK,
)

/** The arrows reach the screens as keys, one held down included. Right to left, the time goes to the left: each goes to what it points at. */
private fun KeyEvent.moves(direction: LayoutDirection): GuideKey? = if (type != KeyEventType.KeyDown) null else when (key) {
    Key.DirectionUp -> GuideKey.UP
    Key.DirectionDown -> GuideKey.DOWN
    Key.DirectionLeft -> if (direction == LayoutDirection.Ltr) GuideKey.LEFT else GuideKey.RIGHT
    Key.DirectionRight -> if (direction == LayoutDirection.Ltr) GuideKey.RIGHT else GuideKey.LEFT
    else -> null
}

/** Reads what the grid shows, from here for [count] lines not to be waited for elsewhere. */
@Composable
private fun Reads(cursor: GuideCursor, count: Int, source: GuideSource, language: String) {
    val currentCount by rememberUpdatedState(count)
    LaunchedEffect(cursor, source, language) { source.windows(snapshotFlow { cursor.wanted(currentCount) }, language).collect(cursor::onRead) }
}

/** What is said of the selected programme, once the remote rests on it; null until then. */
@Composable
private fun rememberAbout(cursor: GuideCursor, reads: RowReads, source: GuideSource, language: String): State<ShownProgramme?> {
    val selected by remember(cursor) { derivedStateOf { cursor.selected?.let { programme -> cursor.channel?.let { it to programme.start } } } }
    return key(selected) {
        produceState<ShownProgramme?>(null, source, language) {
            val (channel, start) = selected ?: return@produceState
            reads.awaitRest()
            value = source.programme(channel, start, language)
        }
    }
}

/** The selected programme: its channel and its hours, its title, what is said of it; under it, the keys of the grid, or those of the column of the groups. */
@Composable
private fun Summary(cursor: GuideCursor, about: State<ShownProgramme?>, now: State<Instant>, inColumn: Boolean, heightScale: Float, modifier: Modifier) = Box(modifier.fillMaxWidth()) {
    val channel = cursor.channel?.let(cursor.lines.channels::get) ?: return@Box
    val programme = cursor.selected
    val formats = LocalFormats.current
    Column(Modifier.padding(top = SUMMARY_TOP).height(HELP_TOP - SUMMARY_TOP)) {
        val color = MaterialTheme.colorScheme.primary
        val style = cadranText(12.sp).copy(letterSpacing = 0.06.em)
        // The hours stay whole, whatever the length of the name.
        Row {
            val name = listOfNotNull(channel.place.country?.let { countryTitle(it) }, "${channel.number} ${channel.name}").joinToString(SEPARATOR)
            Text(name, Modifier.weight(1f, fill = false), color, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
            programme?.let { Text(SEPARATOR + formats.hours(it, now), color = color, style = style, maxLines = 1, softWrap = false) }
        }
        Text(
            when {
                programme != null -> programme.title ?: stringResource(Res.string.list_no_title)
                cursor.isRead -> channel.name
                else -> ""
            },
            Modifier.testTag(GUIDE_TITLE_TAG).padding(vertical = if (heightScale > 1f) 1.dp else 5.dp),
            color = CadranColors.Text,
            style = cadranTitle(30.sp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val text = if (programme == null && cursor.isRead) stringResource(Res.string.list_no_guide) else about.value?.summary.orEmpty()
        Text(text, color = CadranColors.TextSecondary, style = cadranText(13.sp).copy(lineHeight = 1.3.em), maxLines = if (heightScale > 1.15f) 1 else 2, overflow = TextOverflow.Ellipsis)
    }
    Text(
        stringResource(if (inColumn) Res.string.guide_help_groups else Res.string.guide_help),
        Modifier.padding(top = HELP_TOP),
        color = CadranColors.TextSecondary,
        style = cadranText(10.sp),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** From when to when, and the day when it is not today. */
@Composable
internal fun LocaleFormats.hours(programme: ListedProgramme, now: State<Instant>): String {
    val today by remember(this) { derivedStateOf { date(now.value, DAY) } }
    val day = date(programme.start, DAY).takeIf { it != today }
    return listOfNotNull(day, "${time(programme.start)} – ${time(programme.stop)}").joinToString(SEPARATOR)
}

@Composable
private fun Sheet(cursor: GuideCursor, about: State<ShownProgramme?>, context: GuideContext, reminders: ScreenReminders) {
    val channel = cursor.channel ?: return
    val programme = cursor.selected ?: return
    val actions = SheetAction.of(cursor.selectedKind ?: return, reminders.stateOf(channel, programme.start) != null, cursor.wasToCome)
    val button = cursor.sheetButton.coerceAtMost(actions.lastIndex)
    // The arrow that goes back to what is before: the other way round where the time goes to the left.
    val back = stringResource(if (LocalLayoutDirection.current == LayoutDirection.Ltr) Res.string.settings_remote_key_left else Res.string.settings_remote_key_right)
    val help = if (button <= 0) stringResource(Res.string.guide_sheet_help, back) else stringResource(Res.string.guide_sheet_help_further)
    GuideSheet(channel, cursor.lines.channels[channel] ?: return, programme, actions, button, about, context, help)
}

/**
 * The column of the groups, over the start of the grid, under the name of the group it shows: the same as that of the list, the profile
 * in use above it where it can be changed.
 */
@Composable
private fun GroupsPanel(column: GuideColumn, profile: String?, level: RenderLevel, heightScale: Float) {
    if (profile != null) ProfileInUse(column, profile, level, Modifier.padding(start = 175.dp, top = 20.dp))
    Box(
        Modifier
            .padding(top = COLUMN_TOP)
            .width(COLUMN_WIDTH)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.background)
            .drawBehind {
                val x = if (layoutDirection == LayoutDirection.Ltr) size.width - 1.dp.toPx() else 0f
                drawRect(CadranColors.HairlineStrong, Offset(x, 0f), Size(1.dp.toPx(), size.height))
            }
            .testTag(GUIDE_GROUPS_TAG),
    ) {
        GroupsColumn(column, level, heightScale, Modifier.padding(start = 15.dp, end = 15.dp, bottom = 12.dp))
    }
}

/** Tells what the remote reaches: the system's focus does not move, and what it holds would be read as a whole. */
@Composable
private fun Announcer(cursor: GuideCursor, column: GuideColumn, reminders: ScreenReminders, profile: String) {
    if (column.isOpen) {
        val text = if (column.focus == ChannelListFocus.PROFILE) stringResource(Res.string.profile_in_use, profile) else columnSpoken(column)
        if (text != null) Spacer(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = text })
        return
    }
    val on = cursor.channel ?: return
    val channel = cursor.lines.channels[on] ?: return
    val programme = cursor.selected
    val kind = cursor.selectedKind
    val reminder = programme?.let { reminders.stateOf(on, it.start) }
    val text = listOfNotNull(
        "${channel.number} ${channel.name}",
        programme?.let { "${LocalFormats.current.time(it.start)} ${it.title ?: stringResource(Res.string.list_no_title)}" },
        if (cursor.isSheetOpen) kind?.let { of -> SheetAction.of(of, reminder != null, cursor.wasToCome).let { it[cursor.sheetButton.coerceAtMost(it.lastIndex)] }.label() } else kind?.let { spokenKind(it, reminder) },
        if (programme == null && cursor.isRead) stringResource(Res.string.list_no_guide) else null,
    ).joinToString(", ")
    Spacer(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = text })
}

internal const val SEPARATOR = " · "

/** A day, as ICU skeletons name it. */
private const val DAY = "MMMEd"
private val SUMMARY_TOP = 65.dp
private val HELP_TOP = 176.dp
private val GRID_TOP = 203.dp

/** Under the name of the group the grid shows, which stays in sight. */
private val COLUMN_TOP = GRID_TOP + GUIDE_HEADER_HEIGHT

/** That of the list, and of the channels of the grid. */
private val COLUMN_WIDTH = 180.dp

/** The channel that plays is over the grid, beside what is said of the selected programme. */
internal val GUIDE_INSET = LiveInset(top = 18.dp, end = 20.dp, width = 320.dp)

internal const val GUIDE_TAG = "guide"
internal const val GUIDE_TITLE_TAG = "guide-title"
internal const val GUIDE_GROUPS_TAG = "guide-groups"

/** The window with nothing in it: the channel under the remote and what it has on now. */
@Composable
private fun EmptyWindow(inset: LiveInset, cursor: GuideCursor, lists: ChannelLists, context: GuideContext) {
    val channel = cursor.channel
    val logo = channel?.let { context.reads.logoUrl(it, context.logos).value }
    val now = context.now.value
    val onAir = channel?.let { on -> cursor.shownOn(on).firstOrNull { it.start <= now && now < it.stop } }
    InsetPlaceholder(inset, channel?.let { lists.channels[it] }, onAir?.title, logo, context.loader, context.level)
}
