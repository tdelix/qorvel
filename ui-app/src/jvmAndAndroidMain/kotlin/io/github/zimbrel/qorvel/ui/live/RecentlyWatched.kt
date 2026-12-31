package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveList
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.RecentChannels
import io.github.zimbrel.qorvel.tv.RecentOrder
import io.github.zimbrel.qorvel.ui.LiveGroup
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update

/**
 * The channels each profile watched last, in one order for the list, the guide and the zap. It is [readAgain] as the list or the guide opens, and
 * kept in between: what plays beside the list counts as watched meanwhile, and no line is to move under the finger. As long as there was none, there
 * is nothing to keep in place: the first one watched shows at once.
 *
 * @param latest what a profile watched, the last one first; [removed] what it took out of them.
 */
internal class RecentlyWatched(private val latest: (profileId: String) -> Flow<List<Channel>>, private val removed: (profileId: String) -> Flow<Set<Channel>>) {
    private class Kept(val order: RecentOrder, var opening: Int, var isEmpty: Boolean)

    private val openings = MutableStateFlow(0)
    private val kept = HashMap<String, Kept>()

    fun readAgain() = openings.update { it + 1 }

    fun follow(profileId: String): Flow<List<Channel>> =
        combine(openings, latest(profileId), removed(profileId)) { opening, latest, removed -> at(profileId, opening, latest, removed) }.distinctUntilChanged()

    /** Those who follow it are told one after the other: the first one told of an opening reads the order again, for all. */
    @Synchronized
    private fun at(profileId: String, opening: Int, latest: List<Channel>, removed: Set<Channel>): List<Channel> {
        val its = kept.getOrPut(profileId) { Kept(RecentOrder(latest), opening, latest.isEmpty()) }
        if (opening > its.opening || its.isEmpty) {
            its.opening = maxOf(its.opening, opening)
            its.order.at(isBrowsing = false, latest, removed)
        }
        its.isEmpty = latest.isEmpty()
        return its.order.at(isBrowsing = true, latest, removed)
    }
}

/** This list with the group of those of [latest] it shows, where the TV has it: right after the favourites. */
internal fun EffectiveList.withRecent(latest: List<Channel>): EffectiveList {
    val recent = RecentChannels.group(latest, channels) ?: return this
    return EffectiveList(groups.with(recent) { it.container == OrderContainer.Favourites }, channels, isCurrent, readAt, showsNumbers, playlists)
}

/** The same of groups whose lines are made already, [recent] being null where there is none. */
internal fun List<LiveGroup>.withRecent(recent: LiveGroup?): List<LiveGroup> = if (recent == null) this else with(recent) { it.key == OrderContainer.Favourites.encode() }

private fun <G> List<G>.with(recent: G, isFavourites: (G) -> Boolean): List<G> {
    val at = if (firstOrNull()?.let(isFavourites) == true) 1 else 0
    return toMutableList().apply { add(at, recent) }
}
