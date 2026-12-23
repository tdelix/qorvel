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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.db.HiddenItem
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelNumbers
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.NumberedChannel
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.batch_both_hidden
import io.github.zimbrel.qorvel.resources.batch_channels_hidden
import io.github.zimbrel.qorvel.resources.batch_favourites_added
import io.github.zimbrel.qorvel.resources.batch_favourites_removed
import io.github.zimbrel.qorvel.resources.batch_group_joined
import io.github.zimbrel.qorvel.resources.batch_group_left
import io.github.zimbrel.qorvel.resources.batch_group_made
import io.github.zimbrel.qorvel.resources.batch_groups_hidden
import io.github.zimbrel.qorvel.resources.channels_skipped
import io.github.zimbrel.qorvel.resources.selection_channels
import io.github.zimbrel.qorvel.resources.selection_groups
import io.github.zimbrel.qorvel.resources.hidden_items_help
import io.github.zimbrel.qorvel.resources.list_help_all_hidden
import io.github.zimbrel.qorvel.resources.list_help_channels
import io.github.zimbrel.qorvel.resources.list_help_countries
import io.github.zimbrel.qorvel.resources.list_help_countries_settings
import io.github.zimbrel.qorvel.resources.list_help_group_empty
import io.github.zimbrel.qorvel.resources.list_help_groups
import io.github.zimbrel.qorvel.resources.list_help_groups_settings
import io.github.zimbrel.qorvel.resources.list_help_moving
import io.github.zimbrel.qorvel.resources.list_help_moving_ticked
import io.github.zimbrel.qorvel.resources.list_help_moving_group
import io.github.zimbrel.qorvel.resources.list_help_profile
import io.github.zimbrel.qorvel.resources.list_help_programmes
import io.github.zimbrel.qorvel.resources.list_help_ranking
import io.github.zimbrel.qorvel.resources.list_help_ranking_settings
import io.github.zimbrel.qorvel.resources.list_help_search
import io.github.zimbrel.qorvel.resources.list_help_settings
import io.github.zimbrel.qorvel.resources.list_help_themes
import io.github.zimbrel.qorvel.resources.list_moving_at
import io.github.zimbrel.qorvel.resources.list_no_title
import io.github.zimbrel.qorvel.resources.menu_help
import io.github.zimbrel.qorvel.resources.organize_channel_hidden
import io.github.zimbrel.qorvel.resources.organize_country_hidden
import io.github.zimbrel.qorvel.resources.organize_failed
import io.github.zimbrel.qorvel.resources.organize_favourite_added
import io.github.zimbrel.qorvel.resources.organize_favourite_removed
import io.github.zimbrel.qorvel.resources.organize_gone_deleted
import io.github.zimbrel.qorvel.resources.organize_group_deleted
import io.github.zimbrel.qorvel.resources.organize_group_hidden
import io.github.zimbrel.qorvel.resources.organize_group_joined
import io.github.zimbrel.qorvel.resources.organize_group_left
import io.github.zimbrel.qorvel.resources.organize_group_made
import io.github.zimbrel.qorvel.resources.organize_logo_changed
import io.github.zimbrel.qorvel.resources.organize_moved
import io.github.zimbrel.qorvel.resources.organize_shown_again
import io.github.zimbrel.qorvel.resources.organize_theme_hidden
import io.github.zimbrel.qorvel.resources.organize_undo
import io.github.zimbrel.qorvel.resources.organize_undone
import io.github.zimbrel.qorvel.resources.organize_wrong_time
import io.github.zimbrel.qorvel.resources.profile_in_use
import io.github.zimbrel.qorvel.resources.selection_entered
import io.github.zimbrel.qorvel.resources.selection_help
import io.github.zimbrel.qorvel.tv.live.InsetPlaceholder
import io.github.zimbrel.qorvel.tv.live.LiveInset
import io.github.zimbrel.qorvel.tv.live.backgroundAround
import io.github.zimbrel.qorvel.tv.live.nameOf
import io.github.zimbrel.qorvel.tv.live.numberPlace
import io.github.zimbrel.qorvel.tv.live.rememberNumberTyping
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.organize.AskDialog
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.Given
import io.github.zimbrel.qorvel.tv.organize.HiddenItemsPanel
import io.github.zimbrel.qorvel.tv.organize.ListOrganizer
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.organize.OrganizeMenuPanel
import io.github.zimbrel.qorvel.tv.organize.LeaveSelectionDialog
import io.github.zimbrel.qorvel.tv.organize.SelectionActionsPanel
import io.github.zimbrel.qorvel.tv.organize.SelectionBar
import io.github.zimbrel.qorvel.tv.organize.selectionLabel
import io.github.zimbrel.qorvel.tv.organize.Unlocked
import io.github.zimbrel.qorvel.tv.organize.hidden
import io.github.zimbrel.qorvel.tv.organize.label
import io.github.zimbrel.qorvel.tv.organize.spoken
import io.github.zimbrel.qorvel.tv.organize.title
import io.github.zimbrel.qorvel.tv.profiles.PinDialog
import io.github.zimbrel.qorvel.tv.reminders.ReminderSource
import io.github.zimbrel.qorvel.tv.reminders.ScreenReminders
import io.github.zimbrel.qorvel.tv.reminders.rememberReminders
import io.github.zimbrel.qorvel.tv.remote.RemoteBack
import io.github.zimbrel.qorvel.tv.remote.rememberGestureDetector
import io.github.zimbrel.qorvel.tv.remote.remoteKeys
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.rememberNow
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.CadranRadius
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.PluralStringResource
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
)

/**
 * The list of the channels on the whole screen: the groups, every channel under the one before, the programmes of the selected one.
 * The remote goes through [ChannelListCursor], from [initial]. [lists] may be replaced while it is open.
 *
 * Written for a slow device and tens of thousands of channels: the remote has one focus, that of the whole screen, and moves
 * a cursor; a key composes again the lines it changes, the time that passes none; what a row reads waits for the remote to rest.
 *
 * @param onPlay OK on a channel, in the group with that key, for the window to show it.
 * @param onClose Back was pressed on the list, as it was then.
 * @param skipped the channels the import that just ended left out.
 * @param onRanking another ranking was chosen.
 * @param inset where the channel that plays on under it has its picture: nothing is painted there, nor under it.
 * @param onReplay OK on a programme of the past that can be seen again, on a channel of the group with that key.
 * @param profile the name of the one in use, shown above the list for [onProfiles] to be reached from there; null where it cannot be changed.
 * @param onGuide the guide was asked for, the list being there; [onSearch] is for the search, which has its line above the groups.
 * @param onSettings the same for the settings, which have theirs under the groups; null where there are none.
 * @param shown what the window shows, null when nothing plays in it: OK on that again is [onFullScreen].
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
    onRanking: (ChannelRanking) -> Unit = {},
    onReplay: (Channel, group: String?, programme: ListedProgramme) -> Unit = { _, _, _ -> },
    inset: LiveInset? = null,
    onGuide: (ChannelListState<Channel>) -> Unit = {},
    onSearch: (ChannelListState<Channel>) -> Unit = {},
    profile: String? = null,
    onProfiles: () -> Unit = {},
    onSettings: ((ChannelListState<Channel>) -> Unit)? = null,
    shown: InsetShows<Channel>? = null,
    onFullScreen: () -> Unit = {},
    isWindowEmpty: Boolean = false,
) {
    val shownLists = rememberUpdatedState(lists)
    val hidden = source.organizer.hidden.collectAsState(emptyList())
    val cursor = remember(hidden) { ChannelListCursor(initial, shownLists, hidden, source.organizer.actions, hasProfile = profile != null, hasSettings = onSettings != null) }
    val reads = remember(source) { RowReads(source.onAir, source.logoUrl) }
    LaunchedEffect(reads) { reads.run() }
    val language = LocalConfiguration.current.locales[0].toLanguageTag()
    val now = rememberNow(source.clock)
    val notice = remember { ListNotice() }
    val reminders = rememberReminders(source.reminders, language, notice, now)
    val programmes = rememberProgrammes(cursor, reads, source, shownLists, reminders, language)
    val gestures = rememberCoroutineScope()

    val currentOnPlay by rememberUpdatedState(onPlay)
    val currentOnClose by rememberUpdatedState(onClose)
    val currentOnRanking by rememberUpdatedState(onRanking)
    val currentOnReplay by rememberUpdatedState(onReplay)
    val currentOnGuide by rememberUpdatedState(onGuide)
    val currentOnSearch by rememberUpdatedState(onSearch)
    val currentOnProfiles by rememberUpdatedState(onProfiles)
    val currentOnSettings by rememberUpdatedState(onSettings)
    val currentShown by rememberUpdatedState(shown)
    val currentOnFullScreen by rememberUpdatedState(onFullScreen)
    var asked by remember { mutableStateOf<OrganizeGesture.Asking<Channel>?>(null) }
    // The gesture that waits for the PIN; once given, it holds for the hidden items as long as they and the app are there.
    var locked by remember { mutableStateOf<OrganizeGesture<Channel>?>(null) }
    var pass by remember { mutableStateOf<PinPass?>(null) }
    LaunchedEffect(cursor) { snapshotFlow { cursor.hiddenItems == null }.collect { if (it) pass = null } }
    // Nor is a PIN left in its field, for whoever comes back to the app to press OK.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        pass = null
        locked = null
    }
    val write = { gesture: OrganizeGesture<Channel>, given: PinPass? ->
        // Asked for here: a screen left at once would never start it.
        val end = source.organizer.write(given?.let { Unlocked(gesture, it) } ?: gesture)
        // Named now: it may be gone from the list by then.
        val done = gesture.confirmation(shownLists.value, cursor.ranked, hidden.value)
        gestures.launch {
            val ended = end.await()
            if (ended == GestureEnd.Locked) {
                cursor.onNotWritten(gesture)
                locked = gesture
                return@launch
            }
            val failure = ended.failure()
            if (failure == null) cursor.onWritten(gesture) else cursor.onNotWritten(gesture)
            if (ended is GestureEnd.GroupMade && (gesture as? Given)?.gesture == OrganizeGesture.NewGroup<Channel>(null)) cursor.onGroupMade(ended.group)
            // A key pressed meanwhile took the offer away.
            (failure ?: done)?.let { notice.show(it, offersUndo = cursor.offersUndoOf(gesture)) }
        }
    }
    val press = { key: ChannelListKey ->
        val ranking = cursor.ranking
        val at = source.clock.now()
        reads.onMove()
        notice.hide()
        val step = cursor.press(key, at.toEpochMilliseconds(), currentShown) { channel -> programmes.value?.takeIf { it.channel == channel }?.at(at) }
        if (cursor.ranking != ranking) currentOnRanking(cursor.ranking)
        step.gesture?.let { if (it is OrganizeGesture.Asking) asked = it else write(it, pass) }
        when (val outcome = step.outcome) {
            is ChannelListOutcome.Play -> if (outcome.fullScreen) currentOnFullScreen() else currentOnPlay(outcome.channel, cursor.state.group)
            ChannelListOutcome.Close -> currentOnClose(cursor.state)
            ChannelListOutcome.Search -> currentOnSearch(cursor.state)
            ChannelListOutcome.Profiles -> currentOnProfiles()
            ChannelListOutcome.Settings -> currentOnSettings?.invoke(cursor.state)
            is ChannelListOutcome.Replay -> if (outcome.fullScreen) currentOnFullScreen() else programmes.value?.takeIf { it.channel == outcome.channel }?.of(outcome.programme)
                ?.let { currentOnReplay(outcome.channel, cursor.state.group, it) }
            is ChannelListOutcome.Remind -> programmes.value?.takeIf { it.channel == outcome.channel }?.of(outcome.programme)
                ?.let { reminders.toggle(outcome.channel, it) }
            null -> Unit
        }
    }
    // The channel under the remote stands for the one playing: its source and its group come first.
    fun find(number: Int): NumberedChannel? {
        val ranked = cursor.ranked
        return ChannelNumbers.find(number, ranked.effective, shownLists.value.channels, cursor.channel, cursor.position?.let { ranked.groups[it.group].key })
    }
    val typing = rememberNumberTyping { number ->
        val found = find(number)
        // The window plays on: only the remote moves.
        found?.let { cursor.goTo(it.channel, it.group) }
        found != null
    }
    val detector = rememberGestureDetector(onPress = typing::onPress) { action, keyCode ->
        if (action == RemoteAction.NUMBER_ENTRY && !cursor.takesNumbers) return@rememberGestureDetector
        if (typing.take(action, keyCode)) {
            notice.hide()
            return@rememberGestureDetector
        }
        when {
            // Out of the list, what is ticked would be lost without a word.
            action in LEAVING && cursor.selecting != null -> Unit
            action == RemoteAction.GUIDE -> currentOnGuide(cursor.state)
            action == RemoteAction.SEARCH -> currentOnSearch(cursor.state)
            action == RemoteAction.SWITCH_PROFILE -> if (profile != null) currentOnProfiles()
            else -> KEYS[action]?.let(press)
        }
    }
    RemoteBack(RemoteContext.LIVE_CHANNELS, detector)
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }

    val level by source.renderLevel.collectAsState(RenderLevel.STANDARD)
    // Those of the former level are closed.
    val loader by produceState<LogoLoader?>(null, source, level) { value = source.logos() }
    val logos = remember(lists) { RowReads.Logos() }

    Box(
        modifier
            .fillMaxSize()
            .backgroundAround(inset.takeUnless { isWindowEmpty })
            .testTag(CHANNEL_LIST_TAG)
            .remoteKeys(RemoteContext.LIVE_CHANNELS, detector)
            .onKeyEvent { event -> event.moves()?.let { typing.drop(); press(it); true } == true }
            .focusRequester(focus)
            .focusable(),
    ) {
        WithBoundedText { scale ->
            val context = remember(lists, reads, logos, loader, language, now, level, scale) {
                RowContext(lists, reads, logos, loader, language, now, level, scale, onPlay = { channel, group ->
                    if (playOf(channel, currentShown).fullScreen) currentOnFullScreen() else currentOnPlay(channel, group)
                })
            }
            Brand(Modifier.padding(start = 32.dp, top = 22.dp))
            if (inset != null && isWindowEmpty) EmptyWindow(inset, cursor.channel, context)
            if (profile != null) ProfileInUse(cursor, profile, level, Modifier.padding(start = 175.dp, top = 20.dp))
            // Clear of the bar of what is ticked.
            val bottom = if (cursor.isSelecting) SELECTION_BOTTOM else COLUMN_BOTTOM
            GroupsColumn(cursor, level, scale, Modifier.padding(start = 15.dp, top = COLUMN_TOP, bottom = bottom).width(150.dp))
            ChannelsColumn(cursor, context, Modifier.padding(start = 175.dp, top = COLUMN_TOP, bottom = bottom).width(360.dp))
            ProgrammesColumn(
                cursor, programmes, reminders, context,
                Modifier.align(Alignment.TopEnd).padding(top = inset?.let { it.bottom + INSET_GAP } ?: COLUMN_TOP, end = 20.dp, bottom = bottom).width(360.dp),
            )
            Row(
                Modifier.align(Alignment.BottomStart).padding(start = 175.dp, end = 20.dp, bottom = 6.dp).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Help(cursor, Modifier.weight(1f))
                if (skipped > 0) Note(pluralStringResource(Res.plurals.channels_skipped, skipped, LocalFormats.current.number(skipped)))
            }
            Announcer(cursor, lists, programmes, reminders, now, profile.orEmpty())
            OpenMenu(cursor, lists, level, scale, Modifier.padding(start = 300.dp, top = COLUMN_TOP, bottom = COLUMN_BOTTOM).width(320.dp))
            Selecting(cursor, level, scale)
            // Clear of the notice, which says what OK did.
            OpenHiddenItems(cursor, level, scale, Modifier.padding(start = 230.dp, top = COLUMN_TOP, bottom = 84.dp).width(440.dp))
            asked?.let { gesture ->
                AskDialog(
                    gesture, cursor.ranked, lists, source.organizer.corrections, onSave = { asked = null; write(Given(gesture, it), null) },
                    // What was ticked comes back.
                    onCancel = { asked = null; cursor.onNotWritten(gesture) },
                )
            }
            locked?.let { gesture ->
                PinDialog(
                    source.organizer.pin,
                    onRight = {
                        // The app may be left while it is looked at.
                        if (locked === gesture) {
                            locked = null
                            if (cursor.hiddenItems != null) pass = it
                            cursor.onAskedAgain(gesture)
                            write(gesture, it)
                        }
                    },
                    onCancel = { locked = null },
                )
            }
            typing.Shown({ typed -> find(typed.value)?.let { lists.channels.nameOf(it) } }, Modifier.align(Alignment.TopEnd).numberPlace(inset))
            // Above the bar of what is ticked.
            notice.Content(cursor::dropUndo, Modifier.align(Alignment.BottomCenter).padding(horizontal = 28.dp).padding(bottom = if (cursor.isSelecting) SELECTION_BOTTOM else 36.dp))
        }
    }
}

/** What leads out of the list without going through its keys. */
private val LEAVING = setOf(RemoteAction.GUIDE, RemoteAction.SEARCH, RemoteAction.SWITCH_PROFILE)

/** The bar of what is ticked, the panel of the actions and the question before giving them up; each by itself, for its keys to compose nothing of the list. */
@Composable
private fun Selecting(cursor: ChannelListCursor, level: RenderLevel, heightScale: Float) {
    val count = cursor.tickedCount ?: return
    cursor.selectionPanel?.let { SelectionActionsPanel(it, count, cursor.ranked, level, heightScale, Modifier.padding(start = 300.dp, top = COLUMN_TOP, bottom = SELECTION_BOTTOM).width(320.dp)) }
    Box(Modifier.fillMaxSize()) {
        SelectionBar(count, cursor.batchActions.orEmpty(), Modifier.align(Alignment.BottomCenter).padding(horizontal = 28.dp).padding(bottom = 36.dp))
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
    RemoteAction.CLOSE_CHANNEL_LIST to ChannelListKey.BACK,
)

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

/** What to say of a gesture that changed nothing, null for one that was written. */
private fun GestureEnd.failure(): Said? = when (this) {
    GestureEnd.Done, is GestureEnd.GroupMade -> null
    GestureEnd.WrongTime -> Said(Res.string.organize_wrong_time)
    // The PIN is asked for instead.
    GestureEnd.Locked -> null
    GestureEnd.Failed -> Said(Res.string.organize_failed)
}

/** What to say of a gesture once it is written, null for nothing: the others are not confirmed. */
private fun OrganizeGesture<Channel>.confirmation(lists: ChannelLists, ranked: RankedList, hidden: List<HiddenItem>): Said? {
    fun of(text: StringResource, channel: Channel, group: String? = null) = lists.channels[channel]?.let { Said(text, listOfNotNull(group?.let(ranked::nameOf), it.name)) }
    return when (this) {
        is OrganizeGesture.AddFavourite -> of(Res.string.organize_favourite_added, channel)
        is OrganizeGesture.RemoveFavourite -> of(Res.string.organize_favourite_removed, channel)
        is OrganizeGesture.AddToGroup -> of(Res.string.organize_group_joined, channel, group)
        is OrganizeGesture.RemoveFromGroup -> of(Res.string.organize_group_left, channel, group)
        is OrganizeGesture.DeleteGroup -> ranked.nameOf(group)?.let { Said(Res.string.organize_group_deleted, listOf(it)) }
        is Given -> when (val asked = gesture) {
            is OrganizeGesture.NewGroup -> text?.let { Said(Res.string.organize_group_made, listOf(it)) }
            is OrganizeGesture.NewGroupOf -> text?.let { counted(Res.plurals.batch_group_made, asked.channels.size, it) }
            // The image comes later, or not at all.
            is OrganizeGesture.ChangeLogo -> of(Res.string.organize_logo_changed, asked.channel)
            // The list shows the new name.
            is OrganizeGesture.RenameChannel, is OrganizeGesture.RenameGroup -> null
        }
        is OrganizeGesture.HideChannel -> of(Res.string.organize_channel_hidden, channel)
        is OrganizeGesture.HideGroup, is OrganizeGesture.HideCountry, is OrganizeGesture.HideTheme -> (hidden() as? OrderContainer)?.let {
            // A country hidden as the group it is in one ranking leaves the others too.
            Said(if (it is Country) Res.string.organize_country_hidden else if (it is Theme) Res.string.organize_theme_hidden else Res.string.organize_group_hidden) {
                listOf(fullTitle(it, name = null))
            }
        }
        is OrganizeGesture.Show -> hidden.firstOrNull { it.item == item }?.let {
            Said(if (it.isGone) Res.string.organize_gone_deleted else Res.string.organize_shown_again) { listOf(it.title()) }
        }
        is OrganizeGesture.HideAll -> Said {
            val formats = LocalFormats.current
            val (channels, groups) = channels.size to this.groups.size
            when {
                groups == 0 -> pluralStringResource(Res.plurals.batch_channels_hidden, channels, formats.number(channels))
                channels == 0 -> pluralStringResource(Res.plurals.batch_groups_hidden, groups, formats.number(groups))
                else -> stringResource(
                    Res.string.batch_both_hidden,
                    pluralStringResource(Res.plurals.selection_channels, channels, formats.number(channels)),
                    pluralStringResource(Res.plurals.selection_groups, groups, formats.number(groups)),
                )
            }
        }
        // Those that were not, as they were asked for.
        is OrganizeGesture.AddFavourites -> counted(Res.plurals.batch_favourites_added, channels.size)
        is OrganizeGesture.RemoveFavourites -> counted(Res.plurals.batch_favourites_removed, channels.size)
        is OrganizeGesture.AddAllToGroup -> ranked.groups.firstOrNull { it.key == group }?.let { personal ->
            counted(Res.plurals.batch_group_joined, channels.count { it !in personal.channels }, ranked.nameOf(group).orEmpty())
        }
        is OrganizeGesture.RemoveAllFromGroup -> counted(Res.plurals.batch_group_left, channels.size, ranked.nameOf(group).orEmpty())
        is OrganizeGesture.Move -> Said(Res.string.organize_moved)
        is OrganizeGesture.Undo -> Said(Res.string.organize_undone)
        else -> null
    }
}

/** What is said, in the language of the screen. One said again is another one: it stays as long. */
internal class Said(val said: @Composable () -> String) {
    /** [text], about what [names] names, if anything. */
    constructor(text: StringResource, names: List<String>) : this({ stringResource(text, *names.toTypedArray()) })

    constructor(text: StringResource, names: @Composable () -> List<String> = { emptyList() }) : this({ stringResource(text, *names().toTypedArray()) })
}

/** [count] channels, then what [names] names. */
private fun counted(text: PluralStringResource, count: Int, vararg names: String) = Said { pluralStringResource(text, count, LocalFormats.current.number(count), *names) }

/** Says for a while what a key led to, when the screen does not show it, and that Back takes it back when it does. */
@Stable
internal class ListNotice {
    private var said by mutableStateOf<Said?>(null)
    private var offersUndo by mutableStateOf(false)
    private var isLong = false

    /** @param isLong it says more than what was done: it stays as long as one that [offersUndo]. */
    fun show(what: Said, offersUndo: Boolean = false, isLong: Boolean = offersUndo) {
        said = what
        this.offersUndo = offersUndo
        this.isLong = isLong
    }

    fun hide() {
        said = null
    }

    /** @param onGone it went by itself: the offer goes with it. */
    @Composable
    fun Content(onGone: () -> Unit, modifier: Modifier) {
        val shown = said ?: return
        LaunchedEffect(shown) {
            delay(if (isLong) LONG_SHOWN_FOR else NOTICE_SHOWN_FOR)
            hide()
            if (offersUndo) onGone()
        }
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
                color = CadranColors.Text, style = style, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (offersUndo) Text(stringResource(Res.string.organize_undo), color = MaterialTheme.colorScheme.primary, style = style, maxLines = 1)
        }
    }
}

/** By itself, for its keys to compose nothing of the list. */
@Composable
private fun OpenMenu(cursor: ChannelListCursor, lists: ChannelLists, level: RenderLevel, heightScale: Float, modifier: Modifier) {
    cursor.menu?.let { OrganizeMenuPanel(it, cursor.ranked, lists, level, heightScale, modifier) }
}

@Composable
private fun OpenHiddenItems(cursor: ChannelListCursor, level: RenderLevel, heightScale: Float, modifier: Modifier) {
    cursor.hiddenItems?.let { HiddenItemsPanel(it, level, heightScale, modifier) }
}

/** Tells what the remote reaches: the system's focus does not move, and what it holds would be read as a whole. */
@Composable
private fun Announcer(cursor: ChannelListCursor, lists: ChannelLists, programmes: State<ReadProgrammes?>, reminders: ScreenReminders, now: State<Instant>, profile: String) {
    val ranked = cursor.ranked
    val menu = cursor.menu
    val hidden = cursor.hiddenItems
    val selecting = cursor.selecting
    val panel = cursor.selectionPanel
    val text = when {
        panel != null -> selectionLabel(panel.selected, ranked)
        selecting?.isNew == true -> stringResource(Res.string.selection_entered)
        selecting != null -> listOfNotNull(
            when (cursor.focus) {
                ChannelListFocus.CHANNELS -> cursor.channel?.let { lists.channels[it] }?.let { "${it.number} ${it.name}" }
                else -> columnSpoken(cursor)
            },
            tickSpokenAt(cursor),
        ).joinToString(", ")
        menu != null -> menu.label(menu.selected, ranked, lists)
        hidden != null -> hidden.spoken()
        cursor.focus == ChannelListFocus.PROFILE -> stringResource(Res.string.profile_in_use, profile)
        cursor.isAllHidden && cursor.focus !in OPENING -> stringResource(Res.string.list_help_all_hidden)
        else -> when (cursor.focus) {
            ChannelListFocus.CHANNELS -> cursor.channel?.let { lists.channels[it] }?.let { channel ->
                cursor.move?.let { stringResource(Res.string.list_moving_at, channel.name, it.to + 1, it.count) } ?: "${channel.number} ${channel.name}"
            }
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

@Composable
private fun Help(cursor: ChannelListCursor, modifier: Modifier) = Note(
    stringResource(
        when {
            cursor.selecting != null -> Res.string.selection_help
            cursor.menu != null -> Res.string.menu_help
            cursor.hiddenItems != null -> Res.string.hidden_items_help
            cursor.focus == ChannelListFocus.PROFILE -> Res.string.list_help_profile
            cursor.isAllHidden && cursor.focus !in OPENING -> Res.string.list_help_all_hidden
            cursor.isMovingTicked -> Res.string.list_help_moving_ticked
            cursor.isMoving -> if (cursor.focus == ChannelListFocus.GROUPS) Res.string.list_help_moving_group else Res.string.list_help_moving
            cursor.focus == ChannelListFocus.GROUPS && cursor.channel == null -> Res.string.list_help_group_empty
            cursor.isOnCountry -> if (cursor.hasSettings) Res.string.list_help_countries_settings else Res.string.list_help_countries
            cursor.focus == ChannelListFocus.GROUPS && cursor.openCountry != null -> Res.string.list_help_themes
            cursor.focus == ChannelListFocus.RANKING && cursor.hasSettings -> Res.string.list_help_ranking_settings
            cursor.focus == ChannelListFocus.GROUPS && cursor.hasSettings -> Res.string.list_help_groups_settings
            else -> cursor.focus.help()
        },
    ),
    modifier,
)

private fun ChannelListFocus.help() = when (this) {
    ChannelListFocus.SEARCH -> Res.string.list_help_search
    ChannelListFocus.PROFILE -> Res.string.list_help_profile
    ChannelListFocus.RANKING -> Res.string.list_help_ranking
    ChannelListFocus.SETTINGS -> Res.string.list_help_settings
    ChannelListFocus.GROUPS, ChannelListFocus.COUNTRIES -> Res.string.list_help_groups
    ChannelListFocus.CHANNELS -> Res.string.list_help_channels
    ChannelListFocus.PROGRAMMES -> Res.string.list_help_programmes
}

@Composable
private fun Note(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, color = CadranColors.TextSecondary, style = cadranText(10.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)

/** Whether what the remote is on is ticked; null for what is never ticked, the favourites and the channels watched last. */
@Composable
private fun tickSpokenAt(cursor: ChannelListCursor): String? {
    val ticked = cursor.ticked ?: return null
    val at = cursor.position ?: return null
    val group = cursor.ranked.groups[at.group]
    val tick = when {
        cursor.focus == ChannelListFocus.CHANNELS -> cursor.channel?.let { if (it in ticked.channels) Tick.ALL else Tick.NONE }
        cursor.isOnCountry -> group.country?.let { country ->
            if (country in ticked.countries) Tick.ALL else Tick.of(cursor.ranked.groups.count { it.country == country && it.key in ticked.groups })
        }
        group.isComposed -> null
        else -> if (group.key in ticked.groups) Tick.ALL else Tick.NONE
    }
    return tick?.let { tickSpoken(it) }
}

/** The profile whose list it is; OK on it leads to the others. */
@Composable
internal fun ProfileInUse(cursor: GroupsColumnState, name: String, level: RenderLevel, modifier: Modifier) {
    val isFocused = cursor.focus == ChannelListFocus.PROFILE
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(if (level == RenderLevel.LIGHT) 0.dp else CadranRadius.RowMin)
    val spoken = stringResource(Res.string.profile_in_use, name)
    Row(
        modifier
            .widthIn(max = 180.dp)
            .listCursor(if (isFocused) LineMark.FOCUSED else LineMark.NONE)
            .semantics { contentDescription = spoken }
            .then(if (isFocused) Modifier.background(CadranColors.SurfaceActive, shape) else Modifier)
            .border(if (isFocused) 1.5.dp else 0.5.dp, if (isFocused) accent else CadranColors.HairlineStrong, shape)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        Arrangement.spacedBy(7.dp),
        Alignment.CenterVertically,
    ) {
        val color = if (isFocused) accent else CadranColors.TagText
        Spacer(
            Modifier.size(12.dp).drawBehind {
                val stroke = Stroke(1.5.dp.toPx())
                drawCircle(color, size.width * 0.24f, Offset(center.x, size.height * 0.28f), style = stroke)
                drawArc(color, 180f, 180f, useCenter = false, Offset(size.width * 0.1f, size.height * 0.62f), Size(size.width * 0.8f, size.height * 0.7f), style = stroke)
            },
        )
        Text(name, color = color, style = cadranText(12.sp).copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The lines that lead elsewhere, also where nothing is left in the list. */
private val OPENING = setOf(ChannelListFocus.SEARCH, ChannelListFocus.SETTINGS)

private val COLUMN_TOP = 58.dp
private val COLUMN_BOTTOM = 26.dp

/** Over the bar of what is ticked. */
private val SELECTION_BOTTOM = 84.dp
private val INSET_GAP = 14.dp

/** The channel that plays is over the programmes. */
internal val LIST_INSET = LiveInset(top = 18.dp, end = 20.dp, width = 360.dp)
private val NOTICE_SHOWN_FOR = 4.seconds

/** Long enough to read what was hidden, then to find Back, or two sentences. */
private val LONG_SHOWN_FOR = 8.seconds

internal const val CHANNEL_LIST_TAG = "channel-list"

/** On what the remote acts on. */
internal const val LIST_CURSOR_TAG = "channel-list-cursor"

/** The window with nothing in it: the channel under the remote, read as its row reads it. */
@Composable
private fun EmptyWindow(inset: LiveInset, channel: Channel?, context: RowContext) {
    val details = channel?.let { context.lists.channels[it] }
    val onAir = channel?.let { context.reads.onAir(it, context.language).value?.current?.title }
    val logo = channel?.let { context.reads.logoUrl(it, context.logos).value }
    InsetPlaceholder(inset, details, onAir, logo, context.loader, context.level)
}
