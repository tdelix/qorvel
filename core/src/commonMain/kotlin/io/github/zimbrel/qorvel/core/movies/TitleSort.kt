package io.github.zimbrel.qorvel.core.movies

import kotlinx.coroutines.flow.Flow

/** What the titles of a category can be sorted by, as they are offered one after the other. [hasTwoWays] when they can also go the other way round. */
enum class TitleOrder(internal val key: String, val hasTwoWays: Boolean = false) {
    /** The latest first. */
    ADDED("added"),

    /** From A to Z, or back. */
    NAME("name", hasTwoWays = true),

    /** The latest first, or the oldest. */
    YEAR("year", hasTwoWays = true),

    /** The best first. */
    RATING("rating"),

    /** As the provider lists them, which a catalogue that was read before it was kept does not tell. */
    PROVIDER("provider"),
    ;

    /** Whether every catalogue can be sorted by it, whatever its provider tells. */
    val isAlwaysThere: Boolean get() = this == NAME
}

/** How titles are sorted: by [order], [isReversed] when it is the other way round. A title without what they are sorted by comes last, both ways. */
data class TitleSort(val order: TitleOrder, val isReversed: Boolean = false) {

    /** What choosing [next] leads to: the same once more goes the other way round, where it has one. */
    fun choosing(next: TitleOrder): TitleSort = if (next == order && next.hasTwoWays) copy(isReversed = !isReversed) else TitleSort(next)

    internal fun encode(): String = if (isReversed) order.key + REVERSED else order.key

    companion object {
        val BY_NAME = TitleSort(TitleOrder.NAME)
        private const val REVERSED = ":reversed"

        /** Null for what no version wrote. */
        internal fun decode(text: String): TitleSort? {
            val order = TitleOrder.entries.firstOrNull { it.key == text.removeSuffix(REVERSED) } ?: return null
            return TitleSort(order, isReversed = order.hasTwoWays && text.endsWith(REVERSED))
        }
    }
}

/** The sort [inUse], and the orders that are [offered]. */
data class ShownSort(val inUse: TitleSort, val offered: List<TitleOrder>) {
    companion object {
        /**
         * What becomes of the sort a viewer has [chosen], null for none, where the catalogue can also be sorted by [sortable]. One that is not offered here
         * gives way to that of the start, and is found again where it is.
         */
        fun of(chosen: TitleSort?, sortable: Set<TitleOrder>): ShownSort {
            val offered = TitleOrder.entries.filter { it.isAlwaysThere || it in sortable }
            val start = if (TitleOrder.ADDED in offered) TitleSort(TitleOrder.ADDED) else TitleSort.BY_NAME
            return ShownSort(chosen?.takeIf { it.order in offered } ?: start, offered)
        }
    }
}

/**
 * How the titles of a catalogue are sorted for a viewer.
 *
 * @param shown now, then each time it changes.
 * @param choose keeps another sort; false when it could not be.
 */
class TitleSorting(val shown: Flow<ShownSort>, val choose: suspend (TitleSort) -> Boolean)
