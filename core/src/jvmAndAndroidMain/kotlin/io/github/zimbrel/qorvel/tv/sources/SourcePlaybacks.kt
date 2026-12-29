package io.github.zimbrel.qorvel.tv.sources

import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.db.MovieWrite
import io.github.zimbrel.qorvel.core.model.Channel
import io.github.zimbrel.qorvel.core.overlay.Channel as ChannelItem
import io.github.zimbrel.qorvel.core.movies.BrowsedMovieDetails
import io.github.zimbrel.qorvel.core.movies.HeldMovieDetails
import io.github.zimbrel.qorvel.core.sources.MovieDetails
import io.github.zimbrel.qorvel.core.sources.ReadEpisodes
import io.github.zimbrel.qorvel.core.sources.ShortProgramme
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration

/**
 * Gives the channels of every source to the player, [first] being that of the source [firstId]. The others are opened by [open] at
 * their first channel and kept: one reader for each, as [SourcePlayback] wants it. [open] gives null for a source that is gone or
 * lost its secrets.
 */
class SourcePlaybacks(firstId: String, first: SourcePlayback, private val open: suspend (sourceId: String) -> SourcePlayback?) {
    private val opening = Mutex()

    private val opened = mutableMapOf(firstId to first)
    private val details = HeldMovieDetails()

    /** [item] with its address composed now. Fails as [SourcePlayback.channel] does. */
    suspend fun channel(item: ChannelItem): Channel = of(item.sourceId).channel(item.key)

    /** The server [item] is asked of, without asking anything; null when nothing tells it. Fails as [channel] does when it is gone. */
    suspend fun serverOf(item: ChannelItem): SourcePlayback.Server? = of(item.sourceId).serverOf(item.key)

    /** Whether [sourceId] is of a kind that has movies, as [SourcePlayback.hasMovies] tells. */
    suspend fun hasMovies(sourceId: String): Boolean = of(sourceId).hasMovies

    /** The same for series. */
    suspend fun hasSeries(sourceId: String): Boolean = of(sourceId).hasSeries

    /** Movie [key] of [sourceId] with its address composed now. Fails as [SourcePlayback.movie] does. */
    suspend fun movie(sourceId: String, key: String): Channel = of(sourceId).movie(key)

    /** The movie catalogue of [sourceId] read again from its provider, as [SourcePlayback.loadMovies] does. */
    suspend fun loadMovies(sourceId: String, onStored: () -> Unit = {}): MovieWrite? = of(sourceId).loadMovies(onStored)

    /** The same of its series. */
    suspend fun loadSeries(sourceId: String, onStored: () -> Unit = {}): MovieWrite? = of(sourceId).loadSeries(onStored)

    /** The episodes of a series of [sourceId], asked of its provider. Fails as [SourcePlayback.episodes] does. */
    suspend fun episodes(sourceId: String, seriesKey: String, isInsisted: Boolean = false): ReadEpisodes = of(sourceId).episodes(seriesKey, isInsisted)

    /** Episode [key] of a series of [sourceId] with its address composed now. Fails as [SourcePlayback.episode] does. */
    suspend fun episode(sourceId: String, seriesKey: String, key: String): Channel = of(sourceId).episode(seriesKey, key)

    /**
     * What the provider of [sourceId] tells of its movie [key]: from what it told already, else asked now, [alone] choosing when. Null when
     * nothing can be told, never a failure.
     */
    suspend fun movieDetails(sourceId: String, key: String, alone: suspend (ask: suspend () -> MovieDetails) -> MovieDetails): MovieDetails? =
        details.of(sourceId, key) { alone { of(sourceId).movieDetails(key) } }

    /** The same of a movie the remote only rests on, as [browsed] allows. */
    suspend fun browsedMovieDetails(browsed: BrowsedMovieDetails, sourceId: String, key: String, alone: suspend (ask: suspend () -> MovieDetails) -> MovieDetails): MovieDetails? =
        browsed.of(details, sourceId, key, alone) { of(sourceId).movieDetails(key, isBrowsed = true) }

    /** What it told of it already, without asking: null when it told nothing yet. */
    suspend fun toldOfMovie(sourceId: String, key: String): MovieDetails? = details.told(sourceId, key)

    /** Nothing is kept of what the provider of [sourceId] told of its movies. */
    suspend fun forgetMovieDetails(sourceId: String) = details.forget(sourceId)

    /** What [item] showed over [slot], past what was [seen] of it, as [SourcePlayback.replay] gives it. */
    suspend fun replay(item: ChannelItem, slot: ReplaySlot, seen: Duration): SourcePlayback.Replay? = of(item.sourceId).replay(item.key, slot, seen)

    /**
     * What the provider of [item] says is on now and next, its times as they are to be shown; null when it cannot be asked now: a
     * portal is, through the session that [channel] opened, as a new one would end that of another device of the account.
     */
    suspend fun shortGuide(item: ChannelItem): List<ShortProgramme>? = of(item.sourceId).shortGuide(item.key)

    /** The source [sourceId] is to be opened again at its next channel: what it was opened with changed. */
    suspend fun forget(sourceId: String) {
        opening.withLock { opened.remove(sourceId) }
        forgetMovieDetails(sourceId)
    }

    private suspend fun of(sourceId: String): SourcePlayback = opening.withLock {
        opened[sourceId] ?: (open(sourceId) ?: throw ChannelUnavailable()).also { opened[sourceId] = it }
    }
}
