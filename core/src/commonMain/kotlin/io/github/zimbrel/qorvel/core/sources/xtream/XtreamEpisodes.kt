package io.github.zimbrel.qorvel.core.sources.xtream

import io.github.zimbrel.qorvel.core.sources.EpisodeEntry
import io.github.zimbrel.qorvel.core.sources.ReadEpisode
import io.github.zimbrel.qorvel.core.sources.int
import io.github.zimbrel.qorvel.core.sources.isMovieExtension
import io.github.zimbrel.qorvel.core.sources.long
import io.github.zimbrel.qorvel.core.sources.text
import io.github.zimbrel.qorvel.core.sources.webLogo
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * The episodes of the `episodes` of a `get_series_info` answer, by season then by number, those without a number last. Most panels
 * give an object of seasons, each a list of episodes; some a list of them, or an object in place of a list. An episode without a usable
 * `id` or `container_extension` is left out, and one given twice is kept once. `direct_source`, which may carry the account, is read nowhere.
 */
internal fun xtreamEpisodes(episodes: JsonElement?): List<ReadEpisode> {
    val read = mutableListOf<ReadEpisode>()
    fun collect(element: JsonElement?, season: Int?, depth: Int) {
        when {
            element is JsonObject && "id" in element -> element.toEpisode(season)?.let { read += it }
            depth == DEEPEST -> Unit
            // The keys inside a season are those of a list, not of other seasons.
            element is JsonObject -> element.forEach { (key, inside) -> collect(inside, season ?: key.toIntOrNull(), depth + 1) }
            element is JsonArray -> element.forEach { collect(it, season, depth + 1) }
        }
    }
    collect(episodes, season = null, depth = 0)
    return read.distinctBy { it.entry.key }.sortedWith(compareBy({ it.entry.season }, { it.entry.number ?: Int.MAX_VALUE }))
}

private fun JsonObject.toEpisode(season: Int?): ReadEpisode? {
    val id = providerIdOf("id")?.id ?: return null
    val extension = text("container_extension")?.lowercase()?.takeIf(::isMovieExtension) ?: return null
    val info = get("info") as? JsonObject
    val entry = EpisodeEntry(
        key = id,
        season = season ?: int("season") ?: FIRST_SEASON,
        number = int("episode_num"),
        title = text("title").orEmpty(),
        durationMs = info?.durationMs(),
        extension = extension,
    )
    return ReadEpisode(entry, info?.webLogo("movie_image") ?: info?.webLogo("cover_big"), info?.summary(MAX_EPISODE_SUMMARY_LENGTH))
}

private fun JsonObject.durationMs(): Long? {
    val seconds = long("duration_secs")?.takeIf { it > 0 } ?: text("duration")?.asSeconds() ?: return null
    return (seconds * 1_000).takeIf { seconds in 1..LONGEST_SECONDS }
}

/** The seconds of `01:23:45`; null for any other text. */
private fun String.asSeconds(): Long? {
    val parts = split(':').map { it.toLongOrNull()?.takeIf { part -> part in 0..99 } ?: return null }
    return if (parts.size == 3) parts[0] * 3_600 + parts[1] * 60 + parts[2] else null
}

/** Seasons, their episodes, one episode. */
private const val DEEPEST = 2
private const val FIRST_SEASON = 1
private const val LONGEST_SECONDS = 24 * 3_600L

/**
 * What is read of a `get_series_info` answer, for the rest to be left out as it arrives: a daily series has thousands of episodes, each with
 * its plot. One for each answer: the summaries of its episodes have [SUMMARIES_SIZE] in all, those that come after are left out.
 */
internal class SeriesMembers : JsonMembers.Rule {
    private var left = SUMMARIES_SIZE
    private var isOfEpisode = false

    /** What is right under `episodes` is read whatever its name, that of a season; the summary of the series is as deep, under `info`. */
    override fun keeps(name: String, depth: Int): Boolean = when {
        depth == UNDER_EPISODES -> true
        name in SUMMARIES -> depth > UNDER_EPISODES && left >= EPISODE_SUMMARY_SIZE
        else -> name in READ || name.isNotEmpty() && name.all { it in '0'..'9' }
    }

    override fun longest(name: String, depth: Int): Int? {
        isOfEpisode = depth > UNDER_EPISODES
        return if (name !in SUMMARIES) null else if (isOfEpisode) EPISODE_SUMMARY_SIZE else MAX_SUMMARY_LENGTH * BYTES_AT_MOST
    }

    override fun onBounded(size: Int) {
        if (isOfEpisode) left -= size
    }

    companion object {
        /** In bytes: a third of all that is read, for a long series not to be refused for them. */
        const val SUMMARIES_SIZE = 1024 * 1024

        /** Those of one character, escaped. */
        private const val BYTES_AT_MOST = 6
        private const val EPISODE_SUMMARY_SIZE = MAX_EPISODE_SUMMARY_LENGTH * BYTES_AT_MOST
    }
}

internal const val MAX_EPISODE_SUMMARY_LENGTH = 500

/** That of a series among all those of a catalogue. */
internal const val MAX_LISTED_SUMMARY_LENGTH = 500

private const val UNDER_EPISODES = 2
private val READ = setOf(
    "episodes", "info", "seasons", "user_info", "id", "container_extension", "season", "episode_num", "title", "duration_secs", "duration",
    "movie_image", "cover_big",
)
