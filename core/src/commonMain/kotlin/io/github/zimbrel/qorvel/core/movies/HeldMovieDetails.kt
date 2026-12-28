package io.github.zimbrel.qorvel.core.movies

import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.sources.MovieDetails
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * What the providers told of the movies whose sheet was opened, for a sheet opened again to ask nothing. In memory, for the last [KEPT] of
 * them: one request follows one gesture of the viewer, so that asking again after the app was closed is no burst, and needs no table.
 */
class HeldMovieDetails internal constructor(private val time: TimeSource.WithComparableMarks) {
    constructor() : this(TimeSource.Monotonic)

    private data class Movie(val sourceId: String, val key: String)

    private class Held {
        /** Held by whoever asks for it. */
        val turn = Mutex()
        var details: MovieDetails? = null
        var restsUntil: ComparableTimeMark? = null
    }

    private val guard = Mutex()
    private val held = LinkedHashMap<Movie, Held>()

    /**
     * What is told of the movie [key] of [sourceId], from what is kept, else from [ask], in the coroutine of the caller: a sheet that closes
     * stops its request. Null when nothing can be told now, never a failure.
     *
     * An answer is kept, one that tells nothing included, as is that of a provider that does not know the movie. After any other failure,
     * [ask] is not called again for [REST].
     *
     * @param ask null when it could not be asked now, for it to be asked the next time.
     */
    suspend fun of(sourceId: String, key: String, ask: suspend () -> MovieDetails?): MovieDetails? {
        val movie = heldOf(Movie(sourceId, key))
        return movie.turn.withLock {
            if (movie.details == null && movie.restsUntil?.hasNotPassedNow() != true) movie.ask(ask)
            movie.details
        }
    }

    /**
     * The same for a movie that is only browsed: its failure is thrown, and does not keep the sheet of the movie from asking. Null when it is
     * not to be asked of now.
     */
    internal suspend fun browsed(sourceId: String, key: String, ask: suspend () -> MovieDetails): MovieDetails? {
        val movie = heldOf(Movie(sourceId, key))
        return movie.turn.withLock {
            if (movie.details == null && movie.restsUntil?.hasNotPassedNow() != true) {
                movie.details = try {
                    ask()
                } catch (e: NetException.HttpStatus) {
                    if (e.code in UNKNOWN_MOVIE) MovieDetails.NONE else throw e
                }
            }
            movie.details
        }
    }

    /** What was told of it already: nothing is asked, nor waited for. Null when nothing was. */
    suspend fun told(sourceId: String, key: String): MovieDetails? {
        val movie = guard.withLock { held[Movie(sourceId, key)] } ?: return null
        if (!movie.turn.tryLock()) return null
        return try {
            movie.details
        } finally {
            movie.turn.unlock()
        }
    }

    /** Nothing is kept of [sourceId]: its provider or its catalogue is no more the same. */
    suspend fun forget(sourceId: String): Unit = guard.withLock { held.keys.removeAll { it.sourceId == sourceId } }

    private suspend fun Held.ask(ask: suspend () -> MovieDetails?) {
        try {
            details = ask()
        } catch (e: CancellationException) {
            throw e
        } catch (_: NetException.Behind) {
            // Not the provider's doing: it is asked the next time.
        } catch (_: NetException.Resting) {
            // Not sent: the same.
        } catch (e: Exception) {
            if (e is NetException.HttpStatus && e.code in UNKNOWN_MOVIE) details = MovieDetails.NONE else restsUntil = time.markNow() + REST
        }
    }

    private suspend fun heldOf(movie: Movie): Held = guard.withLock {
        // Put back last: the first one is that opened the longest ago.
        (held.remove(movie) ?: Held()).also {
            held[movie] = it
            if (held.size > KEPT) held.remove(held.keys.first())
        }
    }

    companion object {
        /** Movies kept: more than an evening of browsing opens. */
        internal const val KEPT = 200

        /** Without a request for a movie after a failure, as for a poster. */
        internal val REST = 5.minutes
        private val UNKNOWN_MOVIE = setOf(404, 410)
    }
}
