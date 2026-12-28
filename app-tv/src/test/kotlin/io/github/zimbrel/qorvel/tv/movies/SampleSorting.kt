package io.github.zimbrel.qorvel.tv.movies

import io.github.zimbrel.qorvel.core.db.MoviePage
import io.github.zimbrel.qorvel.core.movies.ShownSort
import io.github.zimbrel.qorvel.core.movies.TitleOrder
import io.github.zimbrel.qorvel.core.movies.TitleSort
import io.github.zimbrel.qorvel.core.movies.TitleSorting
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow

/** Sorts fictive titles whose place in their list is that of their provider: the last one was added last, and came out first. */
internal class SampleSorting(first: TitleSort = TitleSort(TitleOrder.ADDED), offered: List<TitleOrder> = TitleOrder.entries) {
    val shown = MutableStateFlow(ShownSort(first, offered))
    var canKeep = true

    /** What the whole list waits for, once its first titles are there. */
    var rest: CompletableDeferred<Unit>? = null
    val sorting = TitleSorting(shown) { sort -> canKeep.also { if (it) shown.value = shown.value.copy(inUse = sort) } }

    /** The [firstOnes] of [titles], then all of them, as the app reads them. */
    fun pages(titles: List<MovieEntry>, firstOnes: Int = 60): Flow<MoviePage> = flow {
        val sort = shown.value.inUse
        val sorted = when (sort.order) {
            TitleOrder.ADDED -> titles.asReversed()
            TitleOrder.NAME -> titles.sortedBy { it.name }.let { if (sort.isReversed) it.asReversed() else it }
            TitleOrder.YEAR -> if (sort.isReversed) titles.asReversed() else titles
            TitleOrder.RATING -> titles.sortedBy { it.key.hashCode() }
            TitleOrder.PROVIDER -> titles
        }
        if (sorted.size > firstOnes) emit(MoviePage(sorted.take(firstOnes), isWhole = false, sort)).also { rest?.await() }
        emit(MoviePage(sorted, isWhole = true, sort))
    }
}
