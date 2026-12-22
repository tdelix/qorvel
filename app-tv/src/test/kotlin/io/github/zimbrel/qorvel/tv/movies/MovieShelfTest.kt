package io.github.zimbrel.qorvel.tv.movies

import io.github.zimbrel.qorvel.core.classify.AdultDetector
import io.github.zimbrel.qorvel.core.classify.AdultDictionary
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import org.junit.Assert.assertEquals
import org.junit.Test

/** What a profile is shown of a catalogue. */
class MovieShelfTest {

    private val detector = AdultDetector(AdultDictionary(version = 1, words = listOf("xxx"), stems = emptyList()))
    private val categories = listOf(ReadCategory("1", "Action", 0), ReadCategory("2", "XXX Night", 1))
    private val movies = listOf(
        MovieEntry("11", "Alpha", "1", "mkv"),
        MovieEntry("12", "Beta XXX", "1", "mkv"),
        MovieEntry("21", "Gamma", "2", "mkv"),
        MovieEntry("31", "Delta", null, "mkv"),
    )

    @Test
    fun anAdultCategoryAndAnAdultTitleAreLeftOutUntilTheAdultsAreShown() {
        val shelf = MovieShelf(isRestricted = false, showsAdults = false, detector = detector)
        assertEquals(listOf(MovieCategory("1", "Action"), MovieCategory(null, "None")), shelf.categories(categories, hasUncategorised = true, uncategorisedName = "None"))
        assertEquals(setOf("2"), shelf.hidden(categories))
        assertEquals(listOf("Alpha", "Delta"), movies.filter { shelf.shows(it, shelf.hidden(categories)) }.map { it.name })
    }

    @Test
    fun theAdultsShownEverythingIs() {
        val shelf = MovieShelf(isRestricted = false, showsAdults = true, detector = detector)
        assertEquals(listOf("Action", "XXX Night"), shelf.categories(categories, hasUncategorised = false, uncategorisedName = "None").map { it.name })
        assertEquals(4, movies.filter { shelf.shows(it, shelf.hidden(categories)) }.size)
    }

    @Test
    fun aProfileWithAnAgeCapIsShownNothingForTheProviderGivesNoAgeToTrust() {
        val shelf = MovieShelf(isRestricted = true, showsAdults = true, detector = detector)
        assertEquals(emptyList<MovieCategory>(), shelf.categories(categories, hasUncategorised = true, uncategorisedName = "None"))
        assertEquals(emptyList<MovieEntry>(), movies.filter { shelf.shows(it, shelf.hidden(categories)) })
        assertEquals(true, shelf.isNoneShown)
    }
}
