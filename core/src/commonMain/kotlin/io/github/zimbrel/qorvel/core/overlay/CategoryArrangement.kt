package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.sources.ReadCategory

/**
 * How a profile arranged the categories of the movies, or of the series, of one source: the keys of those it [hidden], and the [places] it
 * gave. One it never moved is where its provider has it among them, as a new one is.
 */
data class CategoryArrangement(val hidden: Set<String> = emptySet(), val places: Map<String, OrderPosition> = emptyMap()) {

    /** [categories] in the order of the profile, those it hid included. */
    fun sorted(categories: List<ReadCategory>): List<ReadCategory> =
        if (places.isEmpty()) categories else categories.sortedWith(compareBy<ReadCategory>({ placeOf(it) }, { places[it.key]?.deviceId.orEmpty() }, { it.order }))

    /**
     * What to write for the category [key] to come between [after] and [before], null at the ends of [categories]: its place, and those of
     * the next ones when they leave no room for it, by their keys. Null when one of the three is no longer there, or when the two are the
     * other way round.
     */
    fun placesBetween(categories: List<ReadCategory>, key: String, after: String?, before: String?): Map<String, String>? {
        val (moved, others) = sorted(categories).partition { it.key == key }
        if (moved.isEmpty()) return null
        val low = after?.let { wanted -> others.firstOrNull { it.key == wanted }?.let(::placeOf) ?: return null }
        val next = if (before == null) emptyList() else others.dropWhile { it.key != before }.ifEmpty { return null }
        val keys = FractionalIndex.placesAfter(low) { rank -> next.getOrNull(rank)?.let(::placeOf) } ?: return null
        return (moved + next).map { it.key }.zip(keys).toMap()
    }

    private fun placeOf(category: ReadCategory): String = places[category.key]?.key ?: DefaultPosition.category(category.order)
}
