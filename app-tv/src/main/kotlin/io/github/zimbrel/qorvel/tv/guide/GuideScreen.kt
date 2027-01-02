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
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.layout.layout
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
import io.github.zimbrel.qorvel.core.db.HiddenItem
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.ShownProgramme
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.ChannelNumbers
import io.github.zimbrel.qorvel.core.overlay.NumberedChannel
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.guide_group_fill
import io.github.zimbrel.qorvel.resources.guide_help
import io.github.zimbrel.qorvel.resources.guide_help_groups
import io.github.zimbrel.qorvel.resources.guide_help_missing
import io.github.zimbrel.qorvel.resources.guide_help_no_programme
import io.github.zimbrel.qorvel.resources.guide_help_playlist
import io.github.zimbrel.qorvel.resources.guide_help_playlist_empty
import io.github.zimbrel.qorvel.resources.guide_help_playlist_menu
import io.github.zimbrel.qorvel.resources.guide_playlist_fill
import io.github.zimbrel.qorvel.resources.guide_sheet_help
import io.github.zimbrel.qorvel.resources.guide_sheet_help_further
import io.github.zimbrel.qorvel.resources.list_empty
import io.github.zimbrel.qorvel.resources.list_help_new_playlist
import io.github.zimbrel.qorvel.resources.list_no_guide
import io.github.zimbrel.qorvel.resources.list_no_title
import io.github.zimbrel.qorvel.resources.menu_help
import io.github.zimbrel.qorvel.resources.rail_help
import io.github.zimbrel.qorvel.resources.settings_remote_key_left
import io.github.zimbrel.qorvel.resources.settings_remote_key_right
import io.github.zimbrel.qorvel.tv.channels.Brand
import io.github.zimbrel.qorvel.tv.channels.GroupsColumn
import io.github.zimbrel.qorvel.tv.channels.ChannelListCursor
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey
import io.github.zimbrel.qorvel.tv.channels.ChannelListOutcome
import io.github.zimbrel.qorvel.tv.channels.ChannelListState
import io.github.zimbrel.qorvel.tv.channels.ChannelLists
import io.github.zimbrel.qorvel.tv.channels.InsetShows
import io.github.zimbrel.qorvel.tv.channels.ListGeometry
import io.github.zimbrel.qorvel.tv.channels.ListNotice
import io.github.zimbrel.qorvel.tv.channels.Message
import io.github.zimbrel.qorvel.tv.channels.ProgrammeKind
import io.github.zimbrel.qorvel.tv.channels.RowReads
import io.github.zimbrel.qorvel.tv.channels.columnSpoken
import io.github.zimbrel.qorvel.tv.channels.isInTheColumn
import io.github.zimbrel.qorvel.tv.channels.missingSaid
import io.github.zimbrel.qorvel.tv.channels.missingText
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
import io.github.zimbrel.qorvel.tv.organize.MenuAction
import io.github.zimbrel.qorvel.tv.organize.MenuEntry
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.organize.OrganizeMenuPanel
import io.github.zimbrel.qorvel.tv.organize.PlaylistGesture
import io.github.zimbrel.qorvel.tv.organize.rememberGestureWriting
import io.github.zimbrel.qorvel.tv.organize.spoken
import io.github.zimbrel.qorvel.tv.reminders.ReminderSource
import io.github.zimbrel.qorvel.tv.reminders.ScreenReminders
import io.github.zimbrel.qorvel.tv.reminders.rememberReminders
import io.github.zimbrel.qorvel.tv.remote.RemoteBack
import io.github.zimbrel.qorvel.tv.remote.rememberGestureDetector
import io.github.zimbrel.qorvel.tv.remote.remoteKeys
import io.github.zimbrel.qorvel.tv.ui.LINES_TOP
import io.github.zimbrel.qorvel.tv.ui.LocalLineKeys
import io.github.zimbrel.qorvel.tv.ui.ScreenBand
import io.github.zimbrel.qorvel.tv.ui.helpWithArrows
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.language.LocaleFormats
import io.github.zimbrel.qorvel.tv.ui.rememberLineKeys
import io.github.zimbrel.qorvel.tv.ui.rememberNow
import io.github.zimbrel.qorvel.tv.ui.text.countryTitle
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import io.github.zimbrel.qorvel.tv.ui.theme.helpText
import kotlin.math.abs
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.stateIn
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
    /** Whether the remote is on the grid or on what it opens, not on the main menu nor on the groups: read when the cells draw. */
    val hasRemote: State<Boolean> = mutableStateOf(true),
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
 * @param hasRemote false while what is above the guide has the keys: the guide only shows. [isUnderPanel], that is a panel, which says its keys by itself.
 * @param onSearch the search was asked for by its key, the remote being on that channel, in the group with that key; [onProfiles], the profiles.
 * @param inset where the channel that plays on under it has its picture: nothing is painted there but the sheet and its veil.
 * @param shown what the window shows, null when nothing plays in it: OK on that again is [onFullScreen], in the group with that key, as are the buttons of the sheet.
 * @param lastPlaylist the key of the playlist watched last, which the column of the groups opens on as long as the remote stayed on the line it opened on.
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
    isUnderPanel: Boolean = false,
    opensSheet: Boolean = false,
    onSheetBack: (() -> Unit)? = null,
    lastPlaylist: String? = null,
) {
    val now = rememberNow(source.clock)
    val shownLists = rememberUpdatedState(lists)
    val column = remember {
        GuideColumn(ChannelListState(ranking, ChannelListFocus.CHANNELS, openOn, group), shownLists, MenuAction.NEW_PLAYLIST in source.organizer.actions)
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
    val organizer = source.organizer
    // Where the list stands for the menus of the playlists, which act there and are taken back there: the remote is in the guide.
    val menus = remember(organizer) {
        ChannelListCursor(ChannelListState(ranking, ChannelListFocus.CHANNELS, channel = null), shownLists, NOTHING_HIDDEN, organizer.actions intersect OF_THE_GUIDE)
    }
    val writing = rememberGestureWriting(menus, organizer, shownLists, NOTHING_HIDDEN, notice) { gesture ->
        // Its line goes, and its sheet with it, not to be there again if it comes back.
        when (gesture) {
            is PlaylistGesture.Remove -> cursor.closeSheetOf(gesture.channel, gesture.playlist)
            is OrganizeGesture.RemoveFromRecent -> gesture.channels.forEach { cursor.closeSheetOf(it, OrderContainer.Recent.encode()) }
            else -> Unit
        }
    }
    val hasPlaylists = MenuAction.ADD_TO_PLAYLIST in organizer.actions
    val leavesRecent = MenuAction.REMOVE_FROM_RECENT in organizer.actions
    val pressMenus = { key: ChannelListKey ->
        reads.onMove()
        notice.hide()
        menus.press(key, now = 0, shown = null) { null }.gesture?.let(writing::make)
    }
    val openPlaylists = {
        // With nothing else to do than to add it, the playlists are listed at once.
        if (cursor.channel?.let { menus.openMenuOn(it, cursor.group) } == true && menus.menu?.entries?.singleOrNull() == MenuAction.ADD_TO_PLAYLIST) pressMenus(ChannelListKey.OK)
    }
    // A button of the sheet does at once what the menu of the channel would.
    val choose = { entry: MenuEntry ->
        if (cursor.channel?.let { menus.openMenuOn(it, cursor.group) } == true) {
            while (menus.menu.let { it != null && it.selected != entry && it.selected != it.entries.last() }) menus.press(ChannelListKey.DOWN, now = 0, shown = null) { null }
            if (menus.menu?.selected == entry) pressMenus(ChannelListKey.OK) else menus.backToTheList()
        }
    }
    // What the menus lead to in the column of the groups, as in the list: a playlist with nothing left in it, and back from there.
    LaunchedEffect(menus) {
        snapshotFlow { menus.state }.drop(1).collect { at ->
            val isInColumn = at.focus.isInTheColumn
            if (!isInColumn && !column.isOpen) return@collect
            if (!column.isOpen) cursor.toColumn()
            column.goTo(at)
            if (!isInColumn) cursor.fromColumn(source.clock.now())
        }
    }
    // Any other key: nothing is taken back any more.
    val quiet = {
        notice.hide()
        menus.backToTheList()
    }
    val reminders = rememberReminders(source.reminders, language, notice, now)
    val inColumn = { key: ChannelListKey, isHeld: Boolean ->
        if (key == ChannelListKey.OK && column.isOnNewPlaylist) {
            writing.make(PlaylistGesture.Make(null))
        } else {
            val outcome = column.press(key, currentShown, isHeld)
            if (!column.isOpen) cursor.fromColumn(source.clock.now())
            if (outcome == ChannelListOutcome.Top) currentOnTop()
        }
    }
    val currentLastPlaylist by rememberUpdatedState(lastPlaylist)
    // Whether the remote is still on the line it opened on, whatever the time: Left goes through what was on there before it leaves the grid.
    var isUntouched by remember { mutableStateOf(true) }
    val leave = { exit: GuideExit ->
        // An empty list shows no column.
        if (exit == GuideExit.COLUMN && column.ranked.groups.all { it.channels.isEmpty() }) {
            currentOnTop()
        } else {
            val before = cursor.where
            column.follow(cursor.channel, cursor.group, cursor.line)
            if (exit == GuideExit.COLUMN) cursor.toColumn()
            column.press(exit.columnKey, currentShown)
            if (exit == GuideExit.COLUMN && isUntouched) currentLastPlaylist?.let(column::toPlaylist)
            isUntouched = false
            if (exit != GuideExit.COLUMN) cursor.inAnotherGroup(before, source.clock.now())
        }
    }
    val sheetScroll = rememberSheetScroll()
    val inGrid = inGrid@{ key: GuideKey, isFirst: Boolean ->
        val channel = cursor.channel
        val programme = cursor.selected
        val wasOpen = cursor.isSheetOpen
        val kind = programme?.let { kindOf(it, cursor.details, source.clock.now()) }
        val actions = kind?.let { SheetAction.of(it, reminders.stateOf(checkNotNull(channel), programme.start) != null, cursor.wasToCome, hasPlaylists, leavesRecent && cursor.isInRecent) }.orEmpty()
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
        if (key != GuideKey.OK || (wasOpen && action != SheetAction.PLAYLISTS && action != SheetAction.REMOVE_FROM_RECENT)) cursor.press(key, source.clock.now(), actions.size)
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
            action == SheetAction.PLAYLISTS -> if (cursor.isInRecent) choose(MenuAction.ADD_TO_PLAYLIST) else openPlaylists()
            action == SheetAction.REMOVE_FROM_RECENT -> choose(MenuAction.REMOVE_FROM_RECENT)
            (action == SheetAction.REMIND || action == SheetAction.FORGET) && programme != null -> reminders.toggle(channel, programme)
        }
    }
    // A key held down goes through the time, never out of the grid: only its first press may leave it.
    val press = { key: GuideKey, isFirst: Boolean ->
        reads.onMove()
        quiet()
        val exit = if (column.isOpen || (key == GuideKey.LEFT && !isFirst)) null else cursor.exitOf(key, source.clock.now())
        when {
            // Nor does it go up two levels of the column.
            column.isOpen -> if (key != GuideKey.LEFT || isFirst) inColumn(columnKeyOf(key), !isFirst)
            exit != null -> leave(exit)
            else -> {
                if (key != GuideKey.LEFT && key != GuideKey.RIGHT && key != GuideKey.BACK) isUntouched = false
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
            quiet()
            kept.keep { press(key, true) }
        } else {
            press(key, isFirst)
        }
    }
    val sheet = sheet@{
        // Open already, it has the remote, and closes by Back.
        if (cursor.isSheetOpen || menus.menu != null || (column.isOpen && column.groupUnder == null)) return@sheet
        reads.onMove()
        quiet()
        when {
            column.isOpen -> column.groupUnder?.let(menus::openMenuOf)
            cursor.channel == null -> Unit
            cursor.selected != null -> cursor.press(GuideKey.OK, source.clock.now())
            // Without a programme there is no sheet: what it would lead to opens at once.
            cursor.isRead -> openPlaylists()
        }
    }
    val remind = {
        val channel = cursor.channel
        val programme = cursor.selected
        // The sheet says what OK does there.
        if (channel != null && programme != null && programme.start > source.clock.now() && !cursor.isSheetOpen && !column.isOpen && menus.menu == null) {
            quiet()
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
            isUntouched = false
            val before = cursor.where
            column.goTo(found.channel, found.group)
            cursor.toChannel(found.channel, before, source.clock.now())
            column.follow(cursor.channel, cursor.group, cursor.line)
        }
        found != null
    }
    // As the key does, they take away the one that was kept, and the number being typed.
    val lineKeys = rememberLineKeys(
        onOk = {
            if (hasRemote && menus.menu == null && !cursor.isSheetOpen) {
                kept.drop()
                if (typing.take(RemoteAction.PLAY_OR_PROGRAM_DETAILS, RemoteKeys.DPAD_CENTER, heldOk = RemoteAction.PROGRAM_INFO)) {
                    reads.onMove()
                    quiet()
                } else {
                    pressOrKeep(GuideKey.OK, true)
                }
            }
        },
        onHeld = {
            if (hasRemote) {
                kept.drop()
                typing.drop()
                sheet()
            }
        },
    )
    val sheetKeys = rememberLineKeys(
        onOk = {
            if (hasRemote && menus.menu == null && cursor.isSheetOpen) {
                kept.drop()
                pressOrKeep(GuideKey.OK, true)
            }
        },
    )
    val menuKeys = rememberLineKeys(
        onOk = {
            kept.drop()
            if (menus.menu != null) pressMenus(ChannelListKey.OK)
        },
        onStep = { by -> if (menus.menu != null) repeat(abs(by)) { pressMenus(if (by < 0) ChannelListKey.UP else ChannelListKey.DOWN) } },
    )
    val takesNumbers = { !cursor.isSheetOpen && menus.menu == null && shownLists.value.channels.isNotEmpty() }
    val detector = rememberGestureDetector(onPress = typing::onPress) { action, keyCode ->
        kept.drop()
        if (action == RemoteAction.NUMBER_ENTRY && !takesNumbers()) return@rememberGestureDetector
        if (typing.take(action, keyCode, heldOk = RemoteAction.PROGRAM_INFO)) {
            reads.onMove()
            quiet()
            return@rememberGestureDetector
        }
        when (action) {
            RemoteAction.SEARCH -> currentOnSearch(cursor.channel, cursor.group)
            RemoteAction.REMINDER_OR_RECORD -> remind()
            RemoteAction.PROGRAM_INFO -> sheet()
            RemoteAction.SWITCH_PROFILE -> currentOnProfiles()
            else -> KEYS[action]?.let { key ->
                when {
                    menus.menu != null -> pressMenus(columnKeyOf(key))
                    key == GuideKey.BACK && menus.offersUndo && !cursor.isSheetOpen -> pressMenus(ChannelListKey.BACK)
                    else -> pressOrKeep(key, true)
                }
            }
        }
    }
    RemoteBack(RemoteContext.GUIDE, detector, hasRemote)
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus, hasRemote) { if (hasRemote) focus.requestFocus() else kept.drop() }
    val direction = LocalLayoutDirection.current
    val arrow = remember { HeldArrow() }
    // The repeats of a key that went from the grid to the column, or back, or closed the sheet, are not for where it arrived.
    var hasCrossed by remember { mutableStateOf(false) }
    val move = move@{ key: GuideKey, event: KeyEvent ->
        val isSideways = key == GuideKey.LEFT || key == GuideKey.RIGHT
        val isFirst = event.nativeKeyEvent.repeatCount == 0
        if (isFirst) hasCrossed = false else if (hasCrossed) return@move
        // Left kept down is the press that was kept, not another key.
        if (isFirst || key != GuideKey.LEFT) kept.drop()
        if (menus.menu != null) {
            pressMenus(columnKeyOf(key))
            hasCrossed = menus.menu == null
            return@move
        }
        val wasOpen = column.isOpen
        val hadSheet = cursor.isSheetOpen
        when (if (isSideways && !cursor.isSheetOpen && !column.isOpen) with(event.nativeKeyEvent) { arrow.moveOf(downTime, eventTime) } else ArrowMove.PROGRAMME) {
            ArrowMove.PROGRAMME -> pressOrKeep(key, isFirst)
            ArrowMove.DAY -> {
                kept.drop()
                reads.onMove()
                quiet()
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
            if (column.ranked.groups.all { it.channels.isEmpty() }) {
                Brand(Modifier.padding(start = ScreenBand.BRAND_START, top = 22.dp))
                Message(stringResource(Res.string.list_empty), Modifier.padding(start = AFTER_BAND, top = EMPTY_TOP))
                return@WithBoundedText
            }
            val about = rememberAbout(cursor, reads, source, language)
            val isOurs = rememberUpdatedState(hasRemote)
            // What is over the grid has the remote: the programme it is about is outlined.
            val onGrid = remember(column, cursor, menus) { derivedStateOf { isOurs.value && !column.isOpen && !cursor.isSheetOpen && menus.menu == null } }
            val context = remember(reads, logos, loader, now, level, scale, lists.showsNumbers) { GuideContext(reads, logos, loader, now, level, scale, lists.showsNumbers, onGrid) }
            CompositionLocalProvider(LocalLineKeys provides lineKeys) {
                GuideBand(column, level, scale, hasRemote, hasMenu = menus.menu != null)
            }
            Summary(cursor, about, context, column, notice, menus.menu != null, hasRemote, isUnderPanel, scale, Modifier.padding(start = AFTER_BAND, end = inset?.let { it.end + it.width + 30.dp } ?: 40.dp))
            CompositionLocalProvider(LocalLineKeys provides lineKeys) {
                GuideGrid(cursor, context, reminders, onCount = { count -> Reads(cursor, count, source, language) }, Modifier.padding(top = GRID_TOP))
            }
            if (inset != null && isWindowEmpty) EmptyWindow(inset, cursor, context, playsOnOk = hasRemote && !column.isOpen && !cursor.isSheetOpen && menus.menu == null)
            // Its menu takes its place, and gives it back.
            if (cursor.isSheetOpen && menus.menu == null) {
                CompositionLocalProvider(LocalLineKeys provides sheetKeys) { Sheet(cursor, about, context, reminders, sheetScroll, hasPlaylists, leavesRecent) }
            }
            menus.menu?.let {
                CompositionLocalProvider(LocalLineKeys provides menuKeys) {
                    OrganizeMenuPanel(it, menus.ranked, lists, level, scale, Modifier.padding(start = ScreenBand.WIDTH + 12.dp, top = COLUMN_TOP, bottom = 12.dp).width(ListGeometry.MENU_WIDTH))
                }
            }
            writing.Questions()
            if (hasRemote) Announcer(cursor, column, reminders, lists.showsNumbers, hasPlaylists, leavesRecent, menus.menu?.let { it.spoken(it.selected, menus.ranked, lists) })
            notice.Content(onGone = menus::dropUndo, Modifier.align(Alignment.BottomCenter).padding(start = AFTER_BAND, end = 28.dp).padding(bottom = 20.dp))
            typing.Shown({ typed -> find(typed.value)?.let { lists.channels.nameOf(it) } }, Modifier.align(Alignment.TopEnd).numberPlace(inset))
        }
    }
}

/**
 * The groups in their band, always there: the one of the grid is marked while the remote is elsewhere, and the main menu takes the place of the band
 * when it is open. By itself, for the grid to be composed again by nothing the groups do.
 */
@Composable
private fun GuideBand(column: GuideColumn, level: RenderLevel, heightScale: Float, hasRemote: Boolean, hasMenu: Boolean) {
    ScreenBand(Modifier.testTag(GUIDE_BAND_TAG)) {
        // Read here and not above: what the column does is for this part alone to follow.
        Box(Modifier.fillMaxSize().then(if (column.isOpen) Modifier.testTag(GUIDE_GROUPS_TAG) else Modifier)) {
            GroupsColumn(column, level, heightScale, hasRemote, Modifier.padding(start = ScreenBand.MARGIN, end = ScreenBand.MARGIN, top = LINES_TOP, bottom = 12.dp), hasMenu = hasMenu)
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
    LaunchedEffect(cursor, source, language) { readShown({ cursor.wanted(currentCount) }, { source.windows(it, language) }, cursor::onRead) }
}

/**
 * Has [read] follow what is [wanted], which changes with the states of the screen, and gives what it reads to [onRead].
 *
 * [wanted] is told here, on the thread of the screen, and [read] is given only what it says: it works on another thread, and a state followed
 * from there has the derived states of the screen worked out on both at once. One may then keep what it was before a key, until its own states
 * change again: the column of the groups stays folded, and Back is lost.
 */
internal suspend fun readShown(wanted: () -> GuideWindow, read: (Flow<GuideWindow>) -> Flow<GuideRows>, onRead: (GuideRows) -> Unit): Unit = coroutineScope {
    read(snapshotFlow(wanted).stateIn(this)).collect(onRead)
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
private fun Summary(cursor: GuideCursor, about: State<ShownProgramme?>, context: GuideContext, column: GuideColumn, notice: ListNotice, inMenu: Boolean, hasRemote: Boolean, isUnderPanel: Boolean, heightScale: Float, modifier: Modifier) = Box(modifier.fillMaxWidth()) {
    val missing = cursor.missing
    val channel = cursor.details
    if (channel == null && missing == null) {
        if (column.groupUnder != null || column.isOnNewPlaylist || !hasRemote) KeysHelp(cursor, column, inMenu, hasRemote, isUnderPanel)
        return@Box
    }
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
            Modifier.testTag(GUIDE_TITLE_TAG).padding(vertical = if (heightScale > 1f) 1.dp else 3.dp),
            color = CadranColors.Text,
            style = cadranTitle(30.sp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val text = when {
            // The keys under it say how to remove it.
            missing != null -> missingText(missing)
            programme == null && cursor.isRead -> stringResource(Res.string.list_no_guide)
            else -> about.value?.summary.orEmpty()
        }
        Text(text, color = CadranColors.TextSecondary, style = cadranText(13.sp).copy(lineHeight = 1.3.em), maxLines = if (heightScale > SUMMARY_FULL_UP_TO) 2 else 3, overflow = TextOverflow.Ellipsis)
    }
    notice.InHelp(Modifier.endingAboveTheGrid()) { KeysHelp(cursor, column, inMenu, hasRemote, isUnderPanel) }
}

/** Where the help is, or higher up for what would go over the grid there. */
private fun Modifier.endingAboveTheGrid() = layout { measurable, constraints ->
    val notice = measurable.measure(constraints)
    val top = minOf(HELP_TOP.roundToPx(), (GRID_TOP - 2.dp).roundToPx() - notice.height)
    layout(notice.width, top + notice.height) { notice.placeRelative(0, top) }
}

/** The keys of what the remote is in: a menu, the column of the groups, or the grid. */
@Composable
private fun KeysHelp(cursor: GuideCursor, column: GuideColumn, inMenu: Boolean, hasRemote: Boolean, isUnderPanel: Boolean) {
    if (isUnderPanel) return
    Text(
        helpWithArrows(
            when {
                // The main menu is in the place of the band: what its keys do is said here, where the help is.
                !hasRemote -> Res.string.rail_help
                inMenu -> if (column.playlist != null) Res.string.guide_help_playlist_menu else Res.string.menu_help
                column.isOpen && column.isOnNewPlaylist -> Res.string.list_help_new_playlist
                column.groupUnder != null -> if (column.position?.channel == null) Res.string.guide_help_playlist_empty else Res.string.guide_help_playlist
                column.isOpen -> Res.string.guide_help_groups
                // Without a sheet, the long OK opens the menu of the channel.
                cursor.missing != null -> Res.string.guide_help_missing
                cursor.selected == null && cursor.isRead -> Res.string.guide_help_no_programme
                else -> Res.string.guide_help
            },
        ),
        // Beside the window the room is 402 dp: the whole of it takes two lines, whatever the size of the texts.
        Modifier.padding(top = HELP_TOP).testTag(GUIDE_HELP_TAG),
        color = CadranColors.TextSecondary,
        style = helpText().copy(lineHeight = 1.2.em),
        maxLines = 2,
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
private fun Sheet(cursor: GuideCursor, about: State<ShownProgramme?>, context: GuideContext, reminders: ScreenReminders, scroll: SheetScroll, hasPlaylists: Boolean, leavesRecent: Boolean) {
    val channel = cursor.channel ?: return
    val programme = cursor.selected ?: return
    val actions = SheetAction.of(cursor.selectedKind ?: return, reminders.stateOf(channel, programme.start) != null, cursor.wasToCome, hasPlaylists, leavesRecent && cursor.isInRecent)
    val button = cursor.sheetButton.coerceAtMost(actions.lastIndex)
    // The arrow that goes back to what is before: the other way round where the time goes to the left.
    val back = stringResource(if (LocalLayoutDirection.current == LayoutDirection.Ltr) Res.string.settings_remote_key_left else Res.string.settings_remote_key_right)
    val help = if (button <= 0) stringResource(Res.string.guide_sheet_help, back) else stringResource(Res.string.guide_sheet_help_further)
    GuideSheet(channel, cursor.details ?: return, programme, actions, button, about, context, help, scroll)
}

/** Tells what the remote reaches: the system's focus does not move, and what it holds would be read as a whole. */
@Composable
private fun Announcer(cursor: GuideCursor, column: GuideColumn, reminders: ScreenReminders, showsNumbers: Boolean, hasPlaylists: Boolean, leavesRecent: Boolean, inMenu: String?) {
    if (inMenu != null) {
        Spacer(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = inMenu })
        return
    }
    if (column.isOpen) {
        columnSpoken(column, howToFill = Res.string.guide_playlist_fill, howToFillGroup = Res.string.guide_group_fill)?.let { text -> Spacer(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = text }) }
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
        if (cursor.isSheetOpen) kind?.let { of -> SheetAction.of(of, reminder != null, cursor.wasToCome, hasPlaylists, leavesRecent && cursor.isInRecent).let { it[cursor.sheetButton.coerceAtMost(it.lastIndex)] }.label() } else kind?.let { spokenKind(it, reminder) },
        if (programme == null && cursor.isRead && missing == null) stringResource(Res.string.list_no_guide) else null,
    ).joinToString(", ")
    Spacer(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = text })
}

internal const val SEPARATOR = " · "

/** A day, as ICU skeletons name it. */
private const val DAY = "MMMEd"
private val EMPTY_TOP = 65.dp

/** High enough for three lines of summary over the help. */
private val SUMMARY_TOP = 51.dp

/** In larger texts, a third line of summary would touch the help. */
private const val SUMMARY_FULL_UP_TO = 1.05f

/** Two lines of help fit between the summary and the grid, in every size of text. */
private val HELP_TOP = 167.dp

/** What is said of the programme starts a little after the band, whose edge nothing crosses. */
private val AFTER_BAND = ScreenBand.WIDTH + 20.dp
private val GRID_TOP = 203.dp

/** Under the name of the group the grid shows, which stays in sight. */
private val COLUMN_TOP = GRID_TOP + GUIDE_HEADER_HEIGHT

/** The channel that plays is over the grid, beside what is said of the selected programme. */
internal val GUIDE_INSET = LiveInset(top = 18.dp, end = 20.dp, width = 320.dp)

/** What the menus offer from the guide: the rest is arranged from the list. */
private val OF_THE_GUIDE = setOf(
    MenuAction.REMOVE_FROM_RECENT, MenuAction.ADD_TO_PLAYLIST, MenuAction.REMOVE_FROM_PLAYLIST, MenuAction.NEW_PLAYLIST, MenuAction.RENAME_PLAYLIST, MenuAction.FIRST_NUMBER, MenuAction.DELETE_PLAYLIST,
)

/** No menu here leads to the hidden items: they are not read. */
private val NOTHING_HIDDEN: State<List<HiddenItem>> = mutableStateOf(emptyList())

internal const val GUIDE_TAG = "guide"
internal const val GUIDE_TITLE_TAG = "guide-title"
/** On the band while the remote is among the groups: it is always there, this says what it is showing. */
internal const val GUIDE_GROUPS_TAG = "guide-groups"
internal const val GUIDE_BAND_TAG = "guide-band"
internal const val GUIDE_HELP_TAG = "guide-help"

/** The window with nothing in it: the channel under the remote and what OK plays there, as [guideOk] has it: the selected programme again, or what is on now. */
@Composable
private fun EmptyWindow(inset: LiveInset, cursor: GuideCursor, context: GuideContext, playsOnOk: Boolean) {
    // There may be nothing to watch under the remote: the group is empty, or the channel of a playlist is gone.
    val channel = cursor.channel?.takeIf { cursor.missing == null }
    val logo = channel?.let { context.reads.logoUrl(it, context.logos).value }
    val now = context.now.value
    // Composed again only where OK comes to play something else, not at each move.
    val seenAgain by remember(cursor) { derivedStateOf { cursor.selected?.takeIf { cursor.selectedKind == ProgrammeKind.REPLAYABLE } } }
    val again = seenAgain.takeIf { playsOnOk }
    val played = channel?.let { on -> again ?: cursor.shownOn(on).firstOrNull { it.start <= now && now < it.stop } }
    // Until the guide of the channel is read, OK waits to know what it does.
    val isKnown by remember(cursor) { derivedStateOf { cursor.selected != null || cursor.isRead } }
    InsetPlaceholder(inset, cursor.details, played?.title, logo, context.loader, context.level, context.showsNumbers, canWatch = playsOnOk && channel != null && isKnown, isAgain = again != null)
}
