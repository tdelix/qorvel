package io.github.zimbrel.qorvel.tv.organize

import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.tv.channels.ChannelGroup

/**
 * What is ticked to be acted on at once: [channels] wherever they show, [groups] by their key, and [countries] folded, which stand
 * for all their themes. Something that leaves the list stays ticked: it counts again once it is back.
 */
data class Selection<C : Any>(
    val channels: Set<C> = emptySet(),
    val groups: Set<String> = emptySet(),
    val countries: Set<Country> = emptySet(),
) {
    /** What of it is in [groups], those of the ranking shown. */
    fun presentIn(groups: List<ChannelGroup<C>>, isListed: (C) -> Boolean = groups.listed()): SelectionCount {
        val channelCount = if (channels.isEmpty()) 0 else channels.count(isListed)
        val groupCount = if (this.groups.isEmpty() && countries.isEmpty()) 0 else {
            groups.count { it.key in this.groups } + groups.mapNotNullTo(HashSet()) { it.country }.count { it in countries }
        }
        return SelectionCount(channelCount, groupCount)
    }

    fun toggled(channel: C) = copy(channels = channels.toggled(channel))

    fun toggledGroup(key: String) = copy(groups = groups.toggled(key))

    fun toggledCountry(country: Country) = copy(countries = countries.toggled(country))
}

/** How many [channels] and [groups], countries folded included, are ticked and in the list. */
data class SelectionCount(val channels: Int, val groups: Int) {
    val total get() = channels + groups
}

internal fun <T> Set<T>.toggled(item: T): Set<T> = if (item in this) this - item else this + item

/** Whether a channel is in one of these groups, the set made once. */
internal fun <C : Any> List<ChannelGroup<C>>.listed(): (C) -> Boolean {
    val all by lazy { flatMapTo(HashSet()) { it.channels } }
    return { it in all }
}

/** What can be done to the whole selection at once. */
enum class BatchAction : MenuEntry { REMOVE_FROM_RECENT, HIDE, MOVE, ADD_TO_GROUP, ADD_TO_PLAYLIST, REMOVE_FROM_GROUP, ADD_FAVOURITES, REMOVE_FAVOURITES }

/** What the panel of the selection offers beside the actions. */
enum class SelectionEntry : MenuEntry {
    SELECT_ALL_IN_GROUP,
    UNSELECT_ALL,
    END_SELECTION,

    /** This one and the next are of the hidden items alone. */
    SHOW_AGAIN,
    SELECT_ALL,
}

/**
 * The actions that hold for every item of [selection] present in [groups]: nothing is done to a part of it alone. [here] is the group the remote is in,
 * for the moves within a group and for leaving a personal group or that of the channels watched last; [isListed] whether a channel is in the list.
 */
fun <C : Any> batchActions(
    selection: Selection<C>,
    groups: List<ChannelGroup<C>>,
    here: ChannelGroup<C>?,
    isListed: (C) -> Boolean = groups.listed(),
): List<BatchAction> {
    val channels = selection.channels.filter(isListed)
    val ticked = groups.filter { it.key in selection.groups && !it.isComposed }
    val countries = groups.mapNotNullTo(HashSet()) { it.country }.filter { it in selection.countries }
    val hasGroups = ticked.isNotEmpty() || countries.isNotEmpty()
    val personal = ticked.count { it.personal }
    return when {
        channels.isEmpty() && !hasGroups -> emptyList()
        personal > 0 && (channels.isNotEmpty() || countries.isNotEmpty() || personal < ticked.size) -> emptyList()
        personal > 0 -> listOf(BatchAction.MOVE)
        hasGroups && channels.isNotEmpty() -> listOf(BatchAction.HIDE)
        hasGroups -> listOfNotNull(BatchAction.HIDE, BatchAction.MOVE.takeIf { countries.isEmpty() && ticked.map { it.country }.distinct().size == 1 })
        else -> {
            // The groups of the list look their channels up without a copy.
            val favourites = groups.firstOrNull { it.favourites }?.channels.orEmpty()
            val inHere = here?.channels.orEmpty()
            listOfNotNull(
                BatchAction.REMOVE_FROM_RECENT.takeIf { here?.recent == true && channels.all { it in inHere } },
                BatchAction.HIDE,
                // Those watched last are in the order of the time.
                BatchAction.MOVE.takeIf { here?.recent != true && here?.playlist != true && channels.all { it in inHere } },
                BatchAction.ADD_TO_GROUP,
                BatchAction.ADD_TO_PLAYLIST,
                BatchAction.REMOVE_FROM_GROUP.takeIf { here?.personal == true && channels.all { it in inHere } },
                BatchAction.ADD_FAVOURITES.takeIf { channels.any { it !in favourites } },
                BatchAction.REMOVE_FAVOURITES.takeIf { channels.all { it in favourites } },
            )
        }
    }
}
