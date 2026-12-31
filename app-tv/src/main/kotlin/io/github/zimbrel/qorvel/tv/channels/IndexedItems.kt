package io.github.zimbrel.qorvel.tv.channels

/**
 * A list that finds the place of an item without going through the others: the remote asks for it at each key, in a group that may
 * hold tens of thousands of channels. A table of places rather than a map, whose entries would weigh more than the list itself.
 */
internal class IndexedItems<T : Any>(private val items: List<T>) : AbstractList<T>(), RandomAccess {
    /** Places plus one, 0 where there is none; a power of two at least twice as long as the list, so that searches stay short. */
    private val places = IntArray(Integer.highestOneBit(items.size.coerceAtLeast(1)) * 4)

    init {
        items.forEachIndexed { index, item ->
            val slot = slotOf(item)
            if (places[slot] == 0) places[slot] = index + 1
        }
    }

    override val size: Int get() = items.size

    override fun get(index: Int): T = items[index]

    override fun indexOf(element: T): Int = places[slotOf(element)] - 1

    override fun contains(element: T): Boolean = indexOf(element) >= 0

    /** The slot of [item], or the free one it would take. */
    private fun slotOf(item: T): Int {
        // Spread first: the hashes of numbered keys follow one another, and would fill the table in long runs.
        val hash = item.hashCode() * SPREAD
        var slot = (hash xor (hash ushr 16)) and places.lastIndex
        while (places[slot] != 0 && items[places[slot] - 1] != item) slot = (slot + 1) and places.lastIndex
        return slot
    }

    private companion object {
        /** 2^32 over the golden ratio. */
        const val SPREAD = -0x61c88647
    }
}
