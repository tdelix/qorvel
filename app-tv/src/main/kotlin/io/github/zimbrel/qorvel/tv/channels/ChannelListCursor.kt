package io.github.zimbrel.qorvel.tv.channels

import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.core.db.HiddenItem
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.PlaylistChannel
import io.github.zimbrel.qorvel.tv.organize.HiddenItems
import io.github.zimbrel.qorvel.tv.organize.MenuAction
import io.github.zimbrel.qorvel.tv.organize.MovePlace
import io.github.zimbrel.qorvel.tv.organize.OfferedUndo
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.organize.OrganizeMenu
import io.github.zimbrel.qorvel.tv.organize.OrganizeMode
import io.github.zimbrel.qorvel.tv.organize.OrganizeState
import io.github.zimbrel.qorvel.tv.organize.OrganizeStep
import io.github.zimbrel.qorvel.tv.organize.OrganizedList
import io.github.zimbrel.qorvel.tv.organize.BatchAction
import io.github.zimbrel.qorvel.tv.organize.Selection
import io.github.zimbrel.qorvel.tv.organize.SelectionCount
import io.github.zimbrel.qorvel.tv.organize.SelectionPanel
import io.github.zimbrel.qorvel.tv.organize.answerLeaving
import io.github.zimbrel.qorvel.tv.organize.Given
import io.github.zimbrel.qorvel.tv.organize.answer
import io.github.zimbrel.qorvel.tv.organize.batchActions
import io.github.zimbrel.qorvel.tv.organize.blockIn
import io.github.zimbrel.qorvel.tv.organize.selectionPanelIn
import io.github.zimbrel.qorvel.tv.organize.isAllHidden
import io.github.zimbrel.qorvel.tv.organize.menuIn
import io.github.zimbrel.qorvel.tv.organize.moveIn
import io.github.zimbrel.qorvel.tv.organize.on
import io.github.zimbrel.qorvel.tv.organize.onGroupMade
import io.github.zimbrel.qorvel.tv.organize.shown
import io.github.zimbrel.qorvel.tv.organize.stepOrganize
import io.github.zimbrel.qorvel.tv.player.libvlc.isBehindProxy
import kotlin.time.ComparableTimeMark
import kotlin.time.TimeSource

/**
 * Where the remote is in the list, for the screen to read: each property changes only when what it says does, so that a
 * key composes again nothing but the lines it leaves and reaches.
 *
 * @param lists the list on the screen, which may be replaced at any time: the cursor stays on its channel, or near its place.
 * @param hidden what the profile hid.
 * @param actions what the menus offer; what reads a channel is not offered while the device has a proxy.
 * @param engineOf what a line, given with its qualities, is read by.
 * @param alsoAt the other sources a channel is or may be of, null without any.
 */
@Stable
class ChannelListCursor(
    initial: ChannelListState<Channel>,
    private val lists: State<ChannelLists>,
    private val hidden: State<List<HiddenItem>>,
    private val actions: Set<MenuAction>,
    private val engineOf: (line: List<Channel>) -> EngineChoice = { EngineChoice.AUTOMATIC },
    private val alsoAt: (Channel) -> String? = { null },
) : GroupsColumnState {
    private var organizing: OrganizeState<Channel> by mutableStateOf(OrganizeState(initial))

    /** Where the list stood before the last key, if that one took something back. */
    private var undone: OrganizeState<Channel>? = null

    /** The last gesture that was not written, with how the list stood after it: asked for again, it leads there once more. */
    private var refused: Pair<OrganizeGesture<Channel>, OrganizeState<Channel>>? = null

    /** The last gesture on what was ticked, with what was ticked, until it is written: a failure gives it back. */
    private var inFlight: Pair<OrganizeGesture<Channel>, Selection<Channel>>? = null

    /** Whether the remote went nowhere since the list was opened. */
    private var isUntouched = initial.focus == ChannelListFocus.CHANNELS

    val state: ChannelListState<Channel> by derivedStateOf { organizing.list }

    override val focus: ChannelListFocus by derivedStateOf { state.focus }

    val ranking: ChannelRanking by derivedStateOf { state.ranking }

    /** The moves the list is still to be made again with, in the order they were asked for. */
    private var moves: List<AskedMove> by mutableStateOf(emptyList())

    /** The list as it is kept, or is about to be. */
    private val kept: RankedList by derivedStateOf {
        val ranked = lists.value.shown(state.ranking)
        val groups = moves.filter { it.isAwaitedBy(lists.value) }.fold(ranked.groups) { groups, move -> move.gesture.on(groups) }
        if (groups === ranked.groups) ranked else ranked.inOrderOf(groups)
    }

    /** The list as it shows: the channel being moved is where it would go. */
    override val ranked: RankedList by derivedStateOf {
        val groups = organizing.shown(kept.groups)
        if (groups === kept.groups) kept else kept.inOrderOf(groups)
    }

    /** The selected row, null when the list has no channel. */
    override val position: ChannelListPosition? by derivedStateOf { state.positionIn(ranked.groups) }

    /** The country whose themes show, that of the theme or of the channel under the remote; null at the level of the countries. */
    override val openCountry: Country? by derivedStateOf { ranked.openCountryAt(focus, position) }

    /** Never over a list without a group: nothing would be in it. */
    override val isOpen: Boolean by derivedStateOf { focus.isInTheColumn && position != null }

    /** Out of the choice of what is ticked: it is no group to tick, and the remote passes it there. */
    override val makesPlaylists: Boolean by derivedStateOf {
        MenuAction.NEW_PLAYLIST in actions && organizing.mode !is OrganizeMode.Selecting && organizing.mode !is OrganizeMode.MovingTicked && ranked.groups.isNotEmpty()
    }

    override val isOnCountry: Boolean by derivedStateOf { ranked.isOnCountryAt(focus, position) }

    /** The selected channel, null in a group that has none. */
    val channel: Channel? by derivedStateOf { position?.let { at -> at.channel?.let { ranked.groups[at.group].channels[it] } } }

    /** Whether the remote is on the line of [channel], with nothing over the list: the long OK opens its menu. */
    val isOnChannel: Boolean by derivedStateOf { focus == ChannelListFocus.CHANNELS && organizing.mode == OrganizeMode.Browsing && channel != null }

    /** Whether the remote is on a playlist, or in one. */
    val isOnPlaylist: Boolean by derivedStateOf { position?.let { ranked.groups[it.group].playlist } == true }

    /** What the playlist the remote is in says of the selected channel, null out of a playlist: its number is that of its place, even while it moves. */
    val inPlaylist: PlaylistChannel? by derivedStateOf {
        val at = position?.takeIf { ranked.groups[it.group].playlist } ?: return@derivedStateOf null
        lists.value.playlistOf(ranked.groups[at.group].key)?.lineAt(at.channel ?: return@derivedStateOf null, channel)
    }

    /** The column of the channels: the group of [position], the first one while the list has no channel; null without any group. */
    val lines: ChannelLines? by derivedStateOf {
        (position?.group ?: 0.takeIf { ranked.groups.isNotEmpty() })?.let { ranked.lines(it) }
    }

    /** The line of [position] in the column of the channels. */
    val line: Int? by derivedStateOf { position?.let { at -> lines?.indexOf(at) } }

    /** The menu over the list, null without one: the keys are its own. */
    val menu: OrganizeMenu<Channel>? by derivedStateOf { organizing.menuIn(content { null }) }

    /** Where the selected channel, or group in their column, would go while the keys move it rather than the remote; null the rest of the time. */
    val move: MovePlace? by derivedStateOf { organizing.moveIn(kept.groups) ?: organizing.blockIn(kept.groups)?.place }

    override val isMoving: Boolean by derivedStateOf { move != null }

    /** What is ticked moves together. */
    val isMovingTicked: Boolean by derivedStateOf { organizing.mode is OrganizeMode.MovingTicked }

    /** The hidden items over the list, null when they are not asked for: the keys are their own. */
    val hiddenItems: HiddenItems? by derivedStateOf {
        (organizing.mode as? OrganizeMode.HiddenItems)?.shown(hidden.value)
    }

    /** The mode where OK ticks, null outside it: the keys stay in the columns of the groups and of the channels. */
    val selecting: OrganizeMode.Selecting? by derivedStateOf { organizing.mode as? OrganizeMode.Selecting }

    /** Whether OK ticks: the screen makes room for what is ticked. */
    val isSelecting: Boolean by derivedStateOf { selecting != null }

    /**
     * What is ticked, null outside the mode and the move of what is ticked, whose block shows its ticks: each line reads its own tick from it, the
     * same set as long as nothing is ticked.
     */
    override val ticked: Selection<Channel>? by derivedStateOf {
        organizing.ticked.takeIf { organizing.mode is OrganizeMode.Selecting || organizing.mode is OrganizeMode.MovingTicked }
    }

    /** What is ticked while OK ticks, null the rest of the time. */
    private val tickedInMode: Selection<Channel>? by derivedStateOf { organizing.ticked.takeIf { organizing.mode is OrganizeMode.Selecting } }

    /** How much of it is in the list shown. */
    val tickedCount: SelectionCount? by derivedStateOf { tickedInMode?.presentIn(kept.groups) { it in lists.value.channels } }

    /** The panel of the actions over the list, null without one: the keys are its own. */
    val selectionPanel: SelectionPanel? by derivedStateOf { organizing.selectionPanelIn(content { null }) }

    /** The last actions worked out, with what they were worked out from: a key that changes none of it reads them again. */
    private var offered: Offered? = null

    /** What can be done to what is ticked, where the remote is; null outside the mode. */
    val batchActions: List<BatchAction>? by derivedStateOf {
        val ticked = tickedInMode ?: return@derivedStateOf null
        val groups = kept.groups
        val shown = lists.value
        val here = position?.group?.let { groups.getOrNull(it) }
        val last = offered
        if (last != null && last.ticked === ticked && last.groups === groups && last.here == here?.key && last.lists === shown) return@derivedStateOf last.actions
        batchActions(ticked, groups, here) { it in shown.channels }.also { offered = Offered(ticked, groups, here?.key, shown, it) }
    }

    /** Whether the list can be left with nothing to lose: nothing is over it, moved or ticked, and Back would take nothing back. */
    val closesAtOnce: Boolean get() = organizing.mode == OrganizeMode.Browsing && organizing.undo == null

    /** Whether a number typed leads somewhere: the list has a channel, and the keys are its own or tick in it. */
    val takesNumbers: Boolean by derivedStateOf {
        val mode = organizing.mode
        val free = mode == OrganizeMode.Browsing || (mode is OrganizeMode.Selecting && mode.panel == null && !mode.isLeaving)
        free && lists.value.channels.isNotEmpty()
    }

    /** Whether OK plays the channel the remote is on: the remote is on it, and nothing is over the list, moved or ticked. */
    val playsOnOk: Boolean by derivedStateOf { organizing.mode == OrganizeMode.Browsing && focus == ChannelListFocus.CHANNELS }

    /** Whether nothing is left to show but the hidden items, which the menu key opens. */
    val isAllHidden: Boolean by derivedStateOf { organizing.isAllHidden(content { null }) }

    /**
     * Takes a key as [stepOrganize] does, [shown] being what the window shows, and says what it leads to. [lastPlaylist] is the playlist watched
     * last: the column of the groups opens on it for a remote that went nowhere yet.
     */
    fun press(key: ChannelListKey, now: Long, shown: InsetShows<Channel>?, isHeld: Boolean = false, lastPlaylist: String? = null, programmesOf: (Channel) -> ChannelProgrammes?): OrganizeStep<Channel> =
        stepOrganize(content(shown, programmesOf), organizing, key, now, isHeld).also { step ->
            val gesture = step.gesture
            undone = organizing.takeIf { gesture is OrganizeGesture.Undo }
            if (gesture is OrganizeGesture.Batch) inFlight = gesture to organizing.ticked
            val opensOn = lastPlaylist?.takeIf { isUntouched && !isOnPlaylist && step.state.list.focus.isInTheColumn }
            organizing = step.state
            isUntouched = false
            opensOn?.let(::toPlaylist)
            // Taken back, a move no longer shows.
            val takenBack = (gesture as? OrganizeGesture.Undo)?.gesture
            moves = moves.filter { it.isAwaitedBy(lists.value) && it.gesture != takenBack } + listOfNotNull((gesture as? OrganizeGesture.Move)?.let { AskedMove(it) })
        }

    /** The remote is on the playlist with that [key] in the column of the groups; where it was if there is none any more. */
    private fun toPlaylist(key: String) {
        organizing = organizing.copy(list = state.onPlaylist(ranked.groups, key) ?: return)
    }

    /** A number typed leads to [channel], in the group with the key [group]: the remote goes there, as a key would, and nothing plays. */
    fun goTo(channel: Channel, group: String) {
        organizing = organizing.copy(list = organizing.list.toNumbered(ranked.groups, channel, group), undo = null)
        isUntouched = false
    }

    /**
     * The menu of [channel] opens as from its line in the group with the key [group], or in the group it goes with when it comes without one: for
     * a screen that shows it out of the list. False without any entry, or once the list has it no more.
     */
    fun openMenuOn(channel: Channel, group: String? = null): Boolean {
        val groups = ranked.groups
        val position = groups.rowOf(channel, group) ?: return false
        val on = state.at(groups, position).copy(focus = ChannelListFocus.CHANNELS, programmeStart = null)
        organizing = stepOrganize(content { null }, OrganizeState(on), ChannelListKey.MENU, now = 0).state
        return menu != null
    }

    /** The menu of the group with that [key] opens as from the column of the groups. False without any entry, or once there is none any more. */
    fun openMenuOf(key: String): Boolean {
        val on = state.onGroup(ranked.groups, key) ?: return false
        organizing = stepOrganize(content { null }, OrganizeState(on), ChannelListKey.MENU, now = 0).state
        return menu != null
    }

    /** The remote is elsewhere again: a menu whose channel is gone is closed, and nothing is taken back any more. */
    fun backToTheList() {
        organizing = OrganizeState(state)
    }

    /** Whether Back takes something back. */
    val offersUndo: Boolean get() = organizing.undo != null

    /** Whether Back takes back [gesture], or what it was to take back itself. */
    fun offersUndoOf(gesture: OrganizeGesture<Channel>): Boolean =
        organizing.undo?.gesture.let { it != null && it == ((gesture as? OrganizeGesture.Undo)?.gesture ?: gesture.asked()) }

    /** Back is for the list again: nothing says any more that it would take something back. */
    fun dropUndo() {
        organizing = organizing.copy(undo = null)
    }

    /** [gesture], not written for want of a PIN, is about to be: the list is where it leads, as when it was first asked for. */
    fun onAskedAgain(gesture: OrganizeGesture<Channel>) {
        if (gesture is OrganizeGesture.Move) moves = moves + AskedMove(gesture)
        val asked = gesture.asked()
        // What was ticked is back, for a PIN that is not given.
        if (asked is OrganizeGesture.Batch && organizing.mode is OrganizeMode.Selecting) {
            inFlight = asked to organizing.ticked
            // A key pressed before the PIN was asked for: nothing kept how the list stood after the gesture.
            if (refused?.first !== gesture) organizing = OrganizeState(organizing.list, undo = OfferedUndo(asked, before = organizing))
        }
        refused?.takeIf { it.first === gesture }?.let { organizing = it.second }
        refused = null
        val offered = organizing.undo?.takeIf { it.gesture == (gesture as? OrganizeGesture.Undo)?.gesture } ?: return
        undone = organizing
        organizing = offered.before
    }

    /** [gesture] is written: the list is to be made again with it. */
    fun onWritten(gesture: OrganizeGesture<Channel>) {
        moves = moves.map { if (it.gesture === gesture) it.copy(writtenAt = TimeSource.Monotonic.markNow()) else it }
        if (inFlight?.first == gesture.asked()) inFlight = null
    }

    /** The answer to whether to give up what is ticked. */
    fun answerLeaving(abandon: Boolean) {
        organizing = organizing.answerLeaving(abandon)
    }

    /** The answer to what is asked of the hidden items ticked, and what it leads to write. */
    fun answerHidden(isYes: Boolean): OrganizeGesture<Channel>? {
        val step = (organizing.mode as? OrganizeMode.HiddenItems)?.answer(hidden.value.map { it.item }, isYes) ?: return null
        step.mode?.let { organizing = organizing.copy(mode = it) }
        return step.gesture
    }

    /** The personal group with that [key] was just made from the column of the groups: the remote goes to it. */
    fun onGroupMade(key: String) {
        organizing = organizing.onGroupMade(key)
    }

    /** [gesture] changed nothing: the list is as before it, and so is what Back takes back, unless another key was pressed since. */
    fun onNotWritten(gesture: OrganizeGesture<Channel>) {
        moves = moves.filter { it.gesture !== gesture }
        if (gesture is OrganizeGesture.Undo) undone?.let { organizing = it }
        val asked = gesture.asked()
        val ticked = inFlight?.takeIf { it.first == asked }?.second
        inFlight = null
        val offered = organizing.undo?.takeIf { it.gesture == asked }
        when {
            offered != null -> {
                refused = gesture to organizing
                organizing = offered.before
            }
            // Keys pressed since on the list alone: what was ticked comes back, the remote staying where it is.
            ticked != null && organizing.mode == OrganizeMode.Browsing -> organizing = organizing.copy(mode = OrganizeMode.Selecting(), ticked = ticked, undo = null)
        }
    }

    /** The gesture asked for, without the text it was given. */
    private fun OrganizeGesture<Channel>.asked(): OrganizeGesture<Channel> = (this as? Given)?.gesture ?: this

    private fun content(shown: InsetShows<Channel>? = null, programmesOf: (Channel) -> ChannelProgrammes?) = OrganizedList(
        kept.groups,
        hidden.value.map { it.item },
        placeOf = { lists.value.channels[it]?.place ?: CountryTheme(null, null) },
        programmesOf,
        // Media3 reads every channel then: another choice would change nothing. The one kept holds again without the proxy.
        if (isBehindProxy()) actions - MenuAction.CHOOSE_ENGINE else actions,
        shown,
        isListed = { it in lists.value.channels },
        variantsOf = { channel -> lists.value.channels[channel]?.variants.orEmpty().map { it.channel } },
        isAlone = { lists.value.channels[it]?.isAlone == true },
        alsoAt = alsoAt,
        playlists = lists.value.playlistGroups,
        engineOf = { channel -> engineOf(listOf(channel) + lists.value.channels[channel]?.variants.orEmpty().map { it.channel }) },
    )

    private class Offered(
        val ticked: Selection<Channel>,
        val groups: List<ChannelGroup<Channel>>,
        val here: String?,
        val lists: ChannelLists,
        val actions: List<BatchAction>,
    )

    /** [gesture] itself, which another one may equal; [writtenAt] is null until it is written. */
    private data class AskedMove(val gesture: OrganizeGesture.Move<Channel>, val writtenAt: ComparableTimeMark? = null) {
        /** Whether [shown] may not have it: it was read before, or is about to be made again. */
        fun isAwaitedBy(shown: ChannelLists) = writtenAt == null || shown.readAt < writtenAt || !shown.isCurrent
    }
}
