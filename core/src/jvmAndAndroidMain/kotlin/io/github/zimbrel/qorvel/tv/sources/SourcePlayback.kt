package io.github.zimbrel.qorvel.tv.sources

import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.catchup.ReplayStarts
import io.github.zimbrel.qorvel.core.db.CacheRead
import io.github.zimbrel.qorvel.core.db.ChannelStore
import io.github.zimbrel.qorvel.core.db.MovieStore
import io.github.zimbrel.qorvel.core.db.MovieWrite
import io.github.zimbrel.qorvel.core.db.SeriesStore
import io.github.zimbrel.qorvel.core.model.Channel
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.sources.MovieDetails
import io.github.zimbrel.qorvel.core.sources.MovieSource
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.ReadEpisodes
import io.github.zimbrel.qorvel.core.sources.SeriesSource
import io.github.zimbrel.qorvel.core.sources.ShortProgramme
import io.github.zimbrel.qorvel.core.sources.SourceReader
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.StreamRef
import kotlin.time.Duration
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** The channel left the list, or no longer decrypts: the source is to be opened again. */
class ChannelUnavailable : Exception("channel not in the cache")

/** The movie, or the episode, left the catalogue, or the source has no such catalogue: it is to be asked for again. */
class MovieUnavailable : Exception("title not in the catalogue")

/**
 * Gives the channels of one open source to the player. One [reader] for all of them: a Stalker portal's
 * token lives in it, and a new one would open a session at each zap.
 *
 * @param offset added to the times of the programmes of the source.
 */
class SourcePlayback(
    private val sourceId: String,
    private val offset: Duration,
    private val reader: SourceReader,
    private val secrets: SourceSecrets,
    private val store: ChannelStore,
    private val movies: MovieStore,
    private val series: SeriesStore,
    private val address: SourceAddress? = null,
) {
    /** A server streams come from. */
    data class Server(val host: String, val port: Int)

    /**
     * The server channel [key] is asked of, as it is known without asking; null when nothing tells it. Fails with [ChannelUnavailable]. A portal gives the address of each
     * stream as it is asked: its own server is told, which may not be the one the stream comes from.
     */
    suspend fun serverOf(key: String): Server? {
        val url = when (val stream = read(key).stream) {
            is StreamRef.Address -> stream.url
            is StreamRef.ProviderId -> address?.url
        }
        return url?.toHttpUrlOrNull()?.let { Server(it.host, it.port) }
    }

    /** Whether it is of a kind that has movies, known without a request: neither an M3U list nor a portal is. */
    val hasMovies: Boolean get() = reader is MovieSource

    /** The same for series. */
    val hasSeries: Boolean get() = reader is SeriesSource

    /** What its provider says is on now and next on channel [key], null when that takes a session and none is open. Fails as its reader does. */
    suspend fun shortGuide(key: String): List<ShortProgramme>? =
        reader.shortGuide(key, secrets)?.map { it.copy(start = it.start + offset, stop = it.stop + offset) }

    /**
     * What channel [key] showed over [slot], past what was [seen] of it, its address composed now; null when its provider does not have
     * it. Fails as [channel] does.
     */
    suspend fun replay(key: String, slot: ReplaySlot, seen: Duration): Replay? {
        val channel = read(key)
        val starts = reader.replayStarts(channel)
        val asked = if (starts == ReplayStarts.AT_THE_BEGINNING) Duration.ZERO else seen
        val address = reader.replayUrl(channel, ReplaySlot(slot.start + asked, slot.end), secrets) ?: return null
        // What comes before the programme is none of it.
        val from = (address.startsAt - slot.start).coerceIn(Duration.ZERO, asked)
        return Replay(Channel(name = channel.name, streamUrl = address.url, attributes = channel.headers), from, starts)
    }

    /** What plays a replay, which starts [from] so far in its programme, where its provider could be asked to, as [starts] tells. */
    class Replay(val channel: Channel, val from: Duration, val starts: ReplayStarts)

    /** Channel [key] with its address composed now, never kept. Fails with [ChannelUnavailable] or as its reader does. */
    suspend fun channel(key: String): Channel {
        val channel = read(key)
        return Channel(name = channel.name, streamUrl = reader.playbackUrl(channel.stream, secrets), attributes = channel.headers)
    }

    /**
     * Replaces the movie catalogue of the source by the provider's: the categories, then the movies, one request each, one after the other.
     * Null when the source is gone; [onStored] as [MovieStore.write] tells. Fails with [MovieUnavailable] for a source that has no movies (M3U, Stalker), as its reader does otherwise.
     */
    suspend fun loadMovies(onStored: () -> Unit = {}): MovieWrite? {
        val source = reader as? MovieSource ?: throw MovieUnavailable()
        movies.clearStaged()
        val categories = source.movieCategories(secrets)
        return movies.write(sourceId, categories, source.movies(secrets), onStored)
    }

    /**
     * Movie [key] with its address composed now, with the container it was read with and never kept. No request is made. Fails with
     * [MovieUnavailable] for a movie the catalogue does not have, or for a source that has no movies (M3U, Stalker).
     */
    suspend fun movie(key: String): Channel {
        val source = reader as? MovieSource ?: throw MovieUnavailable()
        val movie = movies.movie(sourceId, key) ?: throw MovieUnavailable()
        return Channel(name = movie.name, streamUrl = source.movieUrl(StreamRef.ProviderId(movie.key), movie.extension, secrets), attributes = emptyMap())
    }

    /** The series catalogue of the source, as [loadMovies] does that of its movies. */
    suspend fun loadSeries(onStored: () -> Unit = {}): MovieWrite? {
        val source = reader as? SeriesSource ?: throw MovieUnavailable()
        series.clearStaged()
        val categories = source.seriesCategories(secrets)
        return series.write(sourceId, categories, source.series(secrets), onStored)
    }

    /** The episodes of [seriesKey], in one request. Fails with [MovieUnavailable] for a source that has no series, as its reader does otherwise. [isInsisted] as there. */
    suspend fun episodes(seriesKey: String, isInsisted: Boolean = false): ReadEpisodes =
        (reader as? SeriesSource ?: throw MovieUnavailable()).episodes(StreamRef.ProviderId(seriesKey), secrets, isInsisted)

    /** Episode [key] of [seriesKey], as [movie] gives a movie. */
    suspend fun episode(seriesKey: String, key: String): Channel {
        val source = reader as? SeriesSource ?: throw MovieUnavailable()
        val episode = series.episode(sourceId, seriesKey, key) ?: throw MovieUnavailable()
        return Channel(name = episode.title, streamUrl = source.episodeUrl(StreamRef.ProviderId(episode.key), episode.extension, secrets), attributes = emptyMap())
    }

    /** What its provider tells of movie [key], asked now. Fails with [MovieUnavailable] for a source that has no movies, as its reader does otherwise. */
    suspend fun movieDetails(key: String, isBrowsed: Boolean = false): MovieDetails {
        val source = reader as? MovieSource ?: throw MovieUnavailable()
        return source.movieDetails(StreamRef.ProviderId(key), secrets, isBrowsed)
    }

    private suspend fun read(key: String): ReadChannel = (store.channel(sourceId, key) as? CacheRead.Readable)?.value ?: throw ChannelUnavailable()
}
