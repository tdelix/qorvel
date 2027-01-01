package io.github.zimbrel.qorvel.ui.movies

import io.github.zimbrel.qorvel.core.classify.MovieTitles
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.movies.TitleSort
import io.github.zimbrel.qorvel.core.movies.TitleSorting
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.core.sources.MovieDetails
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.movies.CategoryOrganizer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * A movie of one of the sources; or a series, for the screens that show both the same way.
 *
 * @param seriesKey the key of the series this is an episode of, null for any other: an episode plays as a movie does.
 */
data class MovieTitle(val sourceId: String, val entry: MovieEntry, val seriesKey: String? = null) {
    /** Its name as it is shown. */
    val title: String = MovieTitles.shown(entry.name)
}

/** Puts back what was taken out; false when it could not be. */
typealias TakeBack = suspend () -> Boolean

/** A movie the profile began, and where it stopped it. */
data class BegunTitle(val movie: MovieTitle, val resume: MovieResume)

/**
 * A category of a source; [key] is null for its movies without one, [name] then too.
 *
 * @param source the name of the source, where several of them have movies.
 */
data class MovieCategory(val sourceId: String, val key: String?, val name: String?, val source: String? = null)

/** What is to be said of the catalogues beside what they hold. */
enum class MoviesNotice {
    /** Nothing is there yet, and it is being read. */
    LOADING,

    /** Some of it is there, the rest is being read. */
    COMING,

    /** Nothing could be read. */
    FAILED,

    /** Some of it is there, the rest could not be read. */
    REST_FAILED,

    /** The sources have no movie to show. */
    EMPTY,

    /** No source is of a kind that has movies, or there is none at all. */
    UNSUPPORTED,
}

/**
 * The categories to show, in their order. [stored] changes each time more can be read of them, [replaced] each time a newer catalogue took the
 * place of one of theirs.
 */
data class MoviesShown(val categories: List<MovieCategory>, val notice: MoviesNotice? = null, val stored: Int = 0, val replaced: Int = 0)

/** What a text finds; not [isRead], a catalogue was never read and what it holds is not known. */
data class FoundMovies(val movies: List<MovieTitle>, val isRead: Boolean = true)

/**
 * What the screens of the movies ask of the app, for one viewer. All of it is local but [shown], which has the catalogues read when it is
 * time to, and [detailsOf], one request for the sheet that is open.
 *
 * @param shown collected again, it asks again for what could not be read.
 * @param inCategory the movies of a category by the sort given, by name without one; the first ones alone when their number is given.
 * @param begun those the viewer began, the last one first, then each time that changes.
 * @param detailsOf null when its provider tells nothing, or cannot be asked now.
 * @param finder looks for movies by their names, null when there is none to find; it keeps the names, and goes with the screen that asked for it.
 * @param sources the identifiers of the sources there are: a title of another one is gone.
 * @param leaveBegun takes a title out of [begun], null where that is not offered, and gives what puts it back, null when nothing was done.
 * @param missed where another device stopped a movie, heard of too late to go on from there, then each time that changes.
 * @param sorting how the categories are sorted, null where nothing is to be: those begun and those found keep their own order.
 * @param names those of the sources that have titles, by their identifiers, where there are several of them, then each time that changes.
 * @param lists the favourites and the playlists of the viewer, null where there are none to make.
 * @param organizerOf what arranges the categories of a source, null where that is not offered.
 * @param hidesSome whether the viewer hid categories that are there, whichever their source.
 */
class MoviesSource(
    val shown: Flow<MoviesShown>,
    val inCategory: suspend (category: MovieCategory, first: Int?, sort: TitleSort?) -> List<MovieTitle>,
    val begun: Flow<List<BegunTitle>>,
    val detailsOf: suspend (movie: MovieTitle) -> MovieDetails?,
    val finder: () -> suspend (query: SearchQuery, count: Int) -> FoundMovies?,
    val sources: Flow<Set<String>>,
    val leaveBegun: (suspend (MovieTitle) -> TakeBack?)? = null,
    val sorting: TitleSorting? = null,
    val missed: (movie: MovieTitle) -> Flow<MovieResume?> = { flowOf(null) },
    val names: Flow<Map<String, String>> = flowOf(emptyMap()),
    val lists: OwnTitles? = null,
    val organizerOf: (sourceId: String) -> CategoryOrganizer? = { null },
    val hidesSome: suspend () -> Boolean = { false },
)
