package io.github.zimbrel.qorvel.tv.live

/**
 * The channel a zap goes to from [current] in [channels], the ring of the group it plays in: the next one, or the previous one, round the
 * ends. Where [current] is gone from the list (hidden, refreshed away), [row] is the place it last had there and the zap goes on from it;
 * without one, it goes to either end. Null when there is no other channel to go to.
 */
fun <C : Any> neighbour(channels: List<C>, current: C, forward: Boolean, row: Int? = null): C? {
    if (channels.isEmpty()) return null
    val at = channels.indexOf(current)
    val index = when {
        at >= 0 -> (at + if (forward) 1 else -1).mod(channels.size)
        row != null -> (if (forward) row else row - 1).mod(channels.size)
        else -> if (forward) 0 else channels.lastIndex
    }
    return channels[index].takeIf { it != current }
}
