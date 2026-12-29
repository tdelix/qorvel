package io.github.zimbrel.qorvel.ui.movies

import io.github.zimbrel.qorvel.core.classify.AdultDetector
import io.github.zimbrel.qorvel.core.classify.ClassifyDictionaries
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.ui.Viewer

/**
 * What a profile is shown of a catalogue, by the rule of the TV, until both read this one. The provider gives no age of a movie that can be
 * trusted, so a profile with an age cap, as a child's, is shown none: with [isNoneShown] the catalogue is not even asked for, and nothing of
 * it plays. Any other profile is shown no adult category and no adult title until its adult channels are shown.
 */
internal class MovieShelf(val isNoneShown: Boolean, private val showsAdults: Boolean, private val detector: AdultDetector) {

    /** The keys of the categories of [all] that are not shown. */
    fun hidden(all: List<ReadCategory>): Set<String> = when {
        isNoneShown -> all.mapTo(mutableSetOf()) { it.key }
        showsAdults -> emptySet()
        else -> adults(all)
    }

    /** Whether [movie] is shown: neither of a category [hidden] nor of an adult title. */
    fun shows(movie: MovieEntry, hidden: Set<String>): Boolean = !isNoneShown && movie.categoryKey !in hidden && (showsAdults || !detector.isAdult(movie.name))

    /** Whether [movie], one of a catalogue of the categories [all], is for adults, shown or not. */
    fun isAdult(movie: MovieEntry, all: List<ReadCategory>): Boolean = detector.isAdult(movie.name) || movie.categoryKey in adults(all)

    private fun adults(all: List<ReadCategory>) = all.filter { detector.isAdult(it.name) }.mapTo(mutableSetOf()) { it.key }

    companion object {
        private val bundled by lazy { AdultDetector(ClassifyDictionaries.bundled.adult) }

        fun of(viewer: Viewer) = MovieShelf(isNoneShown = !showsMovies(viewer), showsAdults = viewer.adults != null, bundled)

        /** For [isAdult] alone, whoever watches. */
        fun telling() = MovieShelf(isNoneShown = true, showsAdults = false, bundled)
    }
}

/** Whether [viewer] is shown movies at all: not a child, nor a profile with an age cap. */
fun showsMovies(viewer: Viewer): Boolean = !viewer.profile.isChild && viewer.profile.ratingCap == null
