package io.github.zimbrel.qorvel.tv.series

import io.github.zimbrel.qorvel.core.db.BegunMovie
import io.github.zimbrel.qorvel.core.db.MoviePage
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.movies.TitleSorting
import io.github.zimbrel.qorvel.core.series.SeriesEpisodes
import io.github.zimbrel.qorvel.core.sources.MovieDetails
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.movies.CatalogueState
import io.github.zimbrel.qorvel.tv.movies.CategoryOrganizer
import io.github.zimbrel.qorvel.tv.movies.MovieCategory
import io.github.zimbrel.qorvel.tv.movies.OwnLists
import io.github.zimbrel.qorvel.tv.movies.MoviePlayerSource
import io.github.zimbrel.qorvel.tv.movies.MoviePosters
import io.github.zimbrel.qorvel.tv.movies.TakeBack
import io.github.zimbrel.qorvel.tv.movies.TitlesSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * What the screen of the series asks of the app.
 *
 * @param begun with where the last episode of each stopped: at its start for one that was seen to its end.
 * @param episodes those of a series, asked of its provider if they are due as this is collected; `isAskedAgain` when the viewer asks for them after a failure.
 * @param resumes where the profile in use stopped them, by their keys, then each time that changes.
 * @param seen the keys of those it saw to their end, then each time that changes: one it resumes since may be among them.
 * @param last the key of the one it watched last, null when it watched none.
 * @param imageOf where the image of an episode is, given by its key, as [posters] for that of a series.
 * @param summaryOf what the provider told of a series, null for nothing.
 * @param missed the episode that another device stopped, heard of too late to go on from there, then each time that changes.
 * @param player what plays an episode of a series, given as a movie.
 */
class SeriesTitles(
    override val catalogue: Flow<CatalogueState>,
    override val categories: suspend () -> List<MovieCategory>,
    override val inCategory: (key: String?, onlyFirst: Boolean) -> Flow<MoviePage>,
    override val begun: Flow<List<BegunMovie>>,
    override val posters: MoviePosters,
    val episodes: (series: MovieEntry, isAskedAgain: Boolean) -> Flow<SeriesEpisodes.Known>,
    val resumes: (series: MovieEntry) -> Flow<Map<String, MovieResume>>,
    val seen: (series: MovieEntry) -> Flow<Set<String>>,
    val last: suspend (series: MovieEntry) -> String?,
    val imageOf: suspend (series: MovieEntry, key: String) -> Logo?,
    val summaryOf: suspend (series: MovieEntry) -> String?,
    val player: (series: MovieEntry) -> MoviePlayerSource,
    override val leaveBegun: suspend (series: MovieEntry) -> TakeBack? = { null },
    override val organizer: CategoryOrganizer? = null,
    override val lists: OwnLists? = null,
    override val sorting: TitleSorting? = null,
    val missed: (series: MovieEntry) -> Flow<MissedEpisode?> = { flowOf(null) },
) : TitlesSource {
    override val toldOf: suspend (series: MovieEntry) -> MovieDetails? = { series -> summaryOf(series)?.let { MovieDetails.NONE.copy(summary = it) } }

    /** Its catalogue told it with the rest. */
    override val askedOf: suspend (series: MovieEntry) -> MovieDetails? = { null }
}

/** Where another device stopped the episode of that [key], heard of only once the series had gone on here. */
class MissedEpisode(val key: String, val resume: MovieResume)
