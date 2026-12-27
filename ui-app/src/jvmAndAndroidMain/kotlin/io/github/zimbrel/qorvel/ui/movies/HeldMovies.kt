package io.github.zimbrel.qorvel.ui.movies

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** A title taken out of those begun, or that could not be, without a [title]; [putBack] is null where nothing takes that back. */
internal class TakenOut(val title: String?, val putBack: TakeBack?, val isBack: Boolean = false)

/** Where the viewer is among the movies, or among the series, held by the screen around: leaving it and turning the device give it back as it was. */
@Stable
class HeldMovies {
    /** The category shown whole, null for the rows of all of them. */
    internal var category by mutableStateOf<MovieCategory?>(null)

    /** The movie whose sheet is open. */
    var sheet by mutableStateOf<MovieTitle?>(null)
        private set

    internal val rows = LazyListState()
    private val across = HashMap<Any, LazyListState>()
    internal var grid = LazyGridState()
        private set

    /** Where the row [key] was left. */
    internal fun row(key: Any): LazyListState = across.getOrPut(key) { LazyListState() }

    /** The first movies of each category as they were last read: the rows are there at once, as high, on the way back from a sheet. */
    private val firsts = HashMap<MovieCategory, List<MovieTitle>>()

    internal fun firstOf(category: MovieCategory): List<MovieTitle>? = firsts[category]

    internal fun keepFirst(category: MovieCategory, movies: List<MovieTitle>) {
        firsts[category] = movies
    }

    /** What was last taken out of those begun, for as long as it is told. */
    internal var taken by mutableStateOf<TakenOut?>(null)

    /** What the rows last showed. */
    internal var shown: MoviesShown? = null

    private var onLeft: (() -> Unit)? = null

    /** Opens the sheet of [movie], from here or from another screen: [onLeft] then leads back there, once the viewer closes it. */
    fun open(movie: MovieTitle, onLeft: (() -> Unit)? = null) {
        sheet = movie
        this.onLeft = onLeft
    }

    internal fun closeSheet() {
        sheet = null
        onLeft?.invoke()
        onLeft = null
    }

    /** The viewer came by the menu: closing the sheet leads nowhere else any more. */
    fun settle() {
        onLeft = null
    }

    internal fun openCategory(chosen: MovieCategory) {
        grid = LazyGridState()
        category = chosen
    }
}
