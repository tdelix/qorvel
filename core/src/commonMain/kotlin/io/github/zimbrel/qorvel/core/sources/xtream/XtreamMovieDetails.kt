package io.github.zimbrel.qorvel.core.sources.xtream

import io.github.zimbrel.qorvel.core.sources.MovieDetails
import io.github.zimbrel.qorvel.core.sources.long
import io.github.zimbrel.qorvel.core.sources.text
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.serialization.json.JsonObject

/** The `info` of a `get_vod_info` answer. A field that is missing, empty or of another type leaves the others as they are. */
internal fun JsonObject.toMovieDetails() = MovieDetails(
    summary = summary(MAX_SUMMARY_LENGTH),
    duration = duration(),
    year = DATES.firstNotNullOfOrNull { field -> text(field)?.let { yearIn(it, YEARS) } },
)

/** The summary of a movie, a series or an episode in its `info`, at most [longest] characters of it. */
internal fun JsonObject.summary(longest: Int): String? = SUMMARIES.firstNotNullOfOrNull { field -> text(field)?.takeUnless { it.lowercase() in NO_SUMMARY } }?.bounded(longest)

/** The seconds are often 0 where the hours are told, and the minutes are those of a catalogue of films rather than of the file. */
private fun JsonObject.duration(): Duration? = sequenceOf(
    long("duration_secs")?.takeIf { it in SECONDS }?.seconds,
    text("duration")?.let { clockTime(it) ?: timeInWords(it) },
    long("episode_run_time")?.takeIf { it in SECONDS }?.minutes,
).firstOrNull { it != null && it in LENGTHS }

/** `1:52:00`; null for anything else: two numbers alone may be hours or minutes. */
private fun clockTime(text: String): Duration? {
    val (hours, minutes, seconds) = CLOCK_TIME.matchEntire(text)?.destructured ?: return null
    return hours.toInt().hours + minutes.toInt().minutes + seconds.toInt().seconds
}

/** `112 min`, `1h 52min`; null without a unit: a number alone may be minutes or seconds. */
private fun timeInWords(text: String): Duration? {
    val (hours, minutes) = TIME_IN_WORDS.matchEntire(text)?.destructured ?: return null
    return (hours.toIntOrNull() ?: 0).hours + (minutes.toIntOrNull() ?: 0).minutes
}

/** The first four digits on their own that are one of [years], wherever the provider puts them in its date. */
internal fun yearIn(date: String, years: IntRange): Int? = YEAR.findAll(date).map { it.value.toInt() }.firstOrNull { it in years }

private fun String.bounded(longest: Int): String {
    val end = minOf(length, longest)
    // Never half a character, even of a text that came cut.
    return take(if (this[end - 1].isHighSurrogate()) end - 1 else end)
}

internal val SUMMARIES = listOf("plot", "description")

/** What some write for want of one. */
private val NO_SUMMARY = setOf("null", "false", "n/a")
private val DATES = listOf("releasedate", "release_date", "year")
private val CLOCK_TIME = Regex("([0-9]{1,2}):([0-5]?[0-9]):([0-5]?[0-9])")
private val TIME_IN_WORDS = Regex("(?:([0-9]{1,2}) ?h(?:ours?)?)? ?(?:([0-9]{1,4}) ?m(?:in(?:ute)?s?)?\\.?)?", RegexOption.IGNORE_CASE)
private val YEAR = Regex("(?<![0-9])[0-9]{4}(?![0-9])")

/** From the first film kept to films announced long ahead. */
private val YEARS = 1888..2100
private val LENGTHS = 1.minutes..24.hours

/** What a number may be before it is made a length, for one out of all bounds to stay out of the sums. */
private val SECONDS = 1L..86_400L
internal const val MAX_SUMMARY_LENGTH = 4_000
