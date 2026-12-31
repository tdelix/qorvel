package io.github.zimbrel.qorvel.tv.organize

import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.TitleCategory
import io.github.zimbrel.qorvel.tv.channels.ChannelGroup
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey
import io.github.zimbrel.qorvel.tv.channels.ChannelListOutcome
import io.github.zimbrel.qorvel.tv.channels.ChannelListPosition
import io.github.zimbrel.qorvel.tv.channels.ChannelListState
import io.github.zimbrel.qorvel.tv.channels.GroupLine
import io.github.zimbrel.qorvel.tv.channels.ChannelProgrammes
import io.github.zimbrel.qorvel.tv.channels.MovedBlock
import io.github.zimbrel.qorvel.tv.channels.MovedItems
import io.github.zimbrel.qorvel.tv.channels.arrivalIn
import io.github.zimbrel.qorvel.tv.channels.at
import io.github.zimbrel.qorvel.tv.channels.groupLines
import io.github.zimbrel.qorvel.tv.channels.indexOfGroup
import io.github.zimbrel.qorvel.tv.channels.onCountry
import io.github.zimbrel.qorvel.tv.channels.positionIn
import io.github.zimbrel.qorvel.tv.channels.InsetShows
import io.github.zimbrel.qorvel.tv.channels.stepChannelList

/** What the keys act on, above the list or in it. */
sealed interface OrganizeMode {
    /** The list itself. */
    data object Browsing : OrganizeMode

    /**
     * The menu of the selected channel, or of the selected group, or country folded, from their column. Read it through [menuIn]: its
     * entries change with the list, hence the [selected] one is known by itself rather than by an index.
     */
    data class Menu(val selected: MenuEntry, val isOfVariants: Boolean = false, val isOfEngines: Boolean = false, val isOfPlaylists: Boolean = false, val isOfHiding: Boolean = false) : OrganizeMode

    /**
     * The selected channel is being moved within its group, or the selected group, in their column, among those of its kind, by
     * [offset] places: wherever others coming or going put it, it only moves as far as it was asked to. [shown] gives the list as it would be.
     */
    data class Moving(val offset: Int = 0) : OrganizeMode

    /**
     * The hidden items, above the list. Read it through [selectedIn]: once the [selected] one is shown again, the one
     * that takes its place, at [index], is selected. OK ticks them once there are [ticks], to be read through [ticksIn].
     */
    data class HiddenItems(val selected: ListItem? = null, val index: Int = 0, val ticks: HiddenTicks? = null) : OrganizeMode

    /**
     * OK ticks what the remote is on, in the columns of the groups and of the channels alone: what is ticked is [OrganizeState.ticked].
     * [panel] is the entry selected in the panel of the actions, open over the list; read it through [selectionPanelIn]. [isLeaving]: Back
     * asks whether to give up what is ticked. [isNew] until the first key after the mode opens.
     */
    data class Selecting(
        val panel: MenuEntry? = null,
        val isLeaving: Boolean = false,
        val isNew: Boolean = false,
        /** The panel lists where to put what is ticked, rather than the actions. */
        val into: Destination? = null,
    ) : OrganizeMode {
        /** The personal groups, or the playlists. */
        enum class Destination { GROUP, PLAYLIST }
    }

    /**
     * What is ticked in the group under the remote, or the groups ticked among those of their kind, are being moved together by [offset]
     * places from where the first of them was: [shown] gives the list as it would be. Back gives what is ticked back, untouched.
     */
    data class MovingTicked(val offset: Int = 0) : OrganizeMode
}

/** The channel list while it can be organised: [list] is where it stands, whatever the [mode]. */
data class OrganizeState<C : Any>(
    val list: ChannelListState<C>,
    val mode: OrganizeMode = OrganizeMode.Browsing,
    /** What Back takes back, until the next key. The screen also drops it, along with the message that offers it. */
    val undo: OfferedUndo<C>? = null,
    /** What is ticked, while the mode is [OrganizeMode.Selecting]; empty the rest of the time. */
    val ticked: Selection<C> = Selection(),
    /** Where the list stood when what is ticked started to move together, for Back to give it back so. */
    val movedFrom: ChannelListState<C>? = null,
)

/** A [gesture] that Back takes back, and how the list stood [before] it: what was ticked included. */
data class OfferedUndo<C : Any>(val gesture: OrganizeGesture.Undoable<C>, val before: OrganizeState<C>)

/** What there is to organise. */
class OrganizedList<C : Any>(
    /** The groups of the state's ranking as they are kept, favourites then personal groups first. */
    val groups: List<ChannelGroup<C>>,
    /** What the profile hid, in the order it is listed. */
    val hidden: List<ListItem>,
    /** The country and the theme of a channel, each null when not known. */
    val placeOf: (C) -> CountryTheme,
    val programmesOf: (C) -> ChannelProgrammes?,
    /** What the app can carry out: the menus leave the rest out. */
    val actions: Set<MenuAction> = MenuAction.entries.toSet(),
    /** What the window over the list shows, null when nothing plays in it. */
    val inWindow: InsetShows<C>? = null,
    /** Whether a channel is in [groups]: the screen asks its table, without making a set of them. */
    val isListed: (C) -> Boolean = groups.listed(),
    /** The qualities a channel stands for, in the order they are played, itself first; empty for one alone. */
    val variantsOf: (C) -> List<C> = { emptyList() },
    /** Whether the user gave a channel a line of its own, out of that of its other qualities. */
    val isAlone: (C) -> Boolean = { false },
    /** The other sources a channel is or may be of, null without any. */
    val alsoAt: (C) -> String? = { null },
    /** The lists of the profile that a channel may be added to, whether [groups] shows them or not. */
    val playlists: List<ChannelGroup<C>> = emptyList(),
    /** What the line of a channel is read by. */
    val engineOf: (C) -> EngineChoice = { EngineChoice.AUTOMATIC },
)

/** Whether no channel is left, all of them being hidden, which the categories of the movies and of the series do not tell: the menu key then opens the hidden items, but from a group of the user. */
fun <C : Any> OrganizeState<C>.isAllHidden(content: OrganizedList<C>): Boolean =
    content.groups.all { it.channels.isEmpty() } && content.hidden.any { it !is TitleCategory } && MenuAction.HIDDEN_ITEMS in content.actions &&
        (list.focus != ChannelListFocus.GROUPS || list.positionIn(content.groups) == null)

/** The state after a key. An [outcome] closes the list, [ChannelListOutcome.Remind] aside; a [gesture] is for the screen to carry out: nothing is written here. */
data class OrganizeStep<C : Any>(
    val state: OrganizeState<C>,
    val outcome: ChannelListOutcome<C>? = null,
    val gesture: OrganizeGesture<C>? = null,
)

/**
 * The keys of the channel list, its menus, the moves and the hidden items included. The cursor never waits for a gesture to
 * be written: it stays on its row, or leaves one that is to go for the next that stays, the previous one at the end.
 * A menu or a move whose channel or group is gone meanwhile closes without doing anything.
 */
fun <C : Any> stepOrganize(content: OrganizedList<C>, state: OrganizeState<C>, key: ChannelListKey, now: Long, isHeld: Boolean = false): OrganizeStep<C> =
    when (val mode = state.mode) {
        OrganizeMode.Browsing -> state.onList(content, key, now, isHeld)
        is OrganizeMode.Menu -> state.onMenu(content, key)
        is OrganizeMode.Moving -> state.onMoving(content.groups, key)
        is OrganizeMode.HiddenItems -> state.onHiddenItems(content.hidden, mode, key)
        is OrganizeMode.Selecting -> if (mode.panel != null) state.onSelectionPanel(content, key) else state.onSelecting(content, mode, key, now, isHeld)
        is OrganizeMode.MovingTicked -> state.onMovingTicked(content, key)
    }

/** The groups as they are shown: those kept, but for the channel or the group being moved. */
fun <C : Any> OrganizeState<C>.shown(groups: List<ChannelGroup<C>>): List<ChannelGroup<C>> {
    blockIn(groups)?.let { return it.shown(groups) }
    val move = moveIn(groups) ?: return groups
    val at = checkNotNull(targetIn(groups))
    if (list.focus == ChannelListFocus.GROUPS) return groups.move(groups[at.group], move).on(groups)
    return groups.toMutableList().also { it[at.group] = groups[at.group].with(move.from, move.to) }
}

/** Where what is being moved comes from and would go, among the [count] places it may take. */
data class MovePlace(val from: Int, val to: Int, val count: Int)

/** The move under way in [groups], null without one, or once what it moves is gone. */
internal fun <C : Any> OrganizeState<C>.moveIn(groups: List<ChannelGroup<C>>): MovePlace? {
    val moving = mode as? OrganizeMode.Moving ?: return null
    val at = targetIn(groups) ?: return null
    val group = groups[at.group]
    val (from, count) = if (list.focus == ChannelListFocus.GROUPS) {
        groups.keysLike(group).let { it.indexOf(group.key) to it.size }
    } else {
        (at.channel ?: return null) to group.channels.size
    }
    return MovePlace(from, (from + moving.offset).coerceIn(0, count - 1), count)
}

/** The keys of the groups that [group] moves among: personal ones stay above the others, the themes of a country under it, and playlists together. */
private fun List<ChannelGroup<*>>.keysLike(group: ChannelGroup<*>): List<String> =
    filter { !it.isComposed && it.personal == group.personal && it.playlist == group.playlist && it.country == group.country }.map { it.key }

private fun List<ChannelGroup<*>>.move(group: ChannelGroup<*>, place: MovePlace): OrganizeGesture.MoveGroup {
    val others = keysLike(group) - group.key
    return OrganizeGesture.MoveGroup(group.key, after = others.getOrNull(place.to - 1), before = others.getOrNull(place.to))
}

/** The item selected among the [hidden] ones, null when there is none. */
fun OrganizeMode.HiddenItems.selectedIn(hidden: List<ListItem>): ListItem? = hidden.getOrNull(indexIn(hidden))

/** Its place among the [hidden] ones, -1 when there is none. */
internal fun OrganizeMode.HiddenItems.indexIn(hidden: List<ListItem>): Int =
    hidden.indexOf(selected).takeIf { it >= 0 } ?: index.coerceAtMost(hidden.lastIndex)

/**
 * The group [key] was just made from the column of the groups: the cursor goes to it, as soon as the list has it. Not
 * from a menu or a move opened meanwhile, which would then be of that group.
 */
fun <C : Any> OrganizeState<C>.onGroupMade(key: String): OrganizeState<C> =
    if (mode != OrganizeMode.Browsing) this else copy(list = list.copy(focus = ChannelListFocus.GROUPS, group = key, programmeStart = null))

private fun <C : Any> OrganizeState<C>.onList(content: OrganizedList<C>, key: ChannelListKey, now: Long, isHeld: Boolean): OrganizeStep<C> {
    if (key == ChannelListKey.BACK && undo != null) {
        return OrganizeStep(undo.before, gesture = OrganizeGesture.Undo(undo.gesture))
    }
    if (key == ChannelListKey.MENU) return OrganizeStep(openMenu(content))
    val makesPlaylists = MenuAction.NEW_PLAYLIST in content.actions
    if (key == ChannelListKey.OK && list.focus == ChannelListFocus.NEW_PLAYLIST && makesPlaylists) return browsing(PlaylistGesture.Make(null))
    val step = stepChannelList(content.groups, list, key, now, content.programmesOf, content.inWindow, isHeld, makesPlaylists)
    return OrganizeStep(OrganizeState(step.state), step.outcome)
}

private fun <C : Any> OrganizeState<C>.openMenu(content: OrganizedList<C>): OrganizeState<C> {
    val groups = content.groups
    val closed = copy(undo = null)
    if (isAllHidden(content)) return closed.copy(mode = content.hiddenItems())
    val position = list.positionIn(groups) ?: return closed
    if (list.focus == ChannelListFocus.COUNTRIES && groups[position.group].country == null) return closed
    if (!list.focus.isOnAGroup && (list.focus != ChannelListFocus.CHANNELS || position.channel == null)) return closed
    // Set on its row, for the menu to act on what it was opened on, whatever the list becomes.
    val target = list.at(groups, position)
    val first = content.entriesAt(position, target.focus, target.ranking).firstOrNull() ?: return closed
    return closed.copy(list = target, mode = OrganizeMode.Menu(first))
}

private fun OrganizedList<*>.hiddenItems() = OrganizeMode.HiddenItems(hidden.firstOrNull())

private fun <C : Any> OrganizeState<C>.onMenu(content: OrganizedList<C>, key: ChannelListKey): OrganizeStep<C> {
    val menu = menuIn(content)
    return when {
        menu == null -> browsing()
        key == ChannelListKey.BACK || key == ChannelListKey.LEFT ->
            // To the line that led there.
            if (menu.isOfHiding) OrganizeStep(copy(mode = OrganizeMode.Menu(MenuAction.HIDE))) else browsing()
        key == ChannelListKey.UP -> OrganizeStep(copy(mode = (mode as OrganizeMode.Menu).copy(selected = menu.neighbour(-1))))
        key == ChannelListKey.DOWN -> OrganizeStep(copy(mode = (mode as OrganizeMode.Menu).copy(selected = menu.neighbour(1))))
        key == ChannelListKey.OK -> choose(content, menu)
        else -> OrganizeStep(this)
    }
}

private fun <C : Any> OrganizeState<C>.choose(content: OrganizedList<C>, menu: OrganizeMenu<C>): OrganizeStep<C> {
    if (menu.selected == MenuAction.HIDDEN_ITEMS) return OrganizeStep(copy(mode = content.hiddenItems()))
    if (menu.selected == MenuAction.MOVE) return OrganizeStep(copy(mode = OrganizeMode.Moving()))
    if (menu.selected == MenuAction.SELECT_MANY) {
        val ticked: Selection<C> = when {
            menu.channel != null -> Selection(channels = setOf(menu.channel))
            menu.country != null -> Selection(countries = setOf(menu.country))
            else -> Selection(groups = setOf(menu.group.key))
        }
        return OrganizeStep(copy(mode = OrganizeMode.Selecting(isNew = true), ticked = ticked))
    }
    if (menu.selected == MenuAction.SEPARATE_VARIANT) {
        return OrganizeStep(copy(mode = OrganizeMode.Menu(SeparateVariant(content.variantsOf(checkNotNull(menu.channel)).first()), isOfVariants = true)))
    }
    if (menu.selected == MenuAction.CHOOSE_ENGINE) {
        // On the one in use.
        return OrganizeStep(copy(mode = OrganizeMode.Menu(UseEngine(content.engineOf(checkNotNull(menu.channel))), isOfEngines = true)))
    }
    if (menu.selected == MenuAction.HIDE) {
        val hiding = OrganizeMode.Menu(MenuAction.HIDE, isOfHiding = true)
        val first = content.entriesAt(checkNotNull(targetIn(content.groups)), ChannelListFocus.CHANNELS, list.ranking, hiding).first()
        return OrganizeStep(copy(mode = hiding.copy(selected = first)))
    }
    if (menu.selected == MenuAction.ADD_TO_PLAYLIST) {
        val first = content.playlists.firstOrNull()?.let { AddToPlaylist(it.key) } ?: MenuAction.NEW_PLAYLIST
        return OrganizeStep(copy(mode = OrganizeMode.Menu(first, isOfPlaylists = true)))
    }
    val gesture = menu.gesture(content) ?: return browsing()
    val at = checkNotNull(targetIn(content.groups))
    // Anywhere else, a channel that is no longer a favourite stays where it is.
    if (gesture is OrganizeGesture.RemoveFromGroup || (gesture is OrganizeGesture.RemoveFavourite && menu.group.favourites)) {
        return OrganizeStep(OrganizeState(list.leaveWithin(content.groups, at)), gesture = gesture)
    }
    if (gesture !is OrganizeGesture.Undoable) return browsing(gesture)
    val left = when {
        gesture is PlaylistGesture.Remove || gesture is OrganizeGesture.RemoveFromRecent -> list.leaveWithin(content.groups, at)
        // All its themes go with it, whatever their channels are of.
        menu.country != null -> list.leaveInTheColumn(content.groups, at, content.inWindow?.channel) { group, _ -> group.country == menu.country }
        else -> list.leave(content.groups, at, content.inWindow?.channel) { group, channel -> gesture.removes(group, channel, content.placeOf) }
    }
    return OrganizeStep(OrganizeState(left, undo = OfferedUndo(gesture, before = OrganizeState(list))), gesture = gesture)
}

private fun <C : Any> OrganizeState<C>.onMoving(
    groups: List<ChannelGroup<C>>,
    key: ChannelListKey,
): OrganizeStep<C> {
    val place = moveIn(groups) ?: return browsing()
    val (from, to, count) = place
    return when (key) {
        ChannelListKey.UP -> OrganizeStep(copy(mode = OrganizeMode.Moving((to - 1).coerceAtLeast(0) - from)))
        ChannelListKey.DOWN -> OrganizeStep(copy(mode = OrganizeMode.Moving((to + 1).coerceAtMost(count - 1) - from)))
        ChannelListKey.OK -> browsing(
            checkNotNull(targetIn(groups)).let { at ->
                val group = groups[at.group]
                if (to == from) null else if (list.focus == ChannelListFocus.GROUPS) groups.move(group, place) else group.move(from, to)
            },
        )
        ChannelListKey.BACK -> browsing()
        else -> OrganizeStep(this)
    }
}

private fun <C : Any> OrganizeState<C>.onHiddenItems(
    hidden: List<ListItem>,
    mode: OrganizeMode.HiddenItems,
    key: ChannelListKey,
): OrganizeStep<C> {
    val step = mode.step(hidden, key)
    return if (step.mode == null) browsing() else OrganizeStep(copy(mode = step.mode), gesture = step.gesture)
}

/** Back to the list, with the [gesture] just made, if any. */
private fun <C : Any> OrganizeState<C>.browsing(gesture: OrganizeGesture<C>? = null): OrganizeStep<C> =
    OrganizeStep(OrganizeState(list), gesture = gesture)

/** Where the group, and its channel out of the column of the groups, is now; null once it is gone. */
internal fun <C : Any> OrganizeState<C>.targetIn(groups: List<ChannelGroup<C>>): ChannelListPosition? = list.positionIn(groups)?.takeIf { at ->
    val group = groups[at.group]
    group.key == list.group && (list.focus.isOnAGroup || at.channel?.let { group.channels[it] } == list.channel)
}

private fun <C : Any> ChannelGroup<C>.with(from: Int, to: Int): ChannelGroup<C> =
    copy(channels = MovedItems(channels, from, to))

private fun <C : Any> ChannelGroup<C>.move(from: Int, to: Int): OrganizeGesture<C> = with(from, to).channels.let { moved ->
    OrganizeGesture.MoveChannel(key, moved[to], after = moved.getOrNull(to - 1), before = moved.getOrNull(to + 1))
}

/**
 * The state on the row after [from] in its group, or before it after the last. Once it has no other, a personal group is there
 * still, for the cursor to be on it in their column; the favourites and the channels watched last are not, and the next row of the list takes it.
 */
private fun <C : Any> ChannelListState<C>.leaveWithin(
    groups: List<ChannelGroup<C>>,
    from: ChannelListPosition,
    leaves: (C) -> Boolean = { it == groups[from.group].channels[checkNotNull(from.channel)] },
): ChannelListState<C> {
    val row = from.channel ?: return this
    val channels = groups[from.group].channels
    if (focus != ChannelListFocus.CHANNELS || !leaves(channels[row])) return this
    val next = (row + 1..channels.lastIndex).firstOrNull { !leaves(channels[it]) } ?: (row - 1 downTo 0).firstOrNull { !leaves(channels[it]) }
    if (next == null && groups[from.group].isComposed) return leave(groups, from) { group, _ -> group.key == groups[from.group].key }
    return at(groups, from.copy(channel = next)).copy(focus = if (next == null) ChannelListFocus.GROUPS else focus)
}

/**
 * The state once [gone] are taken out of the group at [from], which the app makes and which goes with its last channel, though each is
 * elsewhere in the list still: from its line in the column of the groups, on it as long as one is left.
 */
private fun <C : Any> ChannelListState<C>.leaveComposed(groups: List<ChannelGroup<C>>, from: ChannelListPosition, playing: C?, gone: Set<C>): ChannelListState<C> {
    if (!focus.isOnAGroup) return leaveWithin(groups, from) { it in gone }
    val composed = groups[from.group]
    return leave(groups, from, playing) { group, _ -> group.key == composed.key && composed.channels.all { it in gone } }
}

/**
 * The state on the next row, or group in their column, that nothing [removes]; on the previous one after the last. A row looks in its
 * group first, which shows alone; once nothing is left of it, the next group gives its first row that stays, else the group before.
 */
private fun <C : Any> ChannelListState<C>.leave(
    groups: List<ChannelGroup<C>>,
    from: ChannelListPosition,
    playing: C? = null,
    removes: (ChannelGroup<C>, C?) -> Boolean,
): ChannelListState<C> {
    if (focus.isOnAGroup) return leaveInTheColumn(groups, from, playing, removes)
    val stays = { place: ChannelListPosition ->
        val group = groups[place.group]
        !removes(group, place.channel?.let { group.channels[it] })
    }
    val rows = { group: Int -> groups[group].channels.indices.asSequence().map { ChannelListPosition(group, it) } }
    val row = checkNotNull(from.channel)
    val others = (from.group + 1..groups.lastIndex).asSequence() + (from.group - 1 downTo 0).asSequence()
    val target = rows(from.group).drop(row).firstOrNull(stays) ?: rows(from.group).take(row).lastOrNull(stays)
        ?: others.firstNotNullOfOrNull { rows(it).firstOrNull(stays) }
    return target?.let { at(groups, it) } ?: this
}

private fun ChannelGroup<*>.top(at: Int) = ChannelListPosition(at, if (channels.isEmpty()) null else 0)

/**
 * From the group at [from] in their column, or from its country folded, which is to go: a theme to the next one of its country that
 * stays, else the one before; then, its country folded, the next line, else the one before: a country, on the theme it opens on, or a group of its own.
 * A line that nothing would be left of is passed.
 */
private fun <C : Any> ChannelListState<C>.leaveInTheColumn(
    groups: List<ChannelGroup<C>>,
    from: ChannelListPosition,
    playing: C?,
    removes: (ChannelGroup<C>, C?) -> Boolean,
): ChannelListState<C> {
    val stays = { group: Int -> groups.keeps(groups[group], removes) }
    val lines = groups.groupLines()
    val line = lines.indexOfGroup(from.group)
    (lines[line] as? GroupLine.OfCountry)?.themes?.let { themes ->
        val index = themes.indexOf(from.group)
        (themes.drop(index) + themes.take(index).asReversed()).firstOrNull(stays)?.let { return at(groups, groups[it].top(it)) }
    }
    val target = (lines.drop(line) + lines.take(line).asReversed()).firstOrNull { it.groups.any(stays) } ?: return this
    return when (target) {
        is GroupLine.Alone -> at(groups, groups[target.group].top(target.group)).copy(focus = ChannelListFocus.GROUPS)
        is GroupLine.OfCountry -> onCountry(groups, arrivalIn(groups, target.themes, playing, stays), playing)
        GroupLine.NewPlaylist -> this
    }
}

/**
 * Whether [group] still has its line once nothing is left of what [removes] tells: a group of the user or a playlist does without any channel;
 * the channels watched last are those that another group still has.
 */
private fun <C : Any> List<ChannelGroup<C>>.keeps(group: ChannelGroup<C>, removes: (ChannelGroup<C>, C?) -> Boolean): Boolean = when {
    removes(group, null) -> false
    group.personal || group.playlist -> true
    group.recent -> any { other -> !other.recent && !removes(other, null) && group.channels.any { it in other.channels && !removes(other, it) } }
    else -> group.channels.any { !removes(group, it) }
}

private val GroupLine.groups: List<Int> get() = when (this) {
    is GroupLine.Alone -> listOf(group)
    is GroupLine.OfCountry -> themes
    GroupLine.NewPlaylist -> emptyList()
}

/** The panel of the actions over the list, null without one, or once the remote has no row left, or is on a playlist that is gone. */
fun <C : Any> OrganizeState<C>.selectionPanelIn(content: OrganizedList<C>): SelectionPanel? {
    val selected = (mode as? OrganizeMode.Selecting)?.panel ?: return null
    val entries = selectionEntries(content) ?: return null
    // Not the first of the others, which OK would fill.
    if (selected is AddToPlaylist && selected !in entries) return null
    return SelectionPanel(entries, selected.takeIf { it in entries } ?: entries.first())
}

/** The panel of the actions: [entries], the remote on [selected]. */
data class SelectionPanel(val entries: List<MenuEntry>, val selected: MenuEntry)

/** What the panel offers: the actions that hold for what is ticked, then the ticks, then the way out, always last. */
internal fun <C : Any> OrganizeState<C>.selectionEntries(content: OrganizedList<C>): List<MenuEntry>? {
    val position = list.positionIn(content.groups) ?: return null
    val groups = content.groups
    when ((mode as? OrganizeMode.Selecting)?.into) {
        OrganizeMode.Selecting.Destination.GROUP -> return groups.filter { it.personal }.map { AddToGroup(it.key) } + MenuAction.NEW_GROUP
        OrganizeMode.Selecting.Destination.PLAYLIST -> return content.playlists.map { AddToPlaylist(it.key) } + MenuAction.NEW_PLAYLIST
        null -> Unit
    }
    val here = groups[position.group]
    return buildList {
        addAll(batchActions(ticked, groups, here, content.isListed))
        if (channelsHere(groups, position).any { it !in ticked.channels }) add(SelectionEntry.SELECT_ALL_IN_GROUP)
        if (ticked.presentIn(groups, content.isListed).total > 0) add(SelectionEntry.UNSELECT_ALL)
        add(SelectionEntry.END_SELECTION)
    }
}

/** The channels of the group under the remote, or of every theme of the country folded it is on, read in place. */
private fun <C : Any> OrganizeState<C>.channelsHere(groups: List<ChannelGroup<C>>, position: ChannelListPosition): Sequence<C> {
    val here = groups[position.group]
    val country = here.country
    return if (list.focus == ChannelListFocus.COUNTRIES && country != null) {
        groups.asSequence().filter { it.country == country }.flatMap { it.channels }
    } else {
        here.channels.asSequence()
    }
}

/** Where the keys stay within the columns of the groups and of the channels. */
private val SELECTABLE = setOf(ChannelListFocus.COUNTRIES, ChannelListFocus.GROUPS, ChannelListFocus.CHANNELS)

private fun <C : Any> OrganizeState<C>.onSelecting(
    content: OrganizedList<C>,
    mode: OrganizeMode.Selecting,
    key: ChannelListKey,
    now: Long,
    isHeld: Boolean,
): OrganizeStep<C> {
    val groups = content.groups
    val position = list.positionIn(groups) ?: return browsing()
    // The question answers its keys itself; Back is to go on.
    if (mode.isLeaving) return OrganizeStep(if (key == ChannelListKey.BACK) answerLeaving(abandon = false) else this)
    val selecting = copy(mode = mode.copy(isNew = false))
    return when (key) {
        ChannelListKey.OK -> OrganizeStep(selecting.copy(ticked = ticked.tick(groups, position, list.focus)))
        ChannelListKey.MENU -> OrganizeStep(selecting.copy(mode = OrganizeMode.Selecting(panel = selecting.copy(mode = OrganizeMode.Selecting()).selectionEntries(content)?.first())))
        // Back always leaves the mode here, from a theme too, which Left folds.
        ChannelListKey.BACK ->
            if (ticked.presentIn(groups, content.isListed).total >= 2) OrganizeStep(selecting.copy(mode = OrganizeMode.Selecting(isLeaving = true))) else browsing()
        else -> {
            val step = stepChannelList(groups, list, key, now, content.programmesOf, content.inWindow, isHeld)
            if (step.outcome != null || step.state.focus !in SELECTABLE) OrganizeStep(selecting) else OrganizeStep(selecting.copy(list = step.state))
        }
    }
}

/** What OK ticks or unticks at [position]: the channel, the group but the favourites, the country folded. */
private fun <C : Any> Selection<C>.tick(groups: List<ChannelGroup<C>>, position: ChannelListPosition, focus: ChannelListFocus): Selection<C> {
    val group = groups[position.group]
    return when (focus) {
        // One that is gone is not in the list: nothing can be done to it.
        ChannelListFocus.CHANNELS -> position.channel?.let { group.channels[it] }?.takeIf { it !in group.missing }?.let(::toggled) ?: this
        ChannelListFocus.COUNTRIES -> group.country?.let { toggledCountry(it) } ?: this
        ChannelListFocus.GROUPS -> if (group.isComposed || group.playlist) this else toggledGroup(group.key)
        else -> this
    }
}

private fun <C : Any> OrganizeState<C>.onSelectionPanel(content: OrganizedList<C>, key: ChannelListKey): OrganizeStep<C> {
    val closed = copy(mode = OrganizeMode.Selecting())
    val panel = selectionPanelIn(content) ?: return if (list.positionIn(content.groups) == null) browsing() else OrganizeStep(closed)
    val into = (mode as OrganizeMode.Selecting).into
    val on = { offset: Int ->
        copy(mode = OrganizeMode.Selecting(panel = panel.entries[(panel.entries.indexOf(panel.selected) + offset).coerceIn(panel.entries.indices)], into = into))
    }
    return when (key) {
        ChannelListKey.UP -> OrganizeStep(on(-1))
        ChannelListKey.DOWN -> OrganizeStep(on(1))
        ChannelListKey.BACK, ChannelListKey.LEFT -> OrganizeStep(closed)
        ChannelListKey.OK -> when (val entry = panel.selected) {
            SelectionEntry.SELECT_ALL_IN_GROUP -> {
                val position = checkNotNull(list.positionIn(content.groups))
                OrganizeStep(closed.copy(ticked = ticked.copy(channels = ticked.channels + channelsHere(content.groups, position))))
            }
            SelectionEntry.UNSELECT_ALL -> OrganizeStep(closed.copy(ticked = Selection()))
            SelectionEntry.END_SELECTION -> browsing()
            BatchAction.ADD_TO_GROUP -> closed.choosing(content, OrganizeMode.Selecting.Destination.GROUP)
            BatchAction.ADD_TO_PLAYLIST -> closed.choosing(content, OrganizeMode.Selecting.Destination.PLAYLIST)
            BatchAction.MOVE -> closed.startMoving(content)
            is BatchAction -> closed.act(content, entry)
            is AddToGroup -> closed.act(content, OrganizeGesture.AddAllToGroup(entry.group, closed.tickedChannels(content)))
            MenuAction.NEW_GROUP -> closed.act(content, OrganizeGesture.NewGroupOf(closed.tickedChannels(content)))
            is AddToPlaylist -> closed.act(content, PlaylistGesture.AddAll(entry.playlist, closed.tickedAsShown(content)))
            MenuAction.NEW_PLAYLIST -> closed.act(content, PlaylistGesture.MakeOf(closed.tickedAsShown(content)))
            else -> OrganizeStep(this)
        }
        else -> OrganizeStep(this)
    }
}

/** The panel lists where to put what is ticked, the remote on the first one. */
private fun <C : Any> OrganizeState<C>.choosing(content: OrganizedList<C>, into: OrganizeMode.Selecting.Destination): OrganizeStep<C> {
    val choosing = OrganizeMode.Selecting(into = into)
    return OrganizeStep(copy(mode = choosing.copy(panel = copy(mode = choosing).selectionEntries(content)?.first())))
}

/** The answer to whether to give up what is ticked: to [abandon] it closes the mode, else it goes on as it was. */
fun <C : Any> OrganizeState<C>.answerLeaving(abandon: Boolean): OrganizeState<C> = when {
    (mode as? OrganizeMode.Selecting)?.isLeaving != true -> this
    abandon -> OrganizeState(list)
    else -> copy(mode = OrganizeMode.Selecting())
}

/** The channels ticked that are in the list. */
private fun <C : Any> OrganizeState<C>.tickedChannels(content: OrganizedList<C>): Set<C> = ticked.channels.filterTo(LinkedHashSet(), content.isListed)

/**
 * The same in the order they show, each once: that of the group under the remote when it has them all, else that of the groups, then of those the app
 * makes and of the playlists, which may alone have one whose country is hidden.
 */
private fun <C : Any> OrganizeState<C>.tickedAsShown(content: OrganizedList<C>): List<C> {
    val channels = tickedChannels(content)
    list.positionIn(content.groups)?.let { content.groups[it.group].channels }?.let { here ->
        if (channels.all { it in here }) return here.filter { it in channels }.distinct()
    }
    val (groups, others) = content.groups.partition { !it.isComposed && !it.playlist }
    val shown = LinkedHashSet<C>()
    for (group in groups + others) group.channels.forEach { if (it in channels) shown += it }
    return (shown + channels).toList()
}

/** [action] on what is ticked and in the list. */
private fun <C : Any> OrganizeState<C>.act(content: OrganizedList<C>, action: BatchAction): OrganizeStep<C> {
    val groups = content.groups
    val channels = tickedChannels(content)
    val here = list.positionIn(groups)?.let { groups[it.group] }
    val gesture: OrganizeGesture.Batch<C> = when (action) {
        BatchAction.HIDE -> OrganizeGesture.HideAll(
            channels,
            groups.filter { it.key in ticked.groups && !it.isComposed }.mapTo(LinkedHashSet()) { it.key } +
                groups.mapNotNullTo(LinkedHashSet()) { it.country }.filter { it in ticked.countries }.map { it.encode() },
        )
        BatchAction.ADD_FAVOURITES -> {
            val favourites = groups.firstOrNull { it.favourites }?.channels.orEmpty()
            // In the order they show, each once.
            val shown = LinkedHashSet<C>()
            groups.forEach { group -> if (!group.isComposed) group.channels.forEach { if (it in channels && it !in favourites) shown += it } }
            OrganizeGesture.AddFavourites(shown.toList())
        }
        BatchAction.REMOVE_FAVOURITES -> OrganizeGesture.RemoveFavourites(channels)
        BatchAction.REMOVE_FROM_RECENT -> OrganizeGesture.RemoveFromRecent(channels)
        BatchAction.REMOVE_FROM_GROUP -> OrganizeGesture.RemoveAllFromGroup(checkNotNull(here).key, channels)
        BatchAction.ADD_TO_GROUP, BatchAction.ADD_TO_PLAYLIST, BatchAction.MOVE -> error("Asked for in the panel")
    }
    return act(content, gesture)
}

/** Ends the mode once [gesture] is asked for: the remote leaves what it takes away; Back gives what was ticked back. */
private fun <C : Any> OrganizeState<C>.act(content: OrganizedList<C>, gesture: OrganizeGesture.Batch<C>): OrganizeStep<C> {
    val groups = content.groups
    val before = copy(mode = OrganizeMode.Selecting(), undo = null)
    val at = list.positionIn(groups) ?: return OrganizeStep(OrganizeState(list, undo = OfferedUndo(gesture, before)), gesture = gesture)
    val left = when (gesture) {
        is OrganizeGesture.HideAll -> list.leave(groups, at, content.inWindow?.channel) { group, channel -> gesture.removes(group, channel, content.placeOf) }
        is OrganizeGesture.RemoveFavourites -> if (groups[at.group].favourites) list.leaveComposed(groups, at, content.inWindow?.channel, gesture.channels) else list
        is OrganizeGesture.RemoveFromRecent -> if (groups[at.group].recent) list.leaveComposed(groups, at, content.inWindow?.channel, gesture.channels) else list
        is OrganizeGesture.RemoveAllFromGroup -> if (groups[at.group].key == gesture.group) list.leaveWithin(groups, at) { it in gesture.channels } else list
        else -> list
    }
    return OrganizeStep(OrganizeState(left, undo = OfferedUndo(gesture, before)), gesture = gesture)
}

/** Where what is ticked is being moved together, null outside the mode or once none of it is left. */
internal class BlockMove<C : Any>(
    /** The group whose channels move, null when the groups move. */
    private val group: Int?,
    /** The keys of the groups that move among themselves, for a move of groups. */
    private val keys: List<String>,
    /** Where they are, in increasing order: in the channels of [group], or in [keys]. */
    private val places: List<Int>,
    val place: MovePlace,
) {
    fun shown(groups: List<ChannelGroup<C>>): List<ChannelGroup<C>> = when (group) {
        null -> groupsMoved().on(groups)
        else -> groups.toMutableList().also { it[group] = groups[group].copy(channels = MovedBlock.at(groups[group].channels, places, place.to)) }
    }

    /** What is ticked between its new neighbours; null when nothing would change. */
    fun gestureIfMoved(groups: List<ChannelGroup<C>>): OrganizeGesture.Batch<C>? =
        if (place.to == place.from && places.last() - places.first() == places.size - 1) null else gesture(groups)

    private fun groupsMoved(): OrganizeGesture.MoveGroups {
        val block = places.map(keys::get)
        val others = keys - block.toSet()
        return OrganizeGesture.MoveGroups(block, after = others.getOrNull(place.to - 1), before = others.getOrNull(place.to))
    }

    private fun gesture(groups: List<ChannelGroup<C>>): OrganizeGesture.Batch<C> {
        val to = place.to
        if (group == null) return groupsMoved()
        val moved = MovedBlock.at(groups[group].channels, places, to)
        return OrganizeGesture.MoveChannels(groups[group].key, (to..<to + places.size).map(moved::get), after = moved.getOrNull(to - 1), before = moved.getOrNull(to + places.size))
    }
}

/** The move of what is ticked under way in [groups]. */
internal fun <C : Any> OrganizeState<C>.blockIn(groups: List<ChannelGroup<C>>): BlockMove<C>? {
    val moving = mode as? OrganizeMode.MovingTicked ?: return null
    val at = list.positionIn(groups) ?: return null
    val here = groups[at.group]
    if (here.key != list.group) return null
    val (group, keys, places) = if (list.focus == ChannelListFocus.GROUPS) {
        val keys = groups.keysLike(here)
        Triple(null, keys, keys.indices.filter { keys[it] in ticked.groups })
    } else {
        Triple(at.group, emptyList(), here.channels.indices.filter { here.channels[it] in ticked.channels })
    }
    if (places.isEmpty()) return null
    val size = if (group == null) keys.size else here.channels.size
    val from = places.first()
    val last = size - places.size
    return BlockMove(group, keys, places, MovePlace(from, (from + moving.offset).coerceIn(0, last), last + 1))
}

/** The ticked channels of the group under the remote, or the groups ticked, come together where the first of them is. */
private fun <C : Any> OrganizeState<C>.startMoving(content: OrganizedList<C>): OrganizeStep<C> {
    val groups = content.groups
    val at = list.positionIn(groups) ?: return OrganizeStep(this)
    val here = groups[at.group]
    val channels = tickedChannels(content)
    val target = if (channels.isNotEmpty()) {
        here.channels.firstOrNull { it in channels }?.let { list.copy(focus = ChannelListFocus.CHANNELS, group = here.key, channel = it) }
    } else {
        groups.firstOrNull { it.key in ticked.groups }?.let { first -> list.copy(focus = ChannelListFocus.GROUPS, group = first.key, channel = first.channels.firstOrNull(), programmeStart = null) }
    } ?: return OrganizeStep(this)
    return OrganizeStep(copy(list = target, mode = OrganizeMode.MovingTicked(), movedFrom = list))
}

private fun <C : Any> OrganizeState<C>.onMovingTicked(content: OrganizedList<C>, key: ChannelListKey): OrganizeStep<C> {
    val selecting = copy(list = movedFrom ?: list, mode = OrganizeMode.Selecting(), movedFrom = null)
    val block = blockIn(content.groups) ?: return OrganizeStep(selecting)
    val (from, to, count) = block.place
    return when (key) {
        ChannelListKey.UP -> OrganizeStep(copy(mode = OrganizeMode.MovingTicked((to - 1).coerceAtLeast(0) - from)))
        ChannelListKey.DOWN -> OrganizeStep(copy(mode = OrganizeMode.MovingTicked((to + 1).coerceAtMost(count - 1) - from)))
        ChannelListKey.OK -> block.gestureIfMoved(content.groups)?.let { gesture ->
            // Where the first of them now is, which the list shows until it has them there.
            val first = (gesture as? OrganizeGesture.MoveChannels)?.channels?.first()
            val shown = if (first != null) list.copy(channel = first) else list
            OrganizeStep(OrganizeState(shown, undo = OfferedUndo(gesture, before = selecting)), gesture = gesture)
        } ?: OrganizeStep(selecting)
        ChannelListKey.BACK -> OrganizeStep(selecting)
        else -> OrganizeStep(this)
    }
}
