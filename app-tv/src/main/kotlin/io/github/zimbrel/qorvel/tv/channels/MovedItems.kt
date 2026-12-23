package io.github.zimbrel.qorvel.tv.channels

/** [items] with the one at [from] put at [to], without a copy: the remote moves a channel a place at a time, in a group that may hold tens of thousands. */
internal class MovedItems<T>(private val items: List<T>, private val from: Int, private val to: Int) : AbstractList<T>(), RandomAccess {
    override val size: Int get() = items.size

    override fun get(index: Int): T = items[
        when {
            index == to -> from
            index in from..<to -> index + 1
            index in (to + 1)..from -> index - 1
            else -> index
        },
    ]

    override fun indexOf(element: T): Int = when (val index = items.indexOf(element)) {
        from -> to
        in (from + 1)..to -> index - 1
        in to..<from -> index + 1
        else -> index
    }

    override fun contains(element: T): Boolean = items.contains(element)
}

/** This with [item] right after [after], or else before [before]; as it is when it has neither, or not [item]. */
internal fun <T> List<T>.moving(item: T, after: T?, before: T?): List<T> {
    val from = indexOf(item)
    if (from < 0) return this
    val low = after?.let(::indexOf) ?: -1
    val high = before?.let(::indexOf) ?: -1
    val to = when {
        low >= 0 -> if (low < from) low + 1 else low
        high >= 0 -> if (high > from) high - 1 else high
        else -> from
    }
    return if (to == from) this else MovedItems(this, from, to)
}
