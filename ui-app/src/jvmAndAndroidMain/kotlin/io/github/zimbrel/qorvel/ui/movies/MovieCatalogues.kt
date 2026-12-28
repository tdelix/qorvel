package io.github.zimbrel.qorvel.ui.movies

import io.github.zimbrel.qorvel.core.db.MovieStore
import io.github.zimbrel.qorvel.core.db.MovieWrite
import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.tv.sources.MovieUnavailable
import io.github.zimbrel.qorvel.ui.OnceClosed
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What reading the catalogue of a source ended with, as on the TV. */
internal enum class MoviesLoad {
    /** The catalogue is there, read now or not long ago. */
    LOADED,

    /** The source has no movies at all: an M3U list, a portal. */
    UNSUPPORTED,

    /** The provider did not answer, or answered what cannot be read: the catalogue of before, if any, stays. */
    FAILED,
}

/**
 * What is known of a catalogue.
 *
 * @param end what the last read ended with, null while one is under way.
 * @param stored changes each time more of a catalogue that is not whole can be read, and once it is whole. That of a catalogue put in
 *   the place of a whole one does not: nothing more is to come of it.
 * @param replaced counts the catalogues put in the place of a whole one: what was read of the one before is to be read again, without
 *   anything moving under the viewer for it.
 */
internal data class CatalogueState(val held: MoviesHeld, val end: MoviesLoad?, val stored: Int = 0, val replaced: Int = 0) {
    val isReading: Boolean get() = end == null
}

/** Reads a catalogue from its provider into the cache, telling as [MovieStore.write] does. */
internal typealias MoviesLoader = suspend (onStored: () -> Unit) -> MovieWrite?

/**
 * The TV's, line for line but for [OnceClosed], until both read this one: to be changed there and here at once.
 *
 * Reads the movie catalogues from their providers, or the series ones, behind the screen that shows what is there of them: one at a time,
 * whatever the sources, and whatever else reads under the same [reading]. One that is whole is asked for again after [MAX_AGE] only.
 *
 * A read starts for a screen that watches. It gives way to what plays and stops behind another app, and starts again once the movies are
 * watched, nothing plays and the app is in front. Beside a stream that does not close it fails, and nothing was asked.
 */
internal class MovieCatalogues(
    private val scope: CoroutineScope,
    private val held: suspend (sourceId: String) -> MoviesHeld,
    private val priority: OnceClosed,
    private val inFront: StateFlow<Boolean>,
    private val clock: Clock,
    private val onFailure: (Exception) -> Unit,
    private val reading: Mutex = Mutex(),
) {
    private val known = ConcurrentHashMap<String, Known>()
    private val asking = Mutex()

    private class Known(@Volatile var load: MoviesLoader) {
        val state = MutableStateFlow<CatalogueState?>(null)
        val watchers = MutableStateFlow(0)
        var job: Job? = null

        /** Its end is told by the last thing a read does: once told, it is over, though its job may still be active. */
        val isUnderWay: Boolean get() = job?.isActive == true && state.value?.isReading == true
    }

    /** The catalogue of [sourceId], which [load] reads from its provider when it is due as this is collected. */
    fun watch(sourceId: String, load: MoviesLoader): Flow<CatalogueState> = flow {
        val catalogue = known.getOrPut(sourceId) { Known(load) }
        catalogue.load = load
        catalogue.watchers.update { it + 1 }
        try {
            ask(sourceId, catalogue)
            emitAll(catalogue.state.filterNotNull())
        } finally {
            catalogue.watchers.update { it - 1 }
        }
    }

    /** Whether the provider of [sourceId] was asked since the app started, and has no movie. False says nothing. */
    fun isKnownEmpty(sourceId: String): Boolean = known[sourceId]?.state?.value?.let { it.held is MoviesHeld.Nothing && (it.end == MoviesLoad.LOADED || it.end == MoviesLoad.UNSUPPORTED) } == true

    private suspend fun ask(sourceId: String, catalogue: Known) = asking.withLock {
        // Known before what is held is read: a read that ends in between has just told of it.
        val isUnderWay = catalogue.isUnderWay
        val held = heldOf(sourceId)
        if (isUnderWay) {
            catalogue.state.update { if (it?.isReading == true) it.copy(held = held) else it }
            return@withLock
        }
        val stored = catalogue.state.value?.stored ?: 0
        val replaced = catalogue.state.value?.replaced ?: 0
        if (!isDue(held)) {
            catalogue.state.value = CatalogueState(held, MoviesLoad.LOADED, stored, replaced)
            return@withLock
        }
        catalogue.state.value = CatalogueState(held, end = null, stored, replaced)
        catalogue.job = scope.launch { read(sourceId, catalogue) }
    }

    private suspend fun heldOf(sourceId: String): MoviesHeld = try {
        held(sourceId)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        onFailure(e)
        MoviesHeld.Nothing
    }

    /**
     * What [ask] gives of a provider, beside no other request for the movies: once nothing plays and no catalogue is being read. Stopped as
     * soon as something plays, it is asked again after, for as long as its caller is there.
     */
    suspend fun <T : Any> aside(ask: suspend () -> T): T {
        var answer: T? = null
        while (true) {
            priority.plays.first { !it }
            reading.withLock { priority.unlessPlaying { answer = ask() } }
            answer?.let { return it }
        }
    }

    private fun isDue(held: MoviesHeld): Boolean {
        val readAt = (held as? MoviesHeld.Whole)?.readAt ?: return true
        // Also a date to come: the clock was wrong then, or is now.
        return (clock.now() - readAt).let { it.isNegative() || it >= MAX_AGE }
    }

    private suspend fun read(sourceId: String, catalogue: Known) {
        var end: MoviesLoad? = null
        while (end == null) {
            combine(catalogue.watchers, inFront, priority.plays) { watchers, isInFront, plays -> watchers > 0 && isInFront && !plays }.first { it }
            end = reading.withLock { readOnce(sourceId, catalogue) }
        }
        val held = heldOf(sourceId)
        catalogue.state.update { before ->
            val isThere = end == MoviesLoad.LOADED
            val wasWhole = before?.held is MoviesHeld.Whole
            CatalogueState(held, end, (before?.stored ?: 0) + if (isThere && !wasWhole) 1 else 0, (before?.replaced ?: 0) + if (isThere && wasWhole) 1 else 0)
        }
    }

    /** Null when it gave way: it is to be tried again. */
    private suspend fun readOnce(sourceId: String, catalogue: Known): MoviesLoad? = try {
        var isThere = false
        val ran = priority.unlessPlaying {
            isThere = catalogue.load {
                catalogue.state.update { it?.copy(held = MoviesHeld.Part, stored = it.stored + 1) }
            } != null
        }
        if (!ran) null else if (isThere) MoviesLoad.LOADED else MoviesLoad.FAILED
    } catch (e: CancellationException) {
        throw e
    } catch (_: MovieUnavailable) {
        MoviesLoad.UNSUPPORTED
    } catch (_: NetException.Behind) {
        null
    } catch (e: Exception) {
        onFailure(e)
        MoviesLoad.FAILED
    }

    companion object {
        /** A provider adds a few movies a day, and its catalogue is long to read. */
        val MAX_AGE = 1.days
    }
}
