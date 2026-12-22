package io.github.zimbrel.qorvel.tv.movies

import androidx.compose.runtime.staticCompositionLocalOf
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.movies_cannot_move
import io.github.zimbrel.qorvel.resources.movies_count
import io.github.zimbrel.qorvel.resources.movies_empty
import io.github.zimbrel.qorvel.resources.movies_failed
import io.github.zimbrel.qorvel.resources.movies_help
import io.github.zimbrel.qorvel.resources.movies_list_empty
import io.github.zimbrel.qorvel.resources.movies_loading
import io.github.zimbrel.qorvel.resources.movies_more_arrived
import io.github.zimbrel.qorvel.resources.movies_more_coming
import io.github.zimbrel.qorvel.resources.movies_not_found
import io.github.zimbrel.qorvel.resources.movies_open_failed
import io.github.zimbrel.qorvel.resources.movies_opening
import io.github.zimbrel.qorvel.resources.movies_rest_failed
import io.github.zimbrel.qorvel.resources.movies_search
import io.github.zimbrel.qorvel.resources.movies_show
import io.github.zimbrel.qorvel.resources.movies_stopped_at
import io.github.zimbrel.qorvel.resources.movies_unsupported
import io.github.zimbrel.qorvel.resources.series_cannot_move
import io.github.zimbrel.qorvel.resources.series_count
import io.github.zimbrel.qorvel.resources.series_empty
import io.github.zimbrel.qorvel.resources.series_failed
import io.github.zimbrel.qorvel.resources.series_help
import io.github.zimbrel.qorvel.resources.series_list_empty
import io.github.zimbrel.qorvel.resources.series_loading
import io.github.zimbrel.qorvel.resources.series_more_arrived
import io.github.zimbrel.qorvel.resources.series_more_coming
import io.github.zimbrel.qorvel.resources.series_not_found
import io.github.zimbrel.qorvel.resources.series_open_failed
import io.github.zimbrel.qorvel.resources.series_opening
import io.github.zimbrel.qorvel.resources.series_rest_failed
import io.github.zimbrel.qorvel.resources.series_search
import io.github.zimbrel.qorvel.resources.series_show
import io.github.zimbrel.qorvel.resources.series_stopped_at
import io.github.zimbrel.qorvel.resources.series_unsupported
import org.jetbrains.compose.resources.PluralStringResource
import org.jetbrains.compose.resources.StringResource

/** What the screens of a catalogue say of its titles, movies or series. What does not name them is not here. */
internal class CatalogueWords(
    val loading: StringResource,
    val empty: StringResource,
    val failed: StringResource,
    val unsupported: StringResource,
    val search: StringResource,
    val show: StringResource,
    val help: StringResource,
    val count: PluralStringResource,
    val stoppedAt: StringResource,
    val listEmpty: StringResource,
    val notFound: StringResource,
    val moreArrived: StringResource,
    val moreComing: StringResource,
    val restFailed: StringResource,
    val opening: StringResource,
    val openFailed: StringResource,
    val cannotMove: StringResource,
) {
    companion object {
        val MOVIES = CatalogueWords(
            loading = Res.string.movies_loading,
            empty = Res.string.movies_empty,
            failed = Res.string.movies_failed,
            unsupported = Res.string.movies_unsupported,
            search = Res.string.movies_search,
            show = Res.string.movies_show,
            help = Res.string.movies_help,
            count = Res.plurals.movies_count,
            stoppedAt = Res.string.movies_stopped_at,
            listEmpty = Res.string.movies_list_empty,
            notFound = Res.string.movies_not_found,
            moreArrived = Res.string.movies_more_arrived,
            moreComing = Res.string.movies_more_coming,
            restFailed = Res.string.movies_rest_failed,
            opening = Res.string.movies_opening,
            openFailed = Res.string.movies_open_failed,
            cannotMove = Res.string.movies_cannot_move,
        )

        val SERIES = CatalogueWords(
            loading = Res.string.series_loading,
            empty = Res.string.series_empty,
            failed = Res.string.series_failed,
            unsupported = Res.string.series_unsupported,
            search = Res.string.series_search,
            show = Res.string.series_show,
            help = Res.string.series_help,
            count = Res.plurals.series_count,
            stoppedAt = Res.string.series_stopped_at,
            listEmpty = Res.string.series_list_empty,
            notFound = Res.string.series_not_found,
            moreArrived = Res.string.series_more_arrived,
            moreComing = Res.string.series_more_coming,
            restFailed = Res.string.series_rest_failed,
            opening = Res.string.series_opening,
            openFailed = Res.string.series_open_failed,
            cannotMove = Res.string.series_cannot_move,
        )
    }
}

internal val LocalCatalogueWords = staticCompositionLocalOf { CatalogueWords.MOVIES }
