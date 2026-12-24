package io.github.zimbrel.qorvel.core.overlay

/** The positions to write for the lists that a profile makes and for their channels, `keyOf` telling the one each has, null without one. */
object PlaylistOrder {
    /** What to write for [moved], of [all], to come right after [after], or before [before] where it is null, at the end without either; null when it cannot be. */
    fun <T : Any> between(all: List<T>, moved: List<T>, after: T?, before: T?, keyOf: (T) -> String?): Map<T, String>? {
        val rest = all - moved.toSet()
        if (!all.containsAll(moved) || listOfNotNull(after, before).any { it !in rest }) return null
        val low = after?.let(rest::indexOf)
        val high = before?.let(rest::indexOf)
        if (low != null && high != null && low >= high) return null
        val at = low?.plus(1) ?: high ?: rest.size
        return keys(rest.take(at), moved, rest.drop(at), last = null, keyOf)
    }

    /**
     * The keys to write for [added] to come after [after] and before [before]: theirs, and those of the next ones where there is no room. Every one of
     * them has another key when one has none, which would come last whatever is added. [last] is a key that those at the end are to come after as well.
     */
    fun <T> keys(after: List<T>, added: List<T>, before: List<T> = emptyList(), last: String? = null, keyOf: (T) -> String?): Map<T, String> {
        val following = added + before
        if ((after + before).all { keyOf(it) != null }) {
            val low = listOfNotNull(after.lastOrNull()?.let(keyOf), last).maxOrNull()
            FractionalIndex.placesAfter(low, added.size) { rank -> before.getOrNull(rank)?.let(keyOf) }?.let { return following.zip(it).toMap() }
        }
        val whole = after + following
        return whole.zip(FractionalIndex.spread(null, null, whole.size)).toMap()
    }
}
