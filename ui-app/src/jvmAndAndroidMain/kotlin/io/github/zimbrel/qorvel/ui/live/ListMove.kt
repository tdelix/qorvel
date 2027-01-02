package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.ui.LiveChannel
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.LiveRow

/**
 * [moved], channels of the group with the key [group], or groups where that is null, being moved together to the row [to] among the [others], in the
 * order they had when the move began: a list made again meanwhile does not shift the rows under the finger. Nothing is written before [gesture].
 */
class ListMove private constructor(
    val group: String?,
    private val order: List<LiveRow>,
    val moved: List<LiveRow>,
    private val others: List<LiveRow>,
    /** The row of the first of them. */
    val to: Int,
) {
    /** The rows as they would be. Nothing is copied: a group may hold tens of thousands of channels. */
    val shown: List<LiveRow> = object : AbstractList<LiveRow>(), RandomAccess {
        override val size get() = order.size
        override fun get(index: Int) = when {
            index < to -> others[index]
            index < to + moved.size -> moved[index - to]
            else -> others[index - moved.size]
        }
    }

    val isFirst: Boolean get() = to == 0
    val isLast: Boolean get() = to == others.size

    fun isMoved(row: Int): Boolean = row in to..<to + moved.size

    fun to(row: Int) = ListMove(group, order, moved, others, row.coerceIn(0, others.size))
    fun first() = to(0)
    fun up() = to(to - 1)
    fun down() = to(to + 1)
    fun last() = to(others.size)

    fun hasChanged(): Boolean = moved.indices.any { order[to + it].id != moved[it].id }

    /** Whether all of them are still in their group, or among the [groups]: they are moved all or not at all. */
    fun isWholeIn(groups: List<LiveGroup>): Boolean = idsIn(groups).let { now -> moved.all { it.id in now } }

    /** Puts them between the nearest of the others that [groups] still has. */
    fun gesture(groups: List<LiveGroup>): OrganizeGesture.Batch<Channel> {
        val now = idsIn(groups)
        val after = (to - 1 downTo 0).firstNotNullOfOrNull { row -> others[row].takeIf { it.id in now } }
        val before = (to..others.lastIndex).firstNotNullOfOrNull { row -> others[row].takeIf { it.id in now } }
        return if (group == null) OrganizeGesture.MoveGroups(moved.map { (it as LiveGroup).key }, (after as LiveGroup?)?.key, (before as LiveGroup?)?.key)
        else OrganizeGesture.MoveChannels(group, moved.map { (it as LiveChannel).channel }, (after as LiveChannel?)?.channel, (before as LiveChannel?)?.channel)
    }

    private fun idsIn(groups: List<LiveGroup>): Set<Any> = rowsIn(groups).mapTo(HashSet()) { it.id }

    private fun rowsIn(groups: List<LiveGroup>): List<LiveRow> = if (group == null) groups else groups.firstOrNull { it.key == group }?.channels.orEmpty()

    companion object {
        /** [channels] of [group], put together where the first of them is; null when one is not in it, or when they are alone there. */
        fun of(group: LiveGroup, channels: Set<Channel>): ListMove? {
            return of(group.key, group.channels, channels)
        }

        /** The same of the groups of [groups] whose keys are [keys], among those they go with; null too when they do not all go together. */
        fun ofGroups(groups: List<LiveGroup>, keys: Set<String>): ListMove? {
            val first = groups.firstOrNull { it.key in keys } ?: return null
            return of(null, groups.filter { it.goesWith(first) }, keys)
        }

        private fun of(group: String?, order: List<LiveRow>, ids: Set<Any>): ListMove? {
            val (moved, others) = order.partition { it.id in ids }
            if (moved.isEmpty() || others.isEmpty() || moved.size != ids.size) return null
            return ListMove(group, order, moved, others, order.indexOfFirst { it.id in ids })
        }
    }
}

/** Where the lines being moved are held, with the row they would take: null once they are not. */
interface HoldsMove {
    var move: ListMove?
}

/** Whether the app made it, for it to be neither ticked, moved nor hidden: the favourites and the channels watched last. */
internal val LiveGroup.isComposed: Boolean get() = isRecent || key == OrderContainer.Favourites.encode()

/** Whether this group and [other] are ordered together, as on the TV: those of the viewer stay above the others, and the themes of a country under it. */
internal fun LiveGroup.goesWith(other: LiveGroup): Boolean {
    val (its, others) = OrderContainer.decode(key) to OrderContainer.decode(other.key)
    return !isComposed && !other.isComposed && (its is PersonalGroup) == (others is PersonalGroup) && (its as? CountryTheme)?.country == (others as? CountryTheme)?.country
}
