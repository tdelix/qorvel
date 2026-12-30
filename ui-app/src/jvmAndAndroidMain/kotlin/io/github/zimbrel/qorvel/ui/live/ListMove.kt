package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.ui.LiveChannel
import io.github.zimbrel.qorvel.ui.LiveGroup

/**
 * [moved], channels of the group with the key [group], being moved together to the row [to] among the [others], in the order the group had when
 * the move began: a list made again meanwhile does not shift the rows under the finger. Nothing is written before [gesture].
 */
class ListMove private constructor(
    val group: String,
    private val order: List<LiveChannel>,
    val moved: List<LiveChannel>,
    private val others: List<LiveChannel>,
    /** The row of the first of them. */
    val to: Int,
) {
    /** The group as it would be. Nothing is copied: a group may hold tens of thousands of channels. */
    val shown: List<LiveChannel> = object : AbstractList<LiveChannel>(), RandomAccess {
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

    fun hasChanged(): Boolean = moved.indices.any { order[to + it].channel != moved[it].channel }

    /** Whether all of them are still in their group, in [groups]: they are moved all or not at all. */
    fun isWholeIn(groups: List<LiveGroup>): Boolean = channelsIn(groups).let { now -> moved.all { it.channel in now } }

    /** Puts them between the nearest of the others that [groups] still has. */
    fun gesture(groups: List<LiveGroup>): OrganizeGesture.MoveChannels<Channel> {
        val now = channelsIn(groups)
        return OrganizeGesture.MoveChannels(
            group, moved.map { it.channel },
            after = (to - 1 downTo 0).firstNotNullOfOrNull { row -> others[row].channel.takeIf { it in now } },
            before = (to..others.lastIndex).firstNotNullOfOrNull { row -> others[row].channel.takeIf { it in now } },
        )
    }

    private fun channelsIn(groups: List<LiveGroup>): Set<Channel> = groups.firstOrNull { it.key == group }?.channels.orEmpty().mapTo(HashSet()) { it.channel }

    companion object {
        /** [channels] of [group], put together where the first of them is; null when one is not in it, or when they are alone there. */
        fun of(group: LiveGroup, channels: Set<Channel>): ListMove? {
            val (moved, others) = group.channels.partition { it.channel in channels }
            if (moved.isEmpty() || others.isEmpty() || moved.size != channels.size) return null
            return ListMove(group.key, group.channels, moved, others, group.channels.indexOfFirst { it.channel in channels })
        }
    }
}
