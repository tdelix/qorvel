package io.github.zimbrel.qorvel.tv.channels

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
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
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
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
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelNumbers
import io.github.zimbrel.qorvel.core.overlay.NumberedChannel
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.channels_skipped
import io.github.zimbrel.qorvel.resources.list_help_all_hidden
import io.github.zimbrel.qorvel.resources.list_help_channels
import io.github.zimbrel.qorvel.resources.list_help_countries
import io.github.zimbrel.qorvel.resources.list_help_group_empty
import io.github.zimbrel.qorvel.resources.list_help_groups
import io.github.zimbrel.qorvel.resources.list_help_missing
import io.github.zimbrel.qorvel.resources.list_help_moving
import io.github.zimbrel.qorvel.resources.list_help_moving_group
import io.github.zimbrel.qorvel.resources.list_help_moving_ticked
import io.github.zimbrel.qorvel.resources.list_help_new_playlist
import io.github.zimbrel.qorvel.resources.list_help_playlist_empty
import io.github.zimbrel.qorvel.resources.list_help_programmes
import io.github.zimbrel.qorvel.resources.list_help_themes
import io.github.zimbrel.qorvel.resources.list_moving_at
import io.github.zimbrel.qorvel.resources.list_no_title
import io.github.zimbrel.qorvel.resources.list_then_title
import io.github.zimbrel.qorvel.resources.list_until
import io.github.zimbrel.qorvel.resources.menu_help
import io.github.zimbrel.qorvel.resources.menu_hide_help
import io.github.zimbrel.qorvel.resources.organize_undo
import io.github.zimbrel.qorvel.resources.selection_entered
import io.github.zimbrel.qorvel.resources.selection_help
import io.github.zimbrel.qorvel.tv.live.InsetPlaceholder
import io.github.zimbrel.qorvel.tv.live.LiveInset
import io.github.zimbrel.qorvel.tv.live.backgroundAround
import io.github.zimbrel.qorvel.tv.live.nameOf
import io.github.zimbrel.qorvel.tv.live.numberPlace
import io.github.zimbrel.qorvel.tv.live.rememberNumberTyping
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.organize.HiddenItemsPanel
import io.github.zimbrel.qorvel.tv.organize.LeaveSelectionDialog
import io.github.zimbrel.qorvel.tv.organize.ListOrganizer
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.organize.OrganizeMenuPanel
import io.github.zimbrel.qorvel.tv.organize.SelectionActionsPanel
import io.github.zimbrel.qorvel.tv.organize.SelectionBar
import io.github.zimbrel.qorvel.tv.organize.help
import io.github.zimbrel.qorvel.tv.organize.rememberGestureWriting
import io.github.zimbrel.qorvel.tv.organize.rememberSameList
import io.github.zimbrel.qorvel.tv.organize.selectionSpoken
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
import io.github.zimbrel.qorvel.tv.ui.rememberLineKeys
import io.github.zimbrel.qorvel.tv.ui.rememberNow
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.helpText
import kotlin.math.abs
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** What the list of the channels takes from the app. */
class ChannelListSource(
    /** What a channel shows, in a language (BCP 47). */
    val onAir: (channel: Channel, language: String) -> Flow<OnAir>,
    /** Its programmes of the last hours and of the next ones. */
    val programmes: (channel: Channel, language: String) -> Flow<List<ListedProgramme>>,
    /** The address of its logo, which may hold credentials. */
    val logoUrl: suspend (channel: Channel) -> String?,
    val logos: suspend () -> LogoLoader,
    val clock: Clock,
    val renderLevel: Flow<RenderLevel>,
    val organizer: ListOrganizer,
    val reminders: ReminderSource = ReminderSource.NONE,
    /** What the guides kept hold of the channels of each window, the titles in a language (BCP 47): from one window to the next it reads only what comes in. */
    val guide: (shown: Flow<GuideWindow>, language: String) -> Flow<GuideRows> = { _, _ -> emptyFlow() },
    /** The names of the sources, by their identifiers: a playlist may have channels of several. */
    val providers: Flow<Map<String, String>> = flowOf(emptyMap()),
)

/**
 * The list of the channels on the whole screen: those of one group under its name, the selected one as a card, and its programmes under the window. The
 * groups are before the channels, in a band the main menu takes the place of when it is open: nothing covers the channels.
 * The remote goes through [ChannelListCursor], from [initial]. [lists] may be replaced while it is open.
 *
 * Written for a slow device and tens of thousands of channels: the remote has one focus, that of the whole screen, and moves
 * a cursor; a key composes again the lines it changes, the time that passes none; what a row reads waits for the remote to rest.
 *
 * @param onPlay OK on a channel, in the group with that key, for the window to show it.
 * @param onClose the key that closes the list from anywhere in it; as it was then.
 * @param onTop Back or Left was pressed at the top of the list, where nothing in it is left to go up to; as it was then.
 * @param hasRemote false while the main menu, in the place of the groups, has the keys: the list only shows.
 * @param skipped the channels the import that just ended left out.
 * @param inset where the channel that plays on under it has its picture: nothing is painted there, nor under it.
 * @param onReplay OK on a programme of the past that can be seen again, on a channel of the group with that key.
 * @param onGuide the guide was asked for by its key, the list being there; [onSearch] is for the search, [onProfiles] for the profiles.
 * @param shown what the window shows, null when nothing plays in it: OK on that again is [onFullScreen], in the group with that key.
 * @param lastPlaylist the key of the playlist watched last, which the column of the groups opens on as long as the remote went nowhere.
 * @param isWindowEmpty nothing plays under [inset]: the window says which channel OK would put there.
 */
@Composable
fun ChannelListScreen(
    lists: ChannelLists,
    initial: ChannelListState<Channel>,
    source: ChannelListSource,
    onPlay: (Channel, group: String?) -> Unit,
    onClose: (ChannelListState<Channel>) -> Unit,
    modifier: Modifier = Modifier,
    skipped: Int = 0,
    onReplay: (Channel, group: String?, programme: ListedProgramme) -> Unit = { _, _, _ -> },
    inset: LiveInset? = null,
    onGuide: (ChannelListState<Channel>) -> Unit = {},
    onSearch: (ChannelListState<Channel>) -> Unit = {},
    onProfiles: () -> Unit = {},
    onTop: (ChannelListState<Channel>) -> Unit = onClose,
    hasRemote: Boolean = true,
    shown: InsetShows<Channel>? = null,
    onFullScreen: (group: String?) -> Unit = {},
    isWindowEmpty: Boolean = false,
    onAt: (ChannelListState<Channel>) -> Unit = {},
    lastPlaylist: String? = null,
) {
    val shownLists = rememberUpdatedState(lists)
    val hidden = source.organizer.hidden.collectAsState(emptyList())
    // Looked for under an open menu alone: it goes through the whole list.
    var isMenuOpen by remember { mutableStateOf(false) }
    val same by rememberSameList(source.organizer, lists.channels, isSearching = isMenuOpen)
    val cursor = remember(hidden) { ChannelListCursor(initial, shownLists, hidden, source.organizer.actions, source.organizer.engineOf, alsoAt = { same?.othersOf(it) }) }
    LaunchedEffect(cursor) { snapshotFlow { cursor.menu?.channel != null }.collect { isMenuOpen = it } }
    val reads = remember(source) { RowReads(source.onAir, source.logoUrl) }
    LaunchedEffect(reads) { reads.run() }
    // Where the cursor is, told without these screens being made again at each move.
    val currentOnAt by rememberUpdatedState(onAt)
    LaunchedEffect(cursor) { snapshotFlow { cursor.state }.collect { currentOnAt(it) } }
    val language = LocalConfiguration.current.locales[0].toLanguageTag()
    val now = rememberNow(source.clock)
    val guide = remember(source, language) { RowGuide(source.guide, language) }
    LaunchedEffect(guide) { guide.run() }
    val notice = remember { ListNotice() }
    val reminders = rememberReminders(source.reminders, language, notice, now)
    val programmes = rememberProgrammes(cursor, reads, source, shownLists, reminders, language)

    val currentOnPlay by rememberUpdatedState(onPlay)
    val currentOnClose by rememberUpdatedState(onClose)
    val currentOnReplay by rememberUpdatedState(onReplay)
    val currentOnGuide by rememberUpdatedState(onGuide)
    val currentOnSearch by rememberUpdatedState(onSearch)
    val currentOnProfiles by rememberUpdatedState(onProfiles)
    val currentOnTop by rememberUpdatedState(onTop)
    val currentShown by rememberUpdatedState(shown)
    val shownChannel = rememberUpdatedState(shown?.channel)
    val currentOnFullScreen by rememberUpdatedState(onFullScreen)
    val writing = rememberGestureWriting(cursor, source.organizer, shownLists, hidden, notice, sameOf = { same?.of(it) })
    val currentLastPlaylist by rememberUpdatedState(lastPlaylist)
    val press = { key: ChannelListKey, isHeld: Boolean ->
        val at = source.clock.now()
        reads.onMove()
        notice.hide()
        val step = cursor.press(key, at.toEpochMilliseconds(), currentShown, isHeld, currentLastPlaylist) { channel -> programmes.value?.takeIf { it.channel == channel }?.at(at) }
        step.gesture?.let(writing::make)
        when (val outcome = step.outcome) {
            is ChannelListOutcome.Play -> if (outcome.fullScreen) currentOnFullScreen(cursor.state.group) else currentOnPlay(outcome.channel, cursor.state.group)
            ChannelListOutcome.Top -> currentOnTop(cursor.state)
            is ChannelListOutcome.Replay -> if (outcome.fullScreen) currentOnFullScreen(cursor.state.group) else programmes.value?.takeIf { it.channel == outcome.channel }?.of(outcome.programme)
                ?.let { currentOnReplay(outcome.channel, cursor.state.group, it) }
            is ChannelListOutcome.Remind -> programmes.value?.takeIf { it.channel == outcome.channel }?.of(outcome.programme)
                ?.let { reminders.toggle(outcome.channel, it) }
            is ChannelListOutcome.Missing -> cursor.state.group?.let(shownLists.value::playlistOf)?.channels?.firstOrNull { it.channel == outcome.channel }
                ?.let { notice.show(missingSaid(it), isLong = true) }
            null -> Unit
        }
    }
    // The channel under the remote stands for the one playing: its source and its group come first.
    fun find(number: Int): NumberedChannel? {
        val shown = shownLists.value
        // In a playlist, its own numbers alone; out of them, those of the groups, which it has nothing to say in.
        return ChannelNumbers.find(number, shown.of(cursor.ranking).effective, shown.channels, cursor.channel, cursor.position?.let { cursor.ranked.groups[it.group].key }, shown.playlists)
    }
    val typing = rememberNumberTyping { number ->
        val found = find(number)
        // The window plays on: only the remote moves.
        found?.let { cursor.goTo(it.channel, it.group) }
        found != null
    }
    // What is over the lines has the keys.
    val isOver = { cursor.menu != null || cursor.selectionPanel != null || cursor.hiddenItems != null }
    val lineKeys = rememberLineKeys(
        onOk = {
            if (hasRemote && !isOver()) {
                if (typing.take(RemoteAction.PLAY_CHANNEL, RemoteKeys.DPAD_CENTER)) notice.hide() else press(ChannelListKey.OK, false)
            }
        },
        onHeld = {
            if (hasRemote && !isOver()) {
                typing.drop()
                press(ChannelListKey.MENU, false)
            }
        },
    )
    // Asked for twice before the screen is drawn again, the line is not there the second time.
    val panelKeys = rememberLineKeys(
        onOk = { if (isOver()) press(ChannelListKey.OK, false) }, onHeld = { if (isOver()) press(ChannelListKey.MENU, false) },
        onStep = { by -> if (isOver()) repeat(abs(by)) { press(if (by < 0) ChannelListKey.UP else ChannelListKey.DOWN, false) } },
    )
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val detector = rememberGestureDetector(onPress = typing::onPress) { action, keyCode ->
        if (action == RemoteAction.NUMBER_ENTRY && !cursor.takesNumbers) return@rememberGestureDetector
        if (typing.take(action, keyCode)) {
            notice.hide()
            return@rememberGestureDetector
        }
        when {
            // Out of the list, what is ticked would be lost without a word.
            action in LEAVING && (cursor.selecting != null || cursor.hiddenItems?.ticks != null) -> Unit
            // From wherever the remote is in it; Back first over the list, for nothing to be lost with it.
            action == RemoteAction.CLOSE_CHANNEL_LIST -> if (cursor.closesAtOnce) currentOnClose(cursor.state) else press(ChannelListKey.BACK, false)
            action == RemoteAction.GUIDE -> currentOnGuide(cursor.state)
            action == RemoteAction.SEARCH -> currentOnSearch(cursor.state)
            action == RemoteAction.SWITCH_PROFILE -> currentOnProfiles()
            else -> KEYS[action]?.let { if (isLtr) it else it.mirrored() }?.let { key ->
                // Out of the hidden items it goes back, one level at a time.
                press(if (key == ChannelListKey.LEFT && cursor.hiddenItems != null) ChannelListKey.BACK else key, false)
            }
        }
    }
    RemoteBack(RemoteContext.LIVE_CHANNELS, detector, hasRemote)
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus, hasRemote) { if (hasRemote) focus.requestFocus() }

    val level by source.renderLevel.collectAsState(RenderLevel.STANDARD)
    // Those of the former level are closed.
    val loader by produceState<LogoLoader?>(null, source, level) { value = source.logos() }
    val logos = remember(lists) { RowReads.Logos() }
    val providers by source.providers.collectAsState(emptyMap())

    Box(
        modifier
            .fillMaxSize()
            .backgroundAround(inset.takeUnless { isWindowEmpty })
            .testTag(CHANNEL_LIST_TAG)
            .remoteKeys(RemoteContext.LIVE_CHANNELS, detector)
            .onKeyEvent { event -> event.moves()?.let { typing.drop(); press(it, event.nativeKeyEvent.repeatCount > 0); true } == true }
            .focusRequester(focus)
            .focusable(),
    ) {
        WithBoundedText { scale ->
            val timesWidth = rememberTimesWidth()
            val context = remember(lists, reads, guide, logos, loader, language, now, level, scale, providers, timesWidth) {
                RowContext(lists, reads, guide, logos, loader, language, now, level, scale, timesWidth, shownChannel, onPlay = { channel, group ->
                    typing.drop()
                    // A line on its way is not left there for another one.
                    if (cursor.isMoving) Unit else if (playOf(channel, currentShown).fullScreen) currentOnFullScreen(group) else currentOnPlay(channel, group)
                }, providers)
            }
            if (inset != null && isWindowEmpty) EmptyWindow(inset, cursor, context, hasRemote)
            // Clear of the bar of what is ticked.
            val bottom = if (cursor.isSelecting) ListGeometry.SELECTION_BOTTOM else ListGeometry.BOTTOM
            CompositionLocalProvider(LocalLineKeys provides lineKeys) {
                ChannelsColumn(cursor, context, Modifier.padding(start = ListGeometry.CHANNELS_START, top = ListGeometry.TOP, bottom = bottom).width(ListGeometry.CHANNELS_WIDTH))
                ProgrammesColumn(
                    cursor, programmes, reminders, context,
                    Modifier.align(Alignment.TopEnd)
                        .padding(top = inset?.let { it.bottom + ListGeometry.WINDOW_GAP } ?: ListGeometry.TOP, end = ListGeometry.END, bottom = bottom)
                        .width(ListGeometry.PROGRAMMES_WIDTH),
                )
                GroupsBand(cursor, level, scale, hasRemote)
            }
            Foot(cursor, notice, hasRemote, skipped, Modifier.align(Alignment.BottomStart))
            if (hasRemote) Announcer(cursor, lists, reads, programmes, reminders, now, providers)
            CompositionLocalProvider(LocalLineKeys provides panelKeys) {
                OpenMenu(cursor, lists, level, scale, Modifier.padding(start = ListGeometry.MENU_START, top = ListGeometry.TOP, bottom = ListGeometry.BOTTOM).width(ListGeometry.MENU_WIDTH))
                Selecting(cursor, lists, level, scale)
                // Clear of the notice, which says what OK did.
                OpenHiddenItems(cursor, writing::make, level, scale, Modifier.padding(start = ListGeometry.HIDDEN_START, top = ListGeometry.TOP, bottom = ListGeometry.SELECTION_BOTTOM).width(ListGeometry.HIDDEN_WIDTH))
            }
            writing.Questions()
            typing.Shown({ typed -> find(typed.value)?.let { lists.channels.nameOf(it) } }, Modifier.align(Alignment.TopEnd).numberPlace(inset))
            // Above the bar of what is ticked.
            notice.Content(cursor::dropUndo, Modifier.align(Alignment.BottomCenter).padding(start = ListGeometry.CHANNELS_START, end = 28.dp).padding(bottom = if (cursor.isSelecting) ListGeometry.SELECTION_BOTTOM else ListGeometry.NOTICE_BOTTOM))
        }
    }
}

/** What leads out of the list without going through its keys. */
private val LEAVING = setOf(RemoteAction.GUIDE, RemoteAction.SEARCH, RemoteAction.SWITCH_PROFILE)

/** The bar of what is ticked, the panel of the actions and the question before giving them up; each by itself, for its keys to compose nothing of the list. */
@Composable
private fun Selecting(cursor: ChannelListCursor, lists: ChannelLists, level: RenderLevel, heightScale: Float) {
    val count = cursor.tickedCount ?: return
    cursor.selectionPanel?.let { SelectionActionsPanel(it, count, cursor.ticked ?: return@let, cursor.ranked, lists, level, heightScale, Modifier.padding(start = ListGeometry.MENU_START, top = ListGeometry.TOP, bottom = ListGeometry.SELECTION_BOTTOM).width(ListGeometry.MENU_WIDTH)) }
    Box(Modifier.fillMaxSize()) {
        SelectionBar(count, cursor.batchActions.orEmpty(), Modifier.align(Alignment.BottomCenter).padding(start = ListGeometry.CHANNELS_START, end = 28.dp).padding(bottom = ListGeometry.NOTICE_BOTTOM))
    }
    if (cursor.selecting?.isLeaving == true) {
        LeaveSelectionDialog(count.total, onLeave = { cursor.answerLeaving(abandon = true) }, onStay = { cursor.answerLeaving(abandon = false) })
    }
}

/** The actions of the remote the list reacts to, Up and Down aside, which are no action ([moves]). */
private val KEYS = mapOf(
    RemoteAction.COLUMN_LEFT to ChannelListKey.LEFT,
    RemoteAction.COLUMN_RIGHT to ChannelListKey.RIGHT,
    RemoteAction.PLAY_CHANNEL to ChannelListKey.OK,
    RemoteAction.MENU to ChannelListKey.MENU,
    RemoteAction.NEXT_GROUP to ChannelListKey.NEXT_GROUP,
    RemoteAction.PREVIOUS_GROUP to ChannelListKey.PREVIOUS_GROUP,
    RemoteAction.GO_BACK to ChannelListKey.BACK,
)

/** Right to left, the columns follow each other to the left: each arrow goes to what it points at. */
private fun ChannelListKey.mirrored() = when (this) {
    ChannelListKey.LEFT -> ChannelListKey.RIGHT
    ChannelListKey.RIGHT -> ChannelListKey.LEFT
    else -> this
}

/** Up and Down reach the screens as keys, a key held down included. */
private fun KeyEvent.moves(): ChannelListKey? = if (type != KeyEventType.KeyDown) null else when (key) {
    Key.DirectionUp -> ChannelListKey.UP
    Key.DirectionDown -> ChannelListKey.DOWN
    else -> null
}

/** The programmes of the selected channel, once the remote rests on it. */
@Composable
private fun rememberProgrammes(
    cursor: ChannelListCursor,
    reads: RowReads,
    source: ChannelListSource,
    lists: State<ChannelLists>,
    reminders: ScreenReminders,
    language: String,
): State<ReadProgrammes?> = produceState<ReadProgrammes?>(null, cursor, reads, source, reminders, language) {
    // With what its channel says of its replay, which another list may change.
    snapshotFlow { cursor.channel?.let { it to lists.value.channels[it] } }.collectLatest { selected ->
        val (channel, details) = selected ?: return@collectLatest
        reads.awaitRest()
        combine(source.programmes(channel, language), snapshotFlow { reminders.goneFrom(channel) }) { read, gone -> ReadProgrammes(channel, details, read, gone) }.collect { value = it }
    }
}

/** What is said, in the language of the screen. One said again is another one: it stays as long. */
internal class Said(val said: @Composable () -> String) {
    /** [text], about what [names] names, if anything. */
    constructor(text: StringResource, names: List<String>) : this({ stringResource(text, *names.toTypedArray()) })

    constructor(text: StringResource, names: @Composable () -> List<String> = { emptyList() }) : this({ stringResource(text, *names().toTypedArray()) })
}

/** Says for a while what a key led to, when the screen does not show it, and that Back takes it back when it does. */
@Stable
internal class ListNotice {
    private var said by mutableStateOf<Said?>(null)
    private var offersUndo by mutableStateOf(false)
    private var isLong = false
    private var isInHelp by mutableStateOf(false)

    /**
     * @param isLong it says more than what was done: it stays as long as one that [offersUndo].
     * @param isInHelp it goes in the place of the help ([InHelp]), over nothing of the screen.
     */
    fun show(what: Said, offersUndo: Boolean = false, isLong: Boolean = offersUndo, isInHelp: Boolean = false) {
        said = what
        this.isInHelp = isInHelp
        this.offersUndo = offersUndo
        this.isLong = isLong
    }

    fun hide() {
        said = null
    }

    /** Longer where the system asks for it: a voice reads it after the rest, and what it offers is to be reached. */
    @Composable
    private fun HideInTime(shown: Said, onGone: () -> Unit = {}) {
        val accessibility = LocalAccessibilityManager.current
        LaunchedEffect(shown) {
            val usual = (if (isLong) LONG_SHOWN_FOR else NOTICE_SHOWN_FOR).inWholeMilliseconds
            delay(accessibility?.calculateRecommendedTimeoutMillis(usual, containsText = true, containsControls = offersUndo) ?: usual)
            hide()
            if (offersUndo) onGone()
        }
    }

    /** What was shown for the place of the help, at [modifier], on two lines where one is too short; [help] the rest of the time. */
    @Composable
    fun InHelp(modifier: Modifier, help: @Composable () -> Unit) {
        val shown = said?.takeIf { isInHelp } ?: return help()
        HideInTime(shown)
        Text(
            shown.said(), modifier.background(MaterialTheme.colorScheme.background).semantics { liveRegion = LiveRegionMode.Polite }.testTag(NOTICE_IN_HELP_TAG),
            color = MaterialTheme.colorScheme.primary, style = cadranText(11.5.sp).copy(fontWeight = FontWeight.Bold, lineHeight = 1.2.em), maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }

    /**
     * @param onGone it went by itself: the offer goes with it.
     * @param maxLines more where its place is narrow.
     */
    @Composable
    fun Content(onGone: () -> Unit, modifier: Modifier, maxLines: Int = 2) {
        val shown = said?.takeIf { !isInHelp } ?: return
        HideInTime(shown, onGone)
        val shape = RoundedCornerShape(20.dp)
        val style = cadranText(13.sp).copy(fontWeight = FontWeight.Bold)
        Row(
            modifier
                .background(CadranColors.SurfaceActive, shape)
                .border(1.dp, MaterialTheme.colorScheme.primary, shape)
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // However long the name, the offer stays whole.
            Text(
                shown.said(), Modifier.weight(1f, fill = false),
                color = CadranColors.Text, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
            )
            if (offersUndo) Text(stringResource(Res.string.organize_undo), color = MaterialTheme.colorScheme.primary, style = style, maxLines = 1)
        }
    }
}

/**
 * The groups in their band, always there: that of the channels is marked while the remote is elsewhere. Without the remote, the main menu is in
 * their place. By itself, for nothing of the list to be composed again with it.
 */
@Composable
private fun GroupsBand(cursor: ChannelListCursor, level: RenderLevel, heightScale: Float, hasRemote: Boolean) = ScreenBand(Modifier.testTag(LIST_GROUPS_TAG)) {
    val bottom = if (cursor.isSelecting) ListGeometry.SELECTION_BOTTOM else ListGeometry.BOTTOM
    val hasMenu by remember(cursor) { derivedStateOf { cursor.menu != null || cursor.selectionPanel != null || cursor.hiddenItems != null } }
    GroupsColumn(cursor, level, heightScale, hasRemote, Modifier.padding(start = ScreenBand.MARGIN, end = ScreenBand.MARGIN, top = LINES_TOP, bottom = bottom), wrapsNames = true, hasMenu = hasMenu)
}

/** What the keys do, or what [notice] says in its place, and what the import left out. */
@Composable
private fun Foot(cursor: ChannelListCursor, notice: ListNotice, hasRemote: Boolean, skipped: Int, modifier: Modifier) = Row(
    modifier
        .padding(start = ListGeometry.HELP_START, end = ListGeometry.END, bottom = ListGeometry.HELP_BOTTOM)
        .fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(20.dp),
    verticalAlignment = Alignment.Bottom,
) {
    if (hasRemote) notice.InHelp(Modifier.weight(1f)) { Help(cursor, Modifier.weight(1f)) } else Spacer(Modifier.weight(1f))
    if (skipped > 0) Note(pluralStringResource(Res.plurals.channels_skipped, skipped, LocalFormats.current.number(skipped)))
}

/** By itself, for its keys to compose nothing of the list. */
@Composable
private fun OpenMenu(cursor: ChannelListCursor, lists: ChannelLists, level: RenderLevel, heightScale: Float, modifier: Modifier) {
    cursor.menu?.let { OrganizeMenuPanel(it, cursor.ranked, lists, level, heightScale, modifier) }
}

@Composable
private fun OpenHiddenItems(cursor: ChannelListCursor, write: (OrganizeGesture<Channel>) -> Unit, level: RenderLevel, heightScale: Float, modifier: Modifier) {
    cursor.hiddenItems?.let { HiddenItemsPanel(it, level, heightScale, onAnswer = { yes -> cursor.answerHidden(yes)?.let(write) }, modifier) }
}

/** Tells what the remote reaches: the system's focus does not move, and what it holds would be read as a whole. */
@Composable
private fun Announcer(cursor: ChannelListCursor, lists: ChannelLists, reads: RowReads, programmes: State<ReadProgrammes?>, reminders: ScreenReminders, now: State<Instant>, providers: Map<String, String>) {
    val ranked = cursor.ranked
    val menu = cursor.menu
    val hidden = cursor.hiddenItems
    val selecting = cursor.selecting
    val panel = cursor.selectionPanel
    val line = cursor.inPlaylist
    val missing = line?.takeIf { it.isMissing }?.spokenMissing(lists.showsNumbers)
    val provider = cursor.position?.let { lists.playlistOf(ranked.groups[it.group].key) }?.let { its -> cursor.channel?.let { its.providerOf(it, providers) } }
    val text = when {
        panel != null -> cursor.ticked?.let { selectionSpoken(panel.selected, it, ranked, lists) }.orEmpty()
        selecting?.isNew == true -> stringResource(Res.string.selection_entered)
        selecting != null -> listOfNotNull(
            when (cursor.focus) {
                ChannelListFocus.CHANNELS -> missing ?: cursor.channel?.let { lists.channels[it] }?.numberedAs(line)?.shownTitle(lists.showsNumbers, " ")
                else -> columnSpoken(cursor)
            },
            tickSpokenAt(cursor),
        ).joinToString(", ")
        menu != null -> menu.spoken(menu.selected, ranked, lists)
        hidden != null -> hidden.spoken()
        cursor.isAllHidden -> helpWithArrows(Res.string.list_help_all_hidden)
        else -> when (cursor.focus) {
            ChannelListFocus.CHANNELS -> cursor.channel?.let { lists.channels[it] }?.let { channel ->
                cursor.move?.let { stringResource(Res.string.list_moving_at, channel.name, it.to + 1, it.count) } ?: listOfNotNull(channel.numberedAs(line).shownTitle(lists.showsNumbers, " "), provider, reads.last?.takeIf { it.first == cursor.channel }?.second?.let { spokenOnAir(it) }).joinToString(", ")
            } ?: line?.takeIf { it.isMissing }?.let { gone -> cursor.move?.let { stringResource(Res.string.list_moving_at, gone.shownName(), it.to + 1, it.count) } ?: listOfNotNull(missing, provider).joinToString(", ") }
            ChannelListFocus.PROGRAMMES -> {
                val selected by remember(cursor, programmes) {
                    derivedStateOf { programmes.value?.takeIf { it.channel == cursor.channel }?.shown(cursor.state, now.value, size = 1)?.lines?.firstOrNull() }
                }
                selected?.let { line ->
                    val title = line.programme.title ?: stringResource(Res.string.list_no_title)
                    listOfNotNull("${LocalFormats.current.time(line.programme.start)} $title", cursor.channel?.let { spokenKind(line.kind, reminders.stateOf(it, line.programme.start)) }).joinToString(", ")
                }
            }
            else -> columnSpoken(cursor, cursor.move)
        }
    }
    if (text != null) Spacer(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = text })
}

/** What a channel shows, until when, and what follows, as its card says it; null without a guide. */
@Composable
private fun spokenOnAir(onAir: OnAir): String? {
    val noTitle = stringResource(Res.string.list_no_title)
    return listOfNotNull(
        onAir.current?.let { it.title ?: noTitle },
        onAir.current?.stop?.let { stringResource(Res.string.list_until, LocalFormats.current.time(it)) },
        onAir.next.firstOrNull()?.let { stringResource(Res.string.list_then_title, it.title ?: noTitle) },
    ).joinToString(", ").ifEmpty { null }
}

@Composable
private fun Help(cursor: ChannelListCursor, modifier: Modifier) = Note(
    helpWithArrows(
        when {
            cursor.menu?.isOfHiding == true -> Res.string.menu_hide_help
            cursor.menu != null || cursor.selectionPanel != null -> Res.string.menu_help
            cursor.selecting != null -> Res.string.selection_help
            cursor.hiddenItems != null -> checkNotNull(cursor.hiddenItems).help()
            cursor.isAllHidden -> Res.string.list_help_all_hidden
            cursor.isMovingTicked -> Res.string.list_help_moving_ticked
            cursor.isMoving -> if (cursor.focus == ChannelListFocus.GROUPS) Res.string.list_help_moving_group else Res.string.list_help_moving
            cursor.focus == ChannelListFocus.GROUPS && cursor.channel == null -> if (cursor.isOnPlaylist) Res.string.list_help_playlist_empty else Res.string.list_help_group_empty
            cursor.isOnNewPlaylist -> Res.string.list_help_new_playlist
            cursor.isOnCountry -> Res.string.list_help_countries
            cursor.focus == ChannelListFocus.GROUPS && cursor.openCountry != null -> Res.string.list_help_themes
            cursor.focus == ChannelListFocus.CHANNELS && cursor.inPlaylist?.isMissing == true -> Res.string.list_help_missing
            else -> cursor.focus.help()
        },
    ),
    modifier,
    helpText(),
)

private fun ChannelListFocus.help() = when (this) {
    ChannelListFocus.GROUPS, ChannelListFocus.COUNTRIES -> Res.string.list_help_groups
    ChannelListFocus.NEW_PLAYLIST -> Res.string.list_help_new_playlist
    ChannelListFocus.CHANNELS -> Res.string.list_help_channels
    ChannelListFocus.PROGRAMMES -> Res.string.list_help_programmes
}

@Composable
private fun Note(text: String, modifier: Modifier = Modifier, style: TextStyle = cadranText(10.sp)) =
    Text(text, modifier, color = CadranColors.TextSecondary, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)

/** Whether what the remote is on is ticked; null for what is never ticked: the favourites, the channels watched last, a playlist, and a channel that is gone. */
@Composable
private fun tickSpokenAt(cursor: ChannelListCursor): String? {
    val ticked = cursor.ticked ?: return null
    val at = cursor.position ?: return null
    val group = cursor.ranked.groups[at.group]
    val tick = when {
        cursor.focus == ChannelListFocus.CHANNELS -> cursor.channel?.takeIf { it !in group.missing }?.let { if (it in ticked.channels) Tick.ALL else Tick.NONE }
        cursor.isOnCountry -> group.country?.let { country ->
            if (country in ticked.countries) Tick.ALL else Tick.of(cursor.ranked.groups.count { it.country == country && it.key in ticked.groups })
        }
        group.isComposed || group.playlist -> null
        else -> if (group.key in ticked.groups) Tick.ALL else Tick.NONE
    }
    return tick?.let { tickSpoken(it) }
}

/** The channel that plays is over the programmes. */
internal val LIST_INSET = LiveInset(top = ListGeometry.WINDOW_TOP, end = ListGeometry.END, width = ListGeometry.PROGRAMMES_WIDTH)
private val NOTICE_SHOWN_FOR = 4.seconds

/** Long enough to read what was hidden, then to find Back, or two sentences. */
private val LONG_SHOWN_FOR = 8.seconds

internal const val NOTICE_IN_HELP_TAG = "notice-in-help"
internal const val CHANNEL_LIST_TAG = "channel-list"
internal const val LIST_GROUPS_TAG = "channel-list-groups"

/** On what the remote acts on. */
internal const val LIST_CURSOR_TAG = "channel-list-cursor"

/** The window with nothing in it: the channel under the remote, read as its row reads it. */
@Composable
private fun EmptyWindow(inset: LiveInset, cursor: ChannelListCursor, context: RowContext, hasRemote: Boolean) {
    val channel = cursor.channel
    val line = cursor.inPlaylist
    // There may be nothing to watch under the remote: the group is empty, or the channel of a playlist is gone. Or OK does something else.
    val canWatch = hasRemote && cursor.playsOnOk && channel != null && line?.isMissing != true
    val details = channel?.let { context.lists.channels[it] }?.numberedAs(line)
    val onAir = channel?.let { context.reads.onAir(it, context.language).value?.current?.title }
    val logo = channel?.let { context.reads.logoUrl(it, context.logos).value }
    InsetPlaceholder(inset, details, onAir, logo, context.loader, context.level, context.lists.showsNumbers, canWatch)
}
