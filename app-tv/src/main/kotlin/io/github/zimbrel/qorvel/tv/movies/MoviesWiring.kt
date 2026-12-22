package io.github.zimbrel.qorvel.tv.movies

import io.github.zimbrel.qorvel.core.classify.AdultDetector
import io.github.zimbrel.qorvel.core.classify.ClassifyDictionaries
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.tv.AppGraph
import io.github.zimbrel.qorvel.tv.live.liveEngine
import io.github.zimbrel.qorvel.tv.logged
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.playbackHeaders
import io.github.zimbrel.qorvel.tv.sources.MovieUnavailable
import io.github.zimbrel.qorvel.tv.sources.SourceState

private val adultDetector by lazy { AdultDetector(ClassifyDictionaries.bundled.adult) }

/** Whether the profile is shown no movie: the provider gives no age to trust, and a profile with an age cap is shown what can be trusted only. */
internal fun ViewerProfile.isShownNoMovie(): Boolean = isChild || ratingCap != null

/**
 * What the screen of the movies reads of the app for the source being watched, as the profile [profile] sees it. [uncategorised] names the
 * line of the movies that have no category.
 */
internal fun moviesSource(graph: AppGraph, watching: SourceState.Watching, profile: ViewerProfile, uncategorised: String): MoviesSource {
    val sourceId = watching.source.id
    val shelf = MovieShelf(isRestricted = profile.isShownNoMovie(), showsAdults = graph.adults.value != null, detector = adultDetector)
    return MoviesSource(
        load = { if (shelf.isNoneShown) MoviesLoad.LOADED else graph.loadMovies(watching.playbacks, sourceId) },
        categories = {
            val store = graph.movies.await()
            val all = store.categories(sourceId)
            shelf.categories(all, hasUncategorised = shelf.movies(store.movies(sourceId, null), emptySet()).isNotEmpty(), uncategorised)
        },
        inCategory = { key ->
            val store = graph.movies.await()
            shelf.movies(store.movies(sourceId, key), shelf.hidden(store.categories(sourceId)))
        },
        search = { text ->
            val store = graph.movies.await()
            shelf.movies(store.search(sourceId, text), shelf.hidden(store.categories(sourceId)))
        },
        resumeOf = { movie -> graph.movieResume(profile.id, sourceId, movie.key) },
        player = MoviePlayerSource(
            engine = { context -> graph.liveEngine(context) },
            itemOf = { movie, startMs ->
                if (shelf.isNoneShown) throw MovieUnavailable()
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
