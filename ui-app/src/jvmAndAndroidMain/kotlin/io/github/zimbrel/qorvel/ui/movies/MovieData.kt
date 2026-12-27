package io.github.zimbrel.qorvel.ui.movies

import io.github.zimbrel.qorvel.core.db.MovieResumeStore
import io.github.zimbrel.qorvel.core.db.MovieStore
import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.movies.HeldMovieDetails
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.overlay.CategoryArrangement
import io.github.zimbrel.qorvel.core.search.MovieNames
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.core.sources.MovieDetails
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.StreamGate
import io.github.zimbrel.qorvel.tv.player.playbackHeaders
import io.github.zimbrel.qorvel.tv.sources.MovieUnavailable
import io.github.zimbrel.qorvel.tv.sources.SourcePlayback
import io.github.zimbrel.qorvel.ui.OnceClosed
import io.github.zimbrel.qorvel.ui.Viewer
import io.github.zimbrel.qorvel.ui.orElse
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The movies of all the sources that have some, as each viewer is shown them, and what plays them.
 *
 * The catalogues are read from their providers one at a time, once a day at most, while they are watched and nothing plays: see
 * [MovieCatalogues]. Everything else but the details of a movie comes from the database.
 *
 * @param sources the identifiers and the names of the sources kept, now and each time they change.
 * @param streamsFrom told the address of the movie that is about to play.
 * @param beforePlaying waits for what must not be open beside a stream.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MovieData internal constructor(
    scope: CoroutineScope,
    private val ioContext: CoroutineContext,
    clock: Clock,
    private val priority: OnceClosed,
    inFront: StateFlow<Boolean>,
    private val warn: (String) -> Unit,
    private val store: suspend () -> MovieStore,
    private val resumes: suspend () -> MovieResumeStore,
    private val arrangement: suspend (profileId: String, sourceId: String) -> CategoryArrangement,
    private val sources: () -> Flow<List<Pair<String, String>>>,
    private val playbackOf: suspend (sourceId: String) -> SourcePlayback,
    private val streamsFrom: (address: String) -> Unit,
    private val beforePlaying: suspend () -> Unit,
) {
    private val catalogues = MovieCatalogues(scope, { store().held(it) }, priority, inFront, clock, { warn("movies failed: ${it::class.simpleName}") })
    private val details = HeldMovieDetails()

    /** The viewer asked for [sourceId] to be read again: its movies are, the next time they are watched. */
    internal suspend fun expire(sourceId: String) {
        store().expire(sourceId)
        details.forget(sourceId)
    }

    /** [sourceId] changed, or is gone. */
    internal suspend fun forget(sourceId: String) = details.forget(sourceId)

    /** Those that have movies, known without a request. */
    private fun withMovies(): Flow<List<Pair<String, String>>> =
        flow { emitAll(sources()) }.map { all -> all.filter { (id, _) -> orElse(warn, "a source", false) { playbackOf(id).hasMovies } } }.distinctUntilChanged()

    /** The movies as [viewer] is shown them, for as long as it is the one who watches. */
    fun shownTo(viewer: Viewer): MoviesSource {
        val shelf = MovieShelf.of(viewer)
        val profile = viewer.profile.id
        if (shelf.isNoneShown) {
            return MoviesSource(flowOf(MoviesShown(emptyList(), MoviesNotice.EMPTY)), { _, _ -> emptyList() }, flowOf(emptyList()), { null }, { { _, _ -> null } })
        }
        return MoviesSource(
            shown = withMovies().flatMapLatest { all -> shown(all, shelf, profile) }.flowOn(ioContext),
            inCategory = { category, first ->
                orElse(warn, "movies", emptyList()) { withContext(ioContext) { inCategory(shelf, category, first) } }
            },
            begun = withMovies().flatMapLatest { all -> begun(all.map { it.first }, shelf, profile) }.flowOn(ioContext),
            detailsOf = { movie ->
                orElse(warn, "details of a movie", null) {
                    // Its turn, its request and its answer are not for the thread of the screen.
                    withContext(ioContext) { details.of(movie.sourceId, movie.entry.key) { askDetails(movie) } }
                }
            },
            finder = { Finder(shelf, profile)::find },
        )
    }

    /** Beside a stream that stays open nothing was sent: they are asked for the next time, without the rest of a failure. */
    private suspend fun askDetails(movie: MovieTitle): MovieDetails = try {
        catalogues.aside { playbackOf(movie.sourceId).movieDetails(movie.entry.key) }
    } catch (_: StreamGate.StillOpenException) {
        throw NetException.Resting()
    }

    private fun shown(all: List<Pair<String, String>>, shelf: MovieShelf, profile: String): Flow<MoviesShown> {
        if (all.isEmpty()) return flowOf(MoviesShown(emptyList(), MoviesNotice.UNSUPPORTED))
        val states = all.map { (id, _) -> catalogues.watch(id) { onStored -> playbackOf(id).loadMovies(onStored) } }
        return combine(states) { it.toList() }.conflate().map { read ->
            val categories = all.zip(read).flatMap { (source, state) ->
                if (state.held is MoviesHeld.Nothing) emptyList()
                else orElse(warn, "categories of movies", emptyList()) {
                    categories(source.first, source.second.takeIf { all.size > 1 }, shelf, profile)
                        // Their names come before the movies: while there is none in any of them, there is nothing to show.
                        .takeIf { named -> state.held is MoviesHeld.Whole || named.any { inCategory(shelf, it, first = 1).isNotEmpty() } }.orEmpty()
                }
            }
            MoviesShown(categories, noticeOf(read, isAnyShown = categories.isNotEmpty()), read.sumOf { it.stored })
        }
    }

    private suspend fun categories(sourceId: String, source: String?, shelf: MovieShelf, profile: String): List<MovieCategory> {
        val all = store().categories(sourceId)
        val arranged = arrangement(profile, sourceId)
        val hidden = shelf.hidden(all) + arranged.hidden
        val named = arranged.sorted(all).filter { it.key !in hidden }.map { MovieCategory(sourceId, it.key, it.name, source) }
        val rest = MovieCategory(sourceId, key = null, name = null, source)
        return if (inCategory(shelf, rest, first = 1).isEmpty()) named else named + rest
    }

    /** The first ones may all be left out: the others are then read too. */
    private suspend fun inCategory(shelf: MovieShelf, category: MovieCategory, first: Int?): List<MovieTitle> {
        val hidden = shelf.hidden(store().categories(category.sourceId))
        suspend fun read(limit: Int?) = store().movies(category.sourceId, category.key, limit) { shelf.shows(it, hidden) }
        val page = read(first).let { if (it.movies.isEmpty() && !it.isWhole) read(null) else it }
        return page.movies.let { if (first == null) it else it.take(first) }.map { MovieTitle(category.sourceId, it) }
    }

    /** Those of a category the viewer put away stay: it began them. */
    private fun begun(all: List<String>, shelf: MovieShelf, profile: String): Flow<List<BegunTitle>> {
        if (all.isEmpty()) return flowOf(emptyList())
        val each = all.map { id ->
            flow { emitAll(resumes().begun(profile, id)) }.map { begun ->
                if (begun.isEmpty()) return@map emptyList()
                val hidden = shelf.hidden(store().categories(id))
                begun.filter { shelf.shows(it.movie, hidden) }.map { BegunTitle(MovieTitle(id, it.movie), it.resume) }
            }
        }
        return combine(each) { lists -> lists.toList().flatten().sortedByDescending { it.resume.updatedAt } }
    }

    /** It keeps the names of the catalogues, made ready once for each state of them. */
    private inner class Finder(private val shelf: MovieShelf, private val profile: String) {
        private val reading = Mutex()
        private val kept = HashMap<String, Pair<MoviesHeld, MovieNames>>()

        suspend fun find(query: SearchQuery, count: Int): FoundMovies? = orElse(warn, "search of the movies", null) {
            withContext(ioContext) {
                val all = withMovies().first()
                if (all.isEmpty()) return@withContext null
                val found = all.map { (id, _) -> names(id)?.let { find(id, it, query, count) } }
                FoundMovies(found.filterNotNull().flatten().take(count), isRead = found.none { it == null })
            }
        }

        private suspend fun names(sourceId: String): MovieNames? = reading.withLock {
            val held = store().held(sourceId)
            if (held is MoviesHeld.Nothing) return null
            // One that is being read has more at each time.
            kept[sourceId]?.takeIf { held is MoviesHeld.Whole && it.first == held }?.second ?: store().names(sourceId).also { kept[sourceId] = held to it }
        }

        private suspend fun find(sourceId: String, names: MovieNames, query: SearchQuery, count: Int): List<MovieTitle> {
            val hidden = shelf.hidden(store().categories(sourceId)) + arrangement(profile, sourceId).hidden
            return store().find(sourceId, names, query, count) { shelf.shows(it, hidden) }.map { MovieTitle(sourceId, it) }
        }
    }

    /** Whether [movie] may stay over the other apps: never one for adults, nor one that cannot be told. */
    suspend fun isOrdinary(movie: MovieTitle): Boolean = orElse(warn, "category of a movie", false) {
        withContext(ioContext) { !adults.isAdult(movie.entry, store().categories(movie.sourceId)) }
    }

    /** The address of the poster of [movie], null when it has none. It may bear the account: for the loader alone. */
    suspend fun posterUrl(movie: MovieTitle): String? = orElse(warn, "poster", null) { store().poster(movie.sourceId, movie.entry.key) }

    /** What plays the movies of [sourceId] for [viewer], and keeps where it stops them. A movie it is not shown does not play. */
    fun player(viewer: Viewer, sourceId: String): MoviePlayerSource {
        val shelf = MovieShelf.of(viewer)
        val profile = viewer.profile.id
        return MoviePlayerSource(
            itemOf = { movie, startMs ->
                if (!isShown(shelf, sourceId, movie)) throw MovieUnavailable()
                // Said before the address is asked for: no refresh starts any more, and no stream is open beside this one.
                priority.plays.first { it }
                beforePlaying()
                val played = playbackOf(sourceId).movie(movie.key)
                streamsFrom(played.streamUrl)
                PlaybackItem(played.streamUrl, playbackHeaders(played.attributes), isRecording = true, startMs = startMs, isMovable = true)
            },
            keep = { movie, position, duration -> orElse(warn, "place in a movie", Unit) { resumes().write(profile, sourceId, movie.key, position, duration) } },
            seen = { movie -> orElse(warn, "place in a movie", Unit) { resumes().writeSeen(profile, sourceId, movie.key) } },
            resumeOf = { movie -> orElse(warn, "place in a movie", null) { resumes().read(profile, sourceId, movie.key) } },
            announcedOf = { movie -> details.told(sourceId, movie.key)?.duration?.inWholeMilliseconds },
        )
    }

    private suspend fun isShown(shelf: MovieShelf, sourceId: String, movie: MovieEntry): Boolean = !shelf.isNoneShown && withContext(ioContext) {
        store().movie(sourceId, movie.key)?.let { shelf.shows(it, shelf.hidden(store().categories(sourceId))) } == true
    }

    private companion object {
        val adults by lazy { MovieShelf.telling() }
    }
}

/** What the screen says of catalogues in the states [read], [isAnyShown] being whether they have something to show. */
internal fun noticeOf(read: List<CatalogueState>, isAnyShown: Boolean): MoviesNotice? {
    fun CatalogueState.isMissing() = held !is MoviesHeld.Whole
    val isReading = read.any { it.isReading && it.isMissing() }
    val isFailed = read.any { it.end == MoviesLoad.FAILED && it.isMissing() }
    return when {
        isReading -> if (isAnyShown) MoviesNotice.COMING else MoviesNotice.LOADING
        isFailed -> if (isAnyShown) MoviesNotice.REST_FAILED else MoviesNotice.FAILED
        isAnyShown -> null
        read.all { it.end == MoviesLoad.UNSUPPORTED } -> MoviesNotice.UNSUPPORTED
        else -> MoviesNotice.EMPTY
    }
}
