package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.ui.LiveChannel
import io.github.zimbrel.qorvel.ui.LiveGroup

/** What can be done to all that is ticked at once. */
enum class SelectionAction { HIDE, MOVE, ADD_TO_GROUP, REMOVE_FROM_GROUP, ADD_FAVOURITES, REMOVE_FAVOURITES }

/**
 * The [channels] ticked to be acted on at once, in whatever group they were. One that leaves the list is neither counted nor acted on, and is
 * ticked still if it comes back: the list may be made again meanwhile.
 */
data class ListSelection(val channels: Set<Channel>) {
    fun toggled(channel: Channel) = ListSelection(if (channel in channels) channels - channel else channels + channel)

    /** Ticks all that is in [group] from [anchor] to [channel], whichever comes first; [channel] alone where [anchor] is not in it. */
    fun extended(anchor: Channel?, channel: Channel, group: LiveGroup): ListSelection {
        val its = group.channels.map { it.channel }
        val to = its.indexOf(channel)
        val from = its.indexOf(anchor).takeIf { it >= 0 } ?: to
        return if (to < 0) this else ListSelection(channels + its.subList(minOf(from, to), maxOf(from, to) + 1))
    }

    fun hasAllOf(group: LiveGroup): Boolean = group.channels.isNotEmpty() && group.channels.all { it.channel in channels }

    /** Ticks all of [group], or unticks them once they all are; the others stay as they are. */
    fun allToggled(group: LiveGroup): ListSelection {
        val its = group.channels.mapTo(LinkedHashSet()) { it.channel }
        return ListSelection(if (hasAllOf(group)) channels - its else channels + its)
    }

    /** Those of [groups], each once, in the order of the list. */
    fun presentIn(groups: List<LiveGroup>): List<LiveChannel> {
        val found = LinkedHashMap<Channel, LiveChannel>()
        for (group in groups) for (line in group.channels) {
            if (found.size == channels.size) return found.values.toList()
            if (line.channel in channels) found.getOrPut(line.channel) { line }
        }
        return found.values.toList()
    }

    /**
     * The actions that hold for every channel ticked in [groups], [open] being the group that is: nothing is done to a part of them alone. The
     * rules of the TV.
     */
    fun actions(groups: List<LiveGroup>, open: String?): Set<SelectionAction> {
        val ticked = channelsIn(groups)
        if (ticked.isEmpty()) return emptySet()
        val favourites = groups.favourites().toHashSet()
        val here = groups.firstOrNull { it.key == open }
        val container = here?.container
        val own = here?.channels.orEmpty().mapTo(HashSet()) { it.channel }
        val areHere = ticked.all { it in own }
        return buildSet {
            add(SelectionAction.HIDE)
            if (areHere && here?.isOrdered == true && own.size > ticked.size) add(SelectionAction.MOVE)
            add(SelectionAction.ADD_TO_GROUP)
            if (areHere && container is PersonalGroup) add(SelectionAction.REMOVE_FROM_GROUP)
            add(if (ticked.all { it in favourites }) SelectionAction.REMOVE_FAVOURITES else SelectionAction.ADD_FAVOURITES)
        }
    }

    /** What [action] changes, whole or not at all; null when it needs to be told where first, or when nothing ticked is left. */
    fun gesture(action: SelectionAction, groups: List<LiveGroup>, open: String?): OrganizeGesture.Batch<Channel>? {
        val ticked = channelsIn(groups).ifEmpty { return null }
        val favourites = groups.favourites()
        return when (action) {
            SelectionAction.HIDE -> OrganizeGesture.HideAll(ticked.toSet(), emptySet())
            SelectionAction.ADD_FAVOURITES -> OrganizeGesture.AddFavourites(ticked - favourites.toHashSet())
            SelectionAction.REMOVE_FAVOURITES -> OrganizeGesture.RemoveFavourites(ticked.toSet())
            SelectionAction.REMOVE_FROM_GROUP -> open?.let { OrganizeGesture.RemoveAllFromGroup(it, ticked.toSet()) }
            SelectionAction.MOVE, SelectionAction.ADD_TO_GROUP -> null
        }
    }

    /** The groups of the viewer that lack one at least of those ticked. */
    fun groupsToJoin(groups: List<LiveGroup>): List<LiveGroup> {
        val ticked = channelsIn(groups)
        return groups.filter { it.container is PersonalGroup && !ticked.areIn(it) }
    }

    /** Those that [group] lacks join it. */
    fun joining(group: LiveGroup, groups: List<LiveGroup>): OrganizeGesture.AddAllToGroup<Channel> {
        val its = group.channels.mapTo(HashSet()) { it.channel }
        return OrganizeGesture.AddAllToGroup(group.key, channelsIn(groups).filterTo(LinkedHashSet()) { it !in its })
    }

    fun newGroup(groups: List<LiveGroup>): OrganizeGesture.NewGroupOf<Channel> = OrganizeGesture.NewGroupOf(channelsIn(groups).toSet())

    private fun channelsIn(groups: List<LiveGroup>): List<Channel> = presentIn(groups).map { it.channel }
}

private fun List<Channel>.areIn(group: LiveGroup): Boolean = group.channels.mapTo(HashSet()) { it.channel }.containsAll(this)

private fun List<LiveGroup>.favourites(): List<Channel> = firstOrNull { it.container == OrderContainer.Favourites }?.channels.orEmpty().map { it.channel }

private val LiveGroup.container: OrderContainer? get() = OrderContainer.decode(key)

/** Whether the viewer orders its channels: those watched last are in the order of the time. */
internal val LiveGroup.isOrdered: Boolean get() = container.let { it != null && it != OrderContainer.Recent }
