package io.github.zimbrel.qorvel.ui.movies

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** What the entry of the movies shows: the movies, or the word that the series come later. */
internal enum class TitlesTab { MOVIES, SERIES }

/** Where the viewer is among the movies, held by the screen around: leaving it and turning the device give it back as it was. */
@Stable
class HeldMovies {
    internal var tab by mutableStateOf(TitlesTab.MOVIES)

    /** The category shown whole, null for the rows of all of them. */
    internal var category by mutableStateOf<MovieCategory?>(null)

    /** The movie whose sheet is open. */
    var sheet by mutableStateOf<MovieTitle?>(null)
        private set

    internal val text = TextFieldState()

    /** What the text found, null before the first answer or while it is too short. */
    internal var found by mutableStateOf<FoundMovies?>(null)

    internal val rows = LazyListState()
    private val across = HashMap<Any, LazyListState>()
    internal var grid = LazyGridState()
        private set
    internal val finds = LazyGridState()

    /** Where the row [key] was left. */
    internal fun row(key: Any): LazyListState = across.getOrPut(key) { LazyListState() }

    /** The first movies of each category as they were last read: the rows are there at once, as high, on the way back from a sheet. */
    private val firsts = HashMap<MovieCategory, List<MovieTitle>>()

    internal fun firstOf(category: MovieCategory): List<MovieTitle>? = firsts[category]

    internal fun keepFirst(category: MovieCategory, movies: List<MovieTitle>) {
        firsts[category] = movies
    }

    /** What the rows last showed. */
    internal var shown: MoviesShown? = null

    /** Opens the sheet of [movie], from here or from another screen. */
    fun open(movie: MovieTitle) {
        tab = TitlesTab.MOVIES
        sheet = movie
    }

    internal fun closeSheet() {
        sheet = null
    }

    internal fun openCategory(chosen: MovieCategory) {
        grid = LazyGridState()
        category = chosen
    }
}
