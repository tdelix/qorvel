package io.github.zimbrel.qorvel.core.sources

import kotlinx.coroutines.flow.Flow

/**
 * A series as a [SeriesSource] delivers it, without its episodes; [key] is the provider's identifier (Xtream `series_id`), [summary] what is told
 * of it there, cut short. [toString] leaves out the poster address.
 */
data class ReadSeries(
    override val key: String,
    override val name: String,
    override val categoryKey: String? = null,
    override val posterUrl: String? = null,
    val summary: String? = null,
    override val facts: TitleFacts = TitleFacts.NONE,
) : ReadTitle {
    override fun toString(): String = "ReadSeries(key=$key, name=$name, categoryKey=$categoryKey, poster=${if (posterUrl == null) "none" else "set"})"
}

/** A series of the catalogue as a list shows it: a [ReadSeries] without its poster, which is read for the series seen alone. */
data class SeriesEntry(val key: String, val name: String, val categoryKey: String?)

/**
 * An episode of a series, as its provider tells it and as it is kept. The address to play it is never part of it.
 *
 * @param key the provider's identifier of the episode, which it is played from.
 * @param season 0 for the specials, as most providers have it.
 * @param number its place in the season, null when the provider gives none.
 * @param title as the provider writes it, empty when it gives none.
 * @param extension the container of the episode (see [isMovieExtension]).
 */
data class EpisodeEntry(val key: String, val season: Int, val number: Int?, val title: String, val durationMs: Long?, val extension: String)

/**
 * An episode as a [SeriesSource] delivers it, with its [summary] as [MovieDetails] has that of a movie, but shorter. [toString] leaves out the
 * address of its image, which may carry the account.
 */
data class ReadEpisode(val entry: EpisodeEntry, val imageUrl: String? = null, val summary: String? = null) {
    override fun toString(): String = "ReadEpisode($entry, image=${if (imageUrl == null) "none" else "set"})"
}

/** The episodes of a series, and the [summary] of the series, null when its provider tells none. */
class ReadEpisodes(private val episodes: List<ReadEpisode>, val summary: String? = null) : List<ReadEpisode> by episodes

/** The series of a source, which only an Xtream one has. */
interface SeriesSource {

    /** The provider's series categories, in delivery order. Optional: the series are not what makes a source work. */
    suspend fun seriesCategories(secrets: SourceSecrets): List<ReadCategory>

    /** The provider's series, emitted as they are read, from one request; [onSkipped] as for [MovieSource.movies]. */
    fun series(secrets: SourceSecrets, onSkipped: (Int) -> Unit = {}): Flow<ReadSeries>

    /**
     * The episodes of the series [seriesId], by season then by number; none for a series that has none. A request for each series: only for one
     * the viewer opened, never for those of a list.
     *
     * @param isInsisted the viewer asks again after a refusal: it is sent all the same, unless the server is to be left alone altogether.
     */
    suspend fun episodes(seriesId: StreamRef.ProviderId, secrets: SourceSecrets, isInsisted: Boolean = false): ReadEpisodes

    /** The address to play the episode [episodeId] of container [extension] now, as [MovieSource.movieUrl] gives that of a movie. */
    suspend fun episodeUrl(episodeId: StreamRef.ProviderId, extension: String, secrets: SourceSecrets): String
}
