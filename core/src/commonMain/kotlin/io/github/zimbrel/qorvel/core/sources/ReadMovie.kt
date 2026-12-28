package io.github.zimbrel.qorvel.core.sources

import kotlinx.coroutines.flow.Flow

/**
 * A movie as a [MovieSource] delivers it: in memory only. [key] is the provider's identifier (Xtream `stream_id`), [extension] the
 * container of the movie (see [isMovieExtension]); the address to play it is never part of it. [toString] leaves out the poster
 * address.
 */
data class ReadMovie(
    override val key: String,
    override val name: String,
    override val categoryKey: String? = null,
    override val posterUrl: String? = null,
    val extension: String,
    override val facts: TitleFacts = TitleFacts.NONE,
) : ReadTitle {
    override fun toString(): String =
        "ReadMovie(key=$key, name=$name, categoryKey=$categoryKey, poster=${if (posterUrl == null) "none" else "set"}, extension=$extension)"
}

/** A movie of the catalogue as a list shows it and as it is played: a [ReadMovie] without its poster, which is read for the movies seen alone. */
data class MovieEntry(val key: String, val name: String, val categoryKey: String?, val extension: String)

/** The movies of a source, which only an Xtream one has. */
interface MovieSource {

    /** The provider's movie categories, in delivery order. Optional: the movies are not what makes a source work. */
    suspend fun movieCategories(secrets: SourceSecrets): List<ReadCategory>

    /**
     * The provider's movies, emitted as they are read: a catalogue may hold tens of thousands of them, asked for in one request,
     * never one per category. [onSkipped] is told, once the list is read to its end, how many entries were left out for want of a
     * usable identifier or container.
     */
    fun movies(secrets: SourceSecrets, onSkipped: (Int) -> Unit = {}): Flow<ReadMovie>

    /**
     * The address to play the movie [streamId] of container [extension] now: composed on each call, it may carry credentials, so it is
     * never stored nor logged.
     */
    suspend fun movieUrl(streamId: StreamRef.ProviderId, extension: String, secrets: SourceSecrets): String

    /**
     * What the provider tells of the movie [streamId]: one request for one movie, for the one the viewer opens, or that is only [isBrowsed].
     * [MovieDetails.NONE] when it tells nothing.
     */
    suspend fun movieDetails(streamId: StreamRef.ProviderId, secrets: SourceSecrets, isBrowsed: Boolean = false): MovieDetails
}

/** Whether [extension] can name the container of a movie: 1 to 5 characters of `a-z0-9`. */
fun isMovieExtension(extension: String): Boolean =
    extension.length in 1..MAX_EXTENSION_LENGTH && extension.all { it in 'a'..'z' || it in '0'..'9' }

private const val MAX_EXTENSION_LENGTH = 5
