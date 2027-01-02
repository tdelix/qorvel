package io.github.zimbrel.qorvel.tv.ui.text

import io.github.zimbrel.qorvel.core.movies.TitleOrder
import io.github.zimbrel.qorvel.core.movies.TitleSort
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.movies_sort_rating
import io.github.zimbrel.qorvel.resources.series_sort_added_about
import io.github.zimbrel.qorvel.resources.series_sort_rating
import io.github.zimbrel.qorvel.resources.titles_sort_a_to_z
import io.github.zimbrel.qorvel.resources.titles_sort_added
import io.github.zimbrel.qorvel.resources.titles_sort_name
import io.github.zimbrel.qorvel.resources.titles_sort_newest
import io.github.zimbrel.qorvel.resources.titles_sort_oldest
import io.github.zimbrel.qorvel.resources.titles_sort_provider
import io.github.zimbrel.qorvel.resources.titles_sort_year
import io.github.zimbrel.qorvel.resources.titles_sort_z_to_a
import org.jetbrains.compose.resources.StringResource

/** What the viewer is told a list of titles of [kind] is sorted by, on every device. */
fun TitleOrder.label(kind: TitleKind): StringResource = when (this) {
    TitleOrder.ADDED -> Res.string.titles_sort_added
    TitleOrder.NAME -> Res.string.titles_sort_name
    TitleOrder.YEAR -> Res.string.titles_sort_year
    TitleOrder.RATING -> if (kind == TitleKind.MOVIES) Res.string.movies_sort_rating else Res.string.series_sort_rating
    TitleOrder.PROVIDER -> Res.string.titles_sort_provider
}

/** What is to be known of an order that has a single way, where a list of titles of [kind] has its own idea of it; null for nothing. */
fun TitleOrder.about(kind: TitleKind): StringResource? = if (this == TitleOrder.ADDED && kind == TitleKind.SERIES) Res.string.series_sort_added_about else null

/** Which way round it goes, null for what has one way only. */
val TitleSort.way: StringResource?
    get() = when (order) {
        TitleOrder.NAME -> if (isReversed) Res.string.titles_sort_z_to_a else Res.string.titles_sort_a_to_z
        TitleOrder.YEAR -> if (isReversed) Res.string.titles_sort_oldest else Res.string.titles_sort_newest
        TitleOrder.ADDED, TitleOrder.RATING, TitleOrder.PROVIDER -> null
    }
