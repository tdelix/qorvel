package io.github.zimbrel.qorvel.core.overlay

/** A line of the list: [channel] in the group [container]. */
data class ListLine(val container: OrderContainer, val channel: Channel)

/**
 * The channels of [groups] one under the other, as they are ordered; a channel of two groups, the favourites and its own for one,
 * has a line in each. Lines are made as they are read: a list may have tens of thousands, and a screen shows a few.
 */
class ListLines(private val groups: List<EffectiveGroup>) : AbstractList<ListLine>() {
    /** The first line after each group. */
    private val ends = IntArray(groups.size)

    override val size: Int

    init {
        var lines = 0
        groups.forEachIndexed { index, group ->
            lines += group.channels.size
            ends[index] = lines
        }
        size = lines
    }

    override fun get(index: Int): ListLine {
        val low = groupOf(index)
        val group = groups[low]
        return ListLine(group.container, group.channels[index - startOf(low)])
    }

    /** The place of the first line of the group at [group], or of the one that would follow when it has no channel. */
    fun startOf(group: Int): Int = ends[group] - groups[group].channels.size

    /** The place, among the groups, of the one the line at [index] is in. */
    fun groupOf(index: Int): Int {
        if (index !in indices) throw IndexOutOfBoundsException("$index of $size lines")
        var low = 0
        var high = ends.lastIndex
        while (low < high) {
            val middle = (low + high) / 2
            if (ends[middle] > index) high = middle else low = middle + 1
        }
        return low
    }
}
