package io.github.zimbrel.qorvel.tv.guide

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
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
import io.github.zimbrel.qorvel.resources.guide_playlist_fill
import io.github.zimbrel.qorvel.resources.guide_sheet_help
import io.github.zimbrel.qorvel.resources.guide_sheet_help_further
import io.github.zimbrel.qorvel.resources.list_empty
import io.github.zimbrel.qorvel.resources.list_no_guide
import io.github.zimbrel.qorvel.resources.list_no_title
import io.github.zimbrel.qorvel.resources.playlist_missing_said
import io.github.zimbrel.qorvel.resources.settings_remote_key_left
import io.github.zimbrel.qorvel.resources.settings_remote_key_right
import io.github.zimbrel.qorvel.tv.channels.Brand
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey
import io.github.zimbrel.qorvel.tv.channels.ChannelListOutcome
import io.github.zimbrel.qorvel.tv.channels.ChannelListState
import io.github.zimbrel.qorvel.tv.channels.ChannelLists
import io.github.zimbrel.qorvel.tv.channels.GroupsPanel
import io.github.zimbrel.qorvel.tv.channels.InsetShows
import io.github.zimbrel.qorvel.tv.channels.ListNotice
import io.github.zimbrel.qorvel.tv.channels.Message
import io.github.zimbrel.qorvel.tv.channels.RowReads
import io.github.zimbrel.qorvel.tv.channels.columnSpoken
import io.github.zimbrel.qorvel.tv.channels.missingSaid
import io.github.zimbrel.qorvel.tv.channels.shownName
import io.github.zimbrel.qorvel.tv.channels.shownTitle
import io.github.zimbrel.qorvel.tv.channels.spokenKind
import io.github.zimbrel.qorvel.tv.channels.spokenMissing
import io.github.zimbrel.qorvel.tv.live.InsetPlaceholder
import io.github.zimbrel.qorvel.tv.live.LiveInset
import io.github.zimbrel.qorvel.tv.live.backgroundAround
import io.github.zimbrel.qorvel.tv.live.nameOf
import io.github.zimbrel.qorvel.tv.live.numberPlace
import io.github.zimbrel.qorvel.tv.live.rememberNumberTyping
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.ListOrganizer
import io.github.zimbrel.qorvel.tv.reminders.ReminderSource
import io.github.zimbrel.qorvel.tv.reminders.ScreenReminders
import io.github.zimbrel.qorvel.tv.reminders.rememberReminders
import io.github.zimbrel.qorvel.tv.remote.RemoteBack
import io.github.zimbrel.qorvel.tv.remote.rememberGestureDetector
import io.github.zimbrel.qorvel.tv.remote.remoteKeys
import io.github.zimbrel.qorvel.tv.ui.helpWithArrows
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
import kotlinx.coroutines.CompletableDeferred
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
    /** What the menus of the playlists change, as from the list. */
    val organizer: ListOrganizer = ListOrganizer(emptySet(), emptyFlow()) { CompletableDeferred(GestureEnd.Failed) },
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
    /** Whether the profile wants the numbers of the channels shown. */
    val showsNumbers: Boolean,
)

/**
 * The guide on the whole screen: the channels of a group of [lists] in [ranking], a line each, over three hours, under the name of the
 * group; what is said of the selected programme above; its sheet. Left at the start of the grid unfolds the column of the groups of the
 * list over it, which leads to the grid of another group and folds again. It opens on what [openOn] shows now, on its line in the group
 * with the key [group]. [lists] may be replaced while it is open. Back goes up one level at a time: from the sheet to the grid, to the
 * column on the group shown, to its country where it is folded under it, then to [onTop]; Left
 * does the same from the column.
 *
 * Written for a slow device, as the list of the channels: the remote has one focus, that of the whole screen, and moves a cursor, in the
 * grid or in the column. A key draws again the programmes it leaves and reaches; of the grid, it composes only what it brings in; of the
 * column, nothing while it is folded.
 *
 * @param onPlay a channel is to be watched in the window, in the group with that key.
 * @param onReplay the same for a programme of the past.
 * @param onTop Back or Left was pressed at the top of the column of the groups, where nothing in the guide is left to go up to.
 * @param hasRemote false while what is above the guide has the keys: the guide only shows.
 * @param onSearch the search was asked for by its key, the remote being on that channel, in the group with that key; [onProfiles], the profiles.
 * @param inset where the channel that plays on under it has its picture: nothing is painted there but the sheet and its veil.
 * @param shown what the window shows, null when nothing plays in it: OK on that again is [onFullScreen], in the group with that key, as are the buttons of the sheet.
 * @param isWindowEmpty nothing plays under [inset]: the window says which channel OK would put there.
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
    onTop: () -> Unit,
    modifier: Modifier = Modifier,
    inset: LiveInset? = null,
    onSearch: (Channel?, group: String?) -> Unit = { _, _ -> },
    onProfiles: () -> Unit = {},
    shown: InsetShows<Channel>? = null,
    onFullScreen: (group: String?) -> Unit = {},
    isWindowEmpty: Boolean = false,
    onAt: (Channel?, group: String?) -> Unit = { _, _ -> },
    hasRemote: Boolean = true,
    opensSheet: Boolean = false,
    onSheetBack: (() -> Unit)? = null,
    lastPlaylist: String? = null,
) {
    val now = rememberNow(source.clock)
    val shownLists = rememberUpdatedState(lists)
    val column = remember {
        GuideColumn(ChannelListState(ranking, ChannelListFocus.CHANNELS, openOn, group), shownLists)
    }
    val lines = remember(column) {
        // The same lines as long as they show the same: the column follows the remote down the grid.
        var last: GuideLines? = null
        derivedStateOf {
            val ranked = column.ranked
            val group = column.group
            val shown = shownLists.value
            last?.takeIf { it.isOf(ranked, group, shown.channels) } ?: GuideLines(ranked, group, shown.channels, group?.let { shown.playlistOf(ranked.groups[it].key) }).also { last = it }
        }
    }
    val cursor = remember { GuideCursor(lines, now, openOn) }
    // Asked for the sheet of what it opens on: it opens once that programme is known.
    var isSheetAsked by remember { mutableStateOf(opensSheet) }
    LaunchedEffect(isSheetAsked, cursor.selected) {
        if (isSheetAsked && cursor.selected != null) {
            isSheetAsked = false
            // Where no group has the channel, the remote is on another one: its sheet is not the one asked for.
            if (!cursor.isSheetOpen && cursor.channel == openOn) cursor.press(GuideKey.OK, source.clock.now(), 1)
        }
    }
    val reads = remember(source) { RowReads(onAirOf = { _, _ -> emptyFlow() }, source.logoUrl) }
    LaunchedEffect(reads) { reads.run() }
    // The line the cursor is on, told without these screens being made again at each move.
    val currentOnAt by rememberUpdatedState(onAt)
    LaunchedEffect(cursor) { snapshotFlow { cursor.channel to cursor.group }.collect { (channel, group) -> currentOnAt(channel, group) } }
    val language = LocalConfiguration.current.locales[0].toLanguageTag()

    val currentOnPlay by rememberUpdatedState(onPlay)
    val currentOnSheetBack by rememberUpdatedState(onSheetBack)
    val currentOnReplay by rememberUpdatedState(onReplay)
    val currentOnTop by rememberUpdatedState(onTop)
    val currentOnSearch by rememberUpdatedState(onSearch)
    val currentShown by rememberUpdatedState(shown)
    val currentOnFullScreen by rememberUpdatedState(onFullScreen)
    val currentOnProfiles by rememberUpdatedState(onProfiles)
    val notice = remember { ListNotice() }
    val reminders = rememberReminders(source.reminders, language, notice, now)
    val inColumn = { key: ChannelListKey, isHeld: Boolean ->
        val outcome = column.press(key, currentShown, isHeld)
        if (!column.isOpen) cursor.fromColumn(source.clock.now())
        if (outcome == ChannelListOutcome.Top) currentOnTop()
    }
    val leave = { exit: GuideExit ->
        // An empty list shows no column.
        if (exit == GuideExit.COLUMN && column.ranked.groups.all { it.channels.isEmpty() }) {
            currentOnTop()
        } else {
            val before = cursor.where
            column.follow(cursor.channel, cursor.group, cursor.line)
            if (exit == GuideExit.COLUMN) cursor.toColumn()
            column.press(exit.columnKey, currentShown)
            if (exit != GuideExit.COLUMN) cursor.inAnotherGroup(before, source.clock.now())
        }
    }
    val sheetScroll = rememberSheetScroll()
    val inGrid = inGrid@{ key: GuideKey, isFirst: Boolean ->
        val channel = cursor.channel
        val programme = cursor.selected
        val wasOpen = cursor.isSheetOpen
        val kind = programme?.let { kindOf(it, cursor.details, source.clock.now()) }
        val actions = kind?.let { SheetAction.of(it, reminders.stateOf(checkNotNull(channel), programme.start) != null, cursor.wasToCome) }.orEmpty()
        val button = cursor.sheetButton.coerceAtMost(actions.lastIndex)
        val action = actions.getOrNull(button).takeIf { wasOpen }
        // Up and Down read the summary of an open sheet on; they move nothing else.
        if (wasOpen && (key == GuideKey.UP || key == GuideKey.DOWN)) {
            sheetScroll.by(down = key == GuideKey.DOWN, isHeld = !isFirst)
            return@inGrid
        }
        // Kept down, Left goes to the first button and stays there: only a press of its own closes the sheet.
        if (wasOpen && !isFirst && key == GuideKey.LEFT && button <= 0) return@inGrid
        val missing = cursor.missing
        if (key == GuideKey.OK && missing != null) {
            notice.show(missingSaid(missing), isLong = true)
            return@inGrid
        }
        val ok = if (key == GuideKey.OK && !wasOpen && channel != null) {
            guideOk(channel, kind, programme?.start?.toEpochMilliseconds(), cursor.isRead, currentShown)
        } else {
            null
        }
        // OK on a closed sheet leaves it so: the long one opens it.
        if (key != GuideKey.OK || wasOpen) cursor.press(key, source.clock.now(), actions.size)
        // The sheet the live asked for gives the live back when it closes, not the guide.
        if (wasOpen && !cursor.isSheetOpen && currentOnSheetBack != null && (key == GuideKey.BACK || key == GuideKey.LEFT)) {
            currentOnSheetBack?.invoke()
            return@inGrid
        }
        when {
            key == GuideKey.BACK && !wasOpen -> leave(GuideExit.COLUMN)
            key != GuideKey.OK || channel == null -> Unit
            ok?.fullScreen == true -> currentOnFullScreen(cursor.group)
            ok is GuideOk.Live -> currentOnPlay(channel, cursor.group)
            ok is GuideOk.Again && programme != null -> currentOnReplay(channel, cursor.group, programme)
            action == SheetAction.WATCH -> {
                currentOnPlay(channel, cursor.group)
                currentOnFullScreen(cursor.group)
            }
            action == SheetAction.WATCH_AGAIN && programme != null -> {
                currentOnReplay(channel, cursor.group, programme)
                currentOnFullScreen(cursor.group)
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
            // Nor does it go up two levels of the column.
            column.isOpen -> if (key != GuideKey.LEFT || isFirst) inColumn(columnKeyOf(key), !isFirst)
            exit != null -> leave(exit)
            else -> {
                inGrid(key, isFirst)
                // The column goes on knowing the channel, to find its group again if the list loses the one shown.
                column.follow(cursor.channel, cursor.group, cursor.line)
            }
        }
    }
    val scope = rememberCoroutineScope()
    val kept = remember(cursor) { GuideKeptKey(cursor, scope) }
    // Nothing starts once the app is no more in front.
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { kept.drop() }
    // What opens on a sheet keeps no key: it would press a button of that sheet.
    val pressOrKeep = { key: GuideKey, isFirst: Boolean ->
        if (isFirst && !column.isOpen && !isSheetAsked && kept.takes(key)) {
            notice.hide()
            kept.keep { press(key, true) }
        } else {
            press(key, isFirst)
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
    fun find(number: Int): NumberedChannel? = shownLists.value.let { shown ->
        // In a playlist, its own numbers alone; out of them, those of the groups.
        ChannelNumbers.find(number, shown.of(column.state.ranking).effective, shown.channels, cursor.channel, cursor.group, shown.playlists)
    }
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
        kept.drop()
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
            else -> KEYS[action]?.let { pressOrKeep(it, true) }
        }
    }
    RemoteBack(RemoteContext.GUIDE, detector)
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus, hasRemote) { if (hasRemote) focus.requestFocus() else kept.drop() }
    val direction = LocalLayoutDirection.current
    val arrow = remember { HeldArrow() }
    // The repeats of a key that went from the grid to the column, or back, or closed the sheet, are not for where it arrived.
    var hasCrossed = false
    val move = move@{ key: GuideKey, event: KeyEvent ->
        val isSideways = key == GuideKey.LEFT || key == GuideKey.RIGHT
        val isFirst = event.nativeKeyEvent.repeatCount == 0
        if (isFirst) hasCrossed = false else if (hasCrossed) return@move
        // Left kept down is the press that was kept, not another key.
        if (isFirst || key != GuideKey.LEFT) kept.drop()
        val wasOpen = column.isOpen
        val hadSheet = cursor.isSheetOpen
        when (if (isSideways && !cursor.isSheetOpen && !column.isOpen) with(event.nativeKeyEvent) { arrow.moveOf(downTime, eventTime) } else ArrowMove.PROGRAMME) {
            ArrowMove.PROGRAMME -> pressOrKeep(key, isFirst)
            ArrowMove.DAY -> {
                kept.drop()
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
            val context = remember(reads, logos, loader, now, level, scale, lists.showsNumbers) { GuideContext(reads, logos, loader, now, level, scale, lists.showsNumbers) }
            Summary(cursor, about, context, column.isOpen, hasRemote, scale, Modifier.padding(start = 40.dp, end = inset?.let { it.end + it.width + 30.dp } ?: 40.dp))
            GuideGrid(cursor, context, reminders, onCount = { count -> Reads(cursor, count, source, language) }, Modifier.padding(top = GRID_TOP))
            if (inset != null && isWindowEmpty) EmptyWindow(inset, cursor, context)
            if (column.isOpen) GroupsPanel(column, level, scale, Modifier.padding(top = COLUMN_TOP).testTag(GUIDE_GROUPS_TAG))
            if (cursor.isSheetOpen) Sheet(cursor, about, context, reminders, sheetScroll)
            if (hasRemote) Announcer(cursor, column, reminders, lists.showsNumbers)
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
private fun Summary(cursor: GuideCursor, about: State<ShownProgramme?>, context: GuideContext, inColumn: Boolean, showsHelp: Boolean, heightScale: Float, modifier: Modifier) = Box(modifier.fillMaxWidth()) {
    val missing = cursor.missing
    val channel = cursor.details
    if (channel == null && missing == null) return@Box
    val programme = cursor.selected
    val formats = LocalFormats.current
    val ownName = channel?.name ?: missing?.shownName().orEmpty()
    Column(Modifier.padding(top = SUMMARY_TOP).height(HELP_TOP - SUMMARY_TOP)) {
        val color = MaterialTheme.colorScheme.primary
        val style = cadranText(12.sp).copy(letterSpacing = 0.06.em)
        // The hours stay whole, whatever the length of the name.
        Row {
            val name = channel?.let { listOfNotNull(it.place.country?.let { code -> countryTitle(code) }, it.shownTitle(context.showsNumbers, " ")).joinToString(SEPARATOR) }
                ?: listOfNotNull(missing?.number?.takeIf { context.showsNumbers }, ownName).joinToString(" ")
            Text(name, Modifier.weight(1f, fill = false), color, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
            programme?.let { Text(SEPARATOR + formats.hours(it, context.now), color = color, style = style, maxLines = 1, softWrap = false) }
        }
        Text(
            when {
                programme != null -> programme.title ?: stringResource(Res.string.list_no_title)
                cursor.isRead -> ownName
                else -> ""
            },
            Modifier.testTag(GUIDE_TITLE_TAG).padding(vertical = if (heightScale > 1f) 1.dp else 5.dp),
            color = CadranColors.Text,
            style = cadranTitle(30.sp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val text = when {
            missing != null -> stringResource(Res.string.playlist_missing_said, ownName)
            programme == null && cursor.isRead -> stringResource(Res.string.list_no_guide)
            else -> about.value?.summary.orEmpty()
        }
        Text(text, color = CadranColors.TextSecondary, style = cadranText(13.sp).copy(lineHeight = 1.3.em), maxLines = if (heightScale > 1.15f) 1 else 2, overflow = TextOverflow.Ellipsis)
    }
    if (showsHelp) Text(
        helpWithArrows(if (inColumn) Res.string.guide_help_groups else Res.string.guide_help),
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
private fun Sheet(cursor: GuideCursor, about: State<ShownProgramme?>, context: GuideContext, reminders: ScreenReminders, scroll: SheetScroll) {
    val channel = cursor.channel ?: return
    val programme = cursor.selected ?: return
    val actions = SheetAction.of(cursor.selectedKind ?: return, reminders.stateOf(channel, programme.start) != null, cursor.wasToCome)
    val button = cursor.sheetButton.coerceAtMost(actions.lastIndex)
    // The arrow that goes back to what is before: the other way round where the time goes to the left.
    val back = stringResource(if (LocalLayoutDirection.current == LayoutDirection.Ltr) Res.string.settings_remote_key_left else Res.string.settings_remote_key_right)
    val help = if (button <= 0) stringResource(Res.string.guide_sheet_help, back) else stringResource(Res.string.guide_sheet_help_further)
    GuideSheet(channel, cursor.details ?: return, programme, actions, button, about, context, help, scroll)
}

/** Tells what the remote reaches: the system's focus does not move, and what it holds would be read as a whole. */
@Composable
private fun Announcer(cursor: GuideCursor, column: GuideColumn, reminders: ScreenReminders, showsNumbers: Boolean) {
    if (column.isOpen) {
        columnSpoken(column, howToFill = Res.string.guide_playlist_fill)?.let { text -> Spacer(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = text }) }
        return
    }
    val on = cursor.channel ?: return
    val missing = cursor.missing?.spokenMissing(showsNumbers)
    val channel = cursor.details
    val programme = cursor.selected
    val kind = cursor.selectedKind
    val reminder = programme?.let { reminders.stateOf(on, it.start) }
    val text = listOfNotNull(
        missing ?: channel?.shownTitle(showsNumbers, " ") ?: return,
        programme?.let { "${LocalFormats.current.time(it.start)} ${it.title ?: stringResource(Res.string.list_no_title)}" },
        if (cursor.isSheetOpen) kind?.let { of -> SheetAction.of(of, reminder != null, cursor.wasToCome).let { it[cursor.sheetButton.coerceAtMost(it.lastIndex)] }.label() } else kind?.let { spokenKind(it, reminder) },
        if (programme == null && cursor.isRead && missing == null) stringResource(Res.string.list_no_guide) else null,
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

/** The channel that plays is over the grid, beside what is said of the selected programme. */
internal val GUIDE_INSET = LiveInset(top = 18.dp, end = 20.dp, width = 320.dp)

internal const val GUIDE_TAG = "guide"
internal const val GUIDE_TITLE_TAG = "guide-title"
internal const val GUIDE_GROUPS_TAG = "guide-groups"

/** The window with nothing in it: the channel under the remote and what it has on now. */
@Composable
private fun EmptyWindow(inset: LiveInset, cursor: GuideCursor, context: GuideContext) {
    // There may be nothing to watch under the remote: the group is empty, or the channel of a playlist is gone.
    val channel = cursor.channel?.takeIf { cursor.missing == null }
    val logo = channel?.let { context.reads.logoUrl(it, context.logos).value }
    val now = context.now.value
    val onAir = channel?.let { on -> cursor.shownOn(on).firstOrNull { it.start <= now && now < it.stop } }
    InsetPlaceholder(inset, cursor.details, onAir?.title, logo, context.loader, context.level, context.showsNumbers, canWatch = channel != null)
}
