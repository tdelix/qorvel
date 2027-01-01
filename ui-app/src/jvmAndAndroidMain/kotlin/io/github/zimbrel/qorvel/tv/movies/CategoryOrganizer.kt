package io.github.zimbrel.qorvel.tv.movies

import io.github.zimbrel.qorvel.core.overlay.CategoryArrangement
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.ProfileOverlay
import io.github.zimbrel.qorvel.core.overlay.TitleCategory
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.end
import io.github.zimbrel.qorvel.tv.organize.unlocked

/** Changes how a profile arranges the categories of one catalogue, each known by its key: kept as for the groups of channels. */
interface CategoryOrganizer {
    /** Whether the profile hid some of those that are there. */
    suspend fun hidesSome(): Boolean

    /** Hides those with the keys of [names], at once, each with the name its provider gives it. */
    suspend fun hide(names: Map<String, String>): GestureEnd

    /** Shows those with these [keys] again, at once. */
    suspend fun show(keys: Set<String>): GestureEnd

    /** Puts [key] between [after] and [before], as they show, null at the ends. */
    suspend fun move(key: String, after: String?, before: String?): GestureEnd
}

/**
 * That of the categories of [kind] of the source [sourceId], the same way whatever the screen.
 *
 * @param arrangement how the profile has them now.
 * @param all those its provider gives.
 * @param reading runs what only reads, and answers when that fails.
 * @param arrange runs what it is given on how the profile organises what it is shown, after the gestures before it, and to its end.
 */
fun categoryOrganizer(
    kind: TitleKind, sourceId: String, arrangement: suspend () -> CategoryArrangement, all: suspend () -> List<ReadCategory>, reading: suspend (read: suspend () -> Boolean) -> Boolean,
    arrange: suspend (write: suspend ProfileOverlay.() -> GestureEnd) -> GestureEnd,
): CategoryOrganizer = object : CategoryOrganizer {
    private fun category(key: String) = TitleCategory(kind, sourceId, key)

    override suspend fun hidesSome() = reading { arrangement().hidden.let { hidden -> hidden.isNotEmpty() && all().any { it.key in hidden } } }

    override suspend fun hide(names: Map<String, String>) = arrange { hide(names.mapKeys { category(it.key) }).end() }

    override suspend fun show(keys: Set<String>) = arrange { show(keys.map(::category)).unlocked() }

    override suspend fun move(key: String, after: String?, before: String?) = arrange {
        // Next to one that is gone meanwhile, there is no place to take.
        arrangement().placesBetween(all(), key, after, before)
            ?.let { places -> place(OrderContainer.TitleCategories(kind), places.mapKeys { category(it.key) }).end() } ?: GestureEnd.Failed
    }
}
