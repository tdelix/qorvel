package io.github.zimbrel.qorvel.tv.movies

import io.github.zimbrel.qorvel.core.classify.AdultDetector
import io.github.zimbrel.qorvel.core.classify.ClassifyDictionaries
import io.github.zimbrel.qorvel.core.db.MoviePage
import io.github.zimbrel.qorvel.core.db.MovieStore
import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.tv.AppGraph
import io.github.zimbrel.qorvel.tv.live.liveEngine
import io.github.zimbrel.qorvel.tv.logged
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.playbackHeaders
import io.github.zimbrel.qorvel.tv.sources.MovieUnavailable
import io.github.zimbrel.qorvel.tv.sources.SourceState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

private val adultDetector by lazy { AdultDetector(ClassifyDictionaries.bundled.adult) }

/** Whether the profile is shown no movie: the provider gives no age to trust, and a profile with an age cap is shown what can be trusted only. */
internal fun ViewerProfile.isShownNoMovie(): Boolean = isChild || ratingCap != null

private fun shelfOf(graph: AppGraph, profile: ViewerProfile) = MovieShelf(isRestricted = profile.isShownNoMovie(), showsAdults = graph.adults.value != null, detector = adultDetector)

/** The movies of the source being watched as the search looks through them, off the main thread; what cannot be read is as if there were none. */
internal fun movieSearch(graph: AppGraph, watching: SourceState.Watching, profile: ViewerProfile): MovieSearch {
    val sourceId = watching.source.id
    val search = CatalogueSearch(
        sourceId, graph.movies::await,
        hasMovies = { watching.playbacks.hasMovies(sourceId) && !graph.movieCatalogues.isKnownEmpty(sourceId) },
        shelf = { shelfOf(graph, profile) },
    )
    return object : MovieSearch {
        override suspend fun isThere() = graph.readingMovies(false) { search.isThere() }
        override suspend fun prepare() = graph.readingMovies(Unit) { search.prepare() }
        override suspend fun find(query: SearchQuery, count: Int) = graph.readingMovies(null) { search.find(query, count) }
    }
}

/**
 * What [read] gives of a list: its first movies, then all of them, unless they are there already or [onlyFirst] are wanted. First movies that
 * are all left out say nothing of the others: they are not told.
 */
private fun pages(onlyFirst: Boolean, read: suspend (limit: Int?) -> MoviePage): Flow<MoviePage> = flow {
    val first = read(FIRST_MOVIES)
    if (first.isWhole || first.movies.isNotEmpty()) emit(first)
    if (!first.isWhole && (!onlyFirst || first.movies.isEmpty())) emit(read(null))
}

/** More than a screen shows, whatever the size of its texts. */
private const val FIRST_MOVIES = 60

/**
 * What the screen of the movies reads of the app for the source being watched, as the profile [profile] sees it. [uncategorisedName] names the
 * line of the movies that have no category.
 */
internal fun moviesSource(graph: AppGraph, watching: SourceState.Watching, profile: ViewerProfile, uncategorisedName: String): MoviesSource {
    val sourceId = watching.source.id
    val shelf = shelfOf(graph, profile)
    // Hundreds of names go through the detector: never on the main thread.
    suspend fun <T> shelved(read: suspend (store: MovieStore, categories: List<ReadCategory>) -> T): T = withContext(graph.ioDispatcher) {
        graph.movies.await().let { read(it, it.categories(sourceId)) }
    }
    return MoviesSource(
        catalogue = if (shelf.isNoneShown) flowOf(CatalogueState(MoviesHeld.Nothing, MoviesLoad.LOADED)) else graph.movieCatalogues.watch(sourceId) { watching.playbacks.loadMovies(sourceId, it) },
        categories = {
            shelved { store, all ->
                val uncategorised = pages(onlyFirst = false) { store.movies(sourceId, null, it) { movie -> shelf.shows(movie, emptySet()) } }
                shelf.categories(all, hasUncategorised = uncategorised.firstOrNull { it.movies.isNotEmpty() } != null, uncategorisedName)
            }
        },
        inCategory = { key, onlyFirst ->
            pages(onlyFirst) { limit ->
                shelved { store, all ->
                    val hidden = shelf.hidden(all)
                    store.movies(sourceId, key, limit) { movie -> shelf.shows(movie, hidden) }
                }
            }
        },
        search = { text ->
            shelved { store, all ->
                val hidden = shelf.hidden(all)
                store.search(sourceId, text) { movie -> shelf.shows(movie, hidden) }
            }
        },
        begun = if (shelf.isNoneShown) {
            flowOf(emptyList())
        } else {
            graph.begunMovies(profile.id, sourceId).map { began ->
                if (began.isEmpty()) began else shelved { _, all ->
                    val hidden = shelf.hidden(all)
                    began.filter { shelf.shows(it.movie, hidden) }
                }
            }
        },
        resumeOf = { movie -> graph.movieResume(profile.id, sourceId, movie.key) },
        posters = MoviePosters(loader = graph::posters, addressOf = { movie -> if (shelf.isNoneShown) null else graph.poster(sourceId, movie.key) }),
        detailsOf = { movie -> if (shelf.isNoneShown) null else graph.movieDetails(watching.playbacks, sourceId, movie.key) },
        player = MoviePlayerSource(
            engine = { context -> graph.liveEngine(context) },
            itemOf = { movie, startMs ->
                if (shelf.isNoneShown) throw MovieUnavailable()
                graph.clearPosters()
                // Before the address, and before the stream: the connection of the one before is closed and the refreshes have yielded.
                graph.beforePlaying()
                logged {
                    val channel = watching.playbacks.movie(sourceId, movie.key)
                    PlaybackItem(channel.streamUrl, playbackHeaders(channel.attributes), isRecording = true, startMs = startMs, isMovable = true)
                }
            },
            keep = { movie, position, duration -> graph.keepMovieResume(profile.id, sourceId, movie.key, position, duration) },
            forget = { movie -> graph.forgetMovieResume(profile.id, sourceId, movie.key) },
            resumeOf = { movie -> graph.movieResume(profile.id, sourceId, movie.key) },
            trackLanguages = graph.trackLanguagesInUse,
        ),
    )
}
