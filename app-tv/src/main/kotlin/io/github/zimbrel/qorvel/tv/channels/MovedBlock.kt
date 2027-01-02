package io.github.zimbrel.qorvel.tv.channels

/**
 * [items] with those at [block], places in increasing order, taken out and put together at [to], in their order, among the others: the
 * remote moves hundreds of ticked channels a place at a time, in a group that may hold tens of thousands. Nothing is copied; a place is
 * found by a binary search in [block].
 */
internal class MovedBlock<T> private constructor(private val items: List<T>, private val block: IntArray, private val to: Int) : AbstractList<T>(), RandomAccess {
    override val size: Int get() = items.size

    override fun get(index: Int): T {
        if (index in to..<to + block.size) return items[block[index - to]]
        return items[placeOfOther(if (index < to) index else index - block.size)]
    }

    override fun indexOf(element: T): Int {
        val index = items.indexOf(element)
        if (index < 0) return -1
        val inBlock = block.binarySearch(index)
        if (inBlock >= 0) return to + inBlock
        // Those of the block before it.
        val rank = index - (-inBlock - 1)
        return if (rank < to) rank else rank + block.size
    }

    override fun contains(element: T): Boolean = items.contains(element)

    /** The place in [items] of the one at [rank] among those out of the block. */
    private fun placeOfOther(rank: Int): Int {
        // The first of the block with more of the others before it than rank: block[m] - m others come before block[m].
        var low = 0
        var high = block.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (block[middle] - middle <= rank) low = middle + 1 else high = middle
        }
        return rank + low
    }

    companion object {
        /** [items] with those at [block], any order, put together at [to] among the others, which is within `0..items.size - block.size`. */
        fun <T> at(items: List<T>, block: Collection<Int>, to: Int): MovedBlock<T> {
            val places = block.toIntArray().apply { sort() }
            require(to in 0..items.size - places.size) { "Out of the list" }
            return MovedBlock(items, places, to)
        }

        /** [items] with [moved] together right after [after], else before [before], else at the start; as it is without any of [moved] in it. */
        fun <T> of(items: List<T>, moved: Collection<T>, after: T?, before: T?): List<T> {
            val set = moved.toHashSet()
            val places = items.indices.filter { items[it] in set }.toIntArray()
            if (places.isEmpty()) return items
            fun rank(of: T): Int? = items.indexOf(of).takeIf { it >= 0 && places.binarySearch(it) < 0 }?.let { index -> index - (-places.binarySearch(index) - 1) }
            val to = after?.let { rank(it)?.plus(1) } ?: before?.let(::rank) ?: 0
            return MovedBlock(items, places, to)
        }
    }
}
