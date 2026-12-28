package io.github.zimbrel.qorvel.core.sources.xtream

import io.github.zimbrel.qorvel.core.sources.TitleFacts
import io.github.zimbrel.qorvel.core.sources.long
import io.github.zimbrel.qorvel.core.sources.text
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import kotlinx.serialization.json.JsonObject

/**
 * What the entries of the lists of movies and of series tell to be sorted by, read at [now]. A value that cannot be true is none, and the other
 * fields are then looked at.
 */
internal class XtreamTitleFacts(now: Instant) {
    // A device that lost its clock says 1970: every title would be from a time to come.
    private val today = maxOf(now, NO_EARLIER)
    private val dates = OLDEST_ADDED..today + AHEAD
    private val years = FIRST_YEAR..yearOf(today) + YEARS_AHEAD

    fun ofMovie(entry: JsonObject): TitleFacts = entry.facts("added", MOVIE_YEARS)

    /** A provider tells when it last changed a series, not when it added it. */
    fun ofSeries(entry: JsonObject): TitleFacts = entry.facts("last_modified", SERIES_YEARS)

    private fun JsonObject.facts(added: String, yearFields: List<String>) = TitleFacts(
        addedAt = long(added)?.takeIf { it in 0..MOST_SECONDS }?.let(Instant::fromEpochSeconds)?.takeIf { it in dates },
        year = yearFields.firstNotNullOfOrNull { field -> text(field)?.let { yearIn(it, years) } } ?: text("name")?.let { yearEnding(it) },
        rating = text("rating")?.replace(',', '.')?.toDoubleOrNull()?.takeIf { it > 0 && it <= BEST_RATING },
    )

    /** The year between brackets that ends [title], other brackets alone being after it: `Alpha (2019) [4K]`. Never a title that is a number. */
    private fun yearEnding(title: String): Int? {
        // Only its end is looked at: a provider may write anything in a name.
        val from = (title.length - LONGEST_END).coerceAtLeast(0)
        val end = FINAL_YEAR.find(title.substring(from)) ?: return null
        val isNamed = (0 until from + end.range.first).any { title[it].isLetterOrDigit() }
        return end.groupValues[1].toInt().takeIf { isNamed && it in years }
    }

    private companion object {
        val NO_EARLIER = Instant.parse("2026-12-01T00:00:00Z")

        /** Before, no provider was: a field that is not filled holds 0 or 1. */
        val OLDEST_ADDED = Instant.parse("2000-01-01T00:00:00Z")

        /** What the clocks of a provider and of the device may differ by. */
        val AHEAD = 7.days
        const val MOST_SECONDS = 253_402_300_799L
        const val FIRST_YEAR = 1880

        /** Films are listed before they come out. */
        const val YEARS_AHEAD = 2
        const val BEST_RATING = 10.0
        const val LONGEST_END = 80
        val MOVIE_YEARS = listOf("year", "releaseDate", "release_date", "releasedate")
        val SERIES_YEARS = listOf("releaseDate", "release_date", "releasedate", "year")
        val FINAL_YEAR = Regex("""[(\[] ?([0-9]{4}) ?[)\]]\s*(?:[(\[](?! ?[0-9]{4} ?[)\]])[^()\[\]]*[)\]]\s*)*$""")

        fun yearOf(instant: Instant): Int = instant.toString().substringBefore('-').toInt()
    }
}
