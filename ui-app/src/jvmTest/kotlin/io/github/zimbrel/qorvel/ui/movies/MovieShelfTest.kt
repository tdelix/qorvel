package io.github.zimbrel.qorvel.ui.movies

import io.github.zimbrel.qorvel.core.classify.AdultDetector
import io.github.zimbrel.qorvel.core.classify.AdultDictionary
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.ui.Viewer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What a profile is shown of a catalogue. */
class MovieShelfTest {
    private val detector = AdultDetector(AdultDictionary(version = 1, words = listOf("xxx"), stems = emptyList()))
    private val categories = listOf(ReadCategory("1", "Action", 0), ReadCategory("2", "XXX Night", 1))
    private val movies = listOf(MovieEntry("11", "Alpha", "1", "mkv"), MovieEntry("12", "Beta XXX", "1", "mkv"), MovieEntry("21", "Gamma", "2", "mkv"), MovieEntry("31", "Delta", null, "mkv"))

    private fun shownBy(shelf: MovieShelf) = movies.filter { shelf.shows(it, shelf.hidden(categories)) }.map { it.name }

    @Test
    fun anAdultCategoryAndAnAdultTitleAreLeftOutUntilTheAdultsAreShown() {
        assertEquals(listOf("Alpha", "Delta"), shownBy(MovieShelf(isNoneShown = false, showsAdults = false, detector)))
        assertEquals(4, shownBy(MovieShelf(isNoneShown = false, showsAdults = true, detector)).size)
    }

    @Test
    fun aProfileWithAnAgeCapOrAChildIsShownNothing() {
        assertEquals(emptyList(), shownBy(MovieShelf(isNoneShown = true, showsAdults = true, detector)))
        fun viewer(isChild: Boolean, cap: Int?) = Viewer(ViewerProfile("1", "Somebody", null, isChild = isChild, ratingCap = cap))
        assertTrue(showsMovies(viewer(isChild = false, cap = null)))
        assertFalse(showsMovies(viewer(isChild = true, cap = null)))
        assertFalse(showsMovies(viewer(isChild = false, cap = 16)))
        assertTrue(MovieShelf.of(viewer(isChild = false, cap = 16)).isNoneShown)
    }

    @Test
    fun aMovieIsForAdultsByItsTitleOrItsCategoryWhoeverWatches() {
        for (showsAdults in listOf(false, true)) {
            val shelf = MovieShelf(isNoneShown = false, showsAdults, detector)
            assertEquals(listOf("Beta XXX", "Gamma"), movies.filter { shelf.isAdult(it, categories) }.map { it.name })
        }
    }
}
