package io.github.zimbrel.qorvel.ui.movies

import io.github.zimbrel.qorvel.core.db.MovieResumeStore
import io.github.zimbrel.qorvel.core.db.MovieStore
import io.github.zimbrel.qorvel.core.movies.HeldMovieDetails
import io.github.zimbrel.qorvel.core.movies.TitleSort
import io.github.zimbrel.qorvel.core.movies.TitleSortStore
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.overlay.CategoryArrangement
import io.github.zimbrel.qorvel.core.overlay.ResumeTarget
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.core.overlay.WatchedNames
import io.github.zimbrel.qorvel.core.search.MovieNames
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.movies.CategoryOrganizer
import io.github.zimbrel.qorvel.tv.movies.OwnLists
import io.github.zimbrel.qorvel.tv.sources.MovieUnavailable
import io.github.zimbrel.qorvel.tv.sources.SourcePlayback
import io.github.zimbrel.qorvel.ui.Viewer
import io.github.zimbrel.qorvel.ui.orElse
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * The movies of all the sources that have some, as each viewer is shown them, and what plays them. Everything but their catalogues, which
 * [TitleCatalogue] reads, and the details of a movie comes from the database.
 */
class MovieData internal constructor(
    private val parts: TitleParts,
    private val store: suspend () -> MovieStore,
    private val resumes: suspend () -> MovieResumeStore,
    private val names: suspend () -> WatchedNames,
    arrangements: (profileId: String, sourceId: String) -> Flow<CategoryArrangement>,
    sorts: suspend () -> TitleSortStore,
) {
    private val warn = parts.warn
    private val catalogue = TitleCatalogue("movies", TitleKind.MOVIES, parts, Titles(), arrangements, sorts, SourcePlayback::hasMovies, SourcePlayback::loadMovies)
    private val details = HeldMovieDetails()

    /** The viewer asked for [sourceId] to be read again: its movies are, the next time they are watched. */
    internal suspend fun expire(sourceId: String) {
        store().expire(sourceId)
        details.forget(sourceId)
    }

    /** [sourceId] changed, or is gone. */
    internal suspend fun forget(sourceId: String) = details.forget(sourceId)

    /** The movies as [viewer] is shown them, for as long as it is the one who watches. */
    fun shownTo(viewer: Viewer): MoviesSource = catalogue.shownTo(viewer, missed = { movie -> parts.heard.missed(recordOf(viewer, movie.sourceId, movie.entry)).map { it?.resume } }) { movie ->
        orElse(warn, "details of a movie", null) {
            // Its turn, its request and its answer are not for the thread of the screen.
            withContext(parts.ioContext) {
                // Not sent beside a stream that stays open, they are asked for the next time, without the rest of a failure.
                details.of(movie.sourceId, movie.entry.key) { catalogue.aside(NetException::Resting) { parts.playbackOf(movie.sourceId).movieDetails(movie.entry.key) } }
            }
        }
    }

    /** The favourites and the playlists that [viewer] makes of the movies of [sourceId]; null for one that is shown none. */
    fun listsOf(viewer: Viewer, sourceId: String): OwnLists? = catalogue.listsOf(viewer, sourceId)

    /** The same of the movies of all the sources at once, whoever [viewer] is: it says by itself when there is nothing to show. */
    fun ownTitles(viewer: Viewer): OwnTitles = catalogue.ownTitles(viewer)

    /** What arranges the categories of the movies of [sourceId] for [viewer]; null for one that is shown none. */
    fun organizerOf(viewer: Viewer, sourceId: String): CategoryOrganizer? = catalogue.organizerOf(viewer, sourceId)

    /** Whether [movie] may stay over the other apps: never one for adults, nor one that cannot be told. */
    suspend fun isOrdinary(movie: MovieTitle): Boolean = catalogue.isOrdinary(movie.sourceId, movie.entry)

    /** The address of the poster of [movie], null when it has none. It may bear the account: for the loader alone. */
    suspend fun posterUrl(movie: MovieTitle): String? = orElse(warn, "poster", null) { store().poster(movie.sourceId, movie.entry.key) }

    /** What plays the movies of [sourceId] for [viewer], and keeps where it stops them. A movie it is not shown does not play. */
    fun player(viewer: Viewer, sourceId: String): MoviePlayerSource {
        val shelf = MovieShelf.of(viewer)
        val profile = viewer.profile.id
        fun recordOf(movie: MovieEntry) = recordOf(viewer, sourceId, movie)
        suspend fun stopped(movie: MovieEntry) = orElse(warn, "place in a movie", emptyMap()) {
            listOfNotNull(resumes().read(profile, sourceId, movie.key)).associateBy { recordOf(movie) }
        }
        suspend fun named(movie: MovieEntry) = orElse(warn, "name of a movie", Unit) { names().movieWatched(profile, sourceId, movie.key) }
        return MoviePlayerSource(
            itemOf = { movie, startMs ->
                if (!catalogue.isShown(shelf, sourceId, movie.key)) throw MovieUnavailable()
                parts.item(startMs) { parts.playbackOf(sourceId).movie(movie.key) }
            },
            keep = { movie, position, duration -> orElse(warn, "place in a movie", Unit) { resumes().write(profile, sourceId, movie.key, position, duration) }; named(movie) },
            seen = { movie -> orElse(warn, "place in a movie", Unit) { resumes().writeSeen(profile, sourceId, movie.key) }; named(movie); parts.heard.ended(recordOf(movie)) },
            resumeOf = { movie -> orElse(warn, "place in a movie", null) { resumes().read(profile, sourceId, movie.key) } },
            announcedOf = { movie -> details.told(sourceId, movie.key)?.duration?.inWholeMilliseconds },
            elsewhere = { movie -> parts.heard.playing(stopped(movie)) },
            answered = { movie -> parts.heard.answer(stopped(movie)) },
            endedAt = { movie -> orElse(warn, "end of a movie", null) { resumes().seenAt(profile, sourceId, movie.key) } },
            opened = { movie, late -> parts.heard.opened(recordOf(movie), stopped(movie), late) },
            untilHeard = parts.untilHeard,
            awaitingNews = parts.awaitingNews,
        )
    }

    private fun recordOf(viewer: Viewer, sourceId: String, movie: MovieEntry) = SharedRecord.Resume(viewer.profile.id, ResumeTarget.Movie(sourceId, movie.key))

    private inner class Titles : TitleStore {
        override suspend fun held(sourceId: String) = store().held(sourceId)
        override suspend fun categories(sourceId: String) = store().categories(sourceId)
        override suspend fun inCategory(sourceId: String, key: String?, limit: Int?, sort: TitleSort, isShown: (MovieEntry) -> Boolean) = store().movies(sourceId, key, limit, sort, isShown)
        override suspend fun sortable(sourceId: String) = store().sortable(sourceId)
        override suspend fun names(sourceId: String) = store().names(sourceId)
        override suspend fun find(sourceId: String, names: MovieNames, query: SearchQuery, count: Int, isShown: (MovieEntry) -> Boolean) = store().find(sourceId, names, query, count, isShown)
        override suspend fun title(sourceId: String, key: String) = store().movie(sourceId, key)
        override suspend fun begun(profileId: String, sourceId: String) = resumes().begun(profileId, sourceId)
        override suspend fun kept(profileId: String, sourceId: String) = parts.lists().movies(profileId, sourceId)
        override suspend fun keptOfAll(profileId: String) = parts.lists().moviesOfAll(profileId).map { all -> all.mapped { MovieTitle(it.sourceId, it.entry) } }
    }
}
