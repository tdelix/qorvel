package io.github.zimbrel.qorvel.ui.movies

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.movies.ShownSort
import io.github.zimbrel.qorvel.core.movies.TitleOrder
import io.github.zimbrel.qorvel.core.movies.TitleSort
import io.github.zimbrel.qorvel.tv.movies.OwnLine
import io.github.zimbrel.qorvel.ui.live.HoldsMove
import io.github.zimbrel.qorvel.ui.live.LeavingTicks
import io.github.zimbrel.qorvel.ui.live.ListMove

/** The categories of the source [sourceId] being ticked to be hidden at once, those with these [keys] being so. */
internal data class TickedCategories(val sourceId: String, val keys: Set<String>)

/** Where the viewer is among the movies, or among the series, held by the screen around: leaving it and turning the device give it back as it was. */
@Stable
class HeldMovies : HoldsMove {
    /** The category shown whole, null for the rows of all of them. */
    internal var category by mutableStateOf<MovieCategory?>(null)
        private set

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

    /** What came of the last gesture on the titles, for as long as it is told. */
    internal val told = mutableStateOf<TitleTold?>(null)

    /** The favourites or the playlist shown whole, over the rows; null the rest of the time. */
    internal var ownLine by mutableStateOf<OwnLine?>(null)
        private set
    internal var ownGrid = LazyGridState()
        private set

    /** Where the row of the favourites and of the playlists was left. */
    internal val ownRow = LazyListState()

    internal fun openOwn(line: OwnLine) {
        ownGrid = LazyGridState()
        ownLine = line
    }

    internal fun closeOwn() {
        ownLine = null
    }

    /** The category being moved among those of its source, null the rest of the time. */
    override var move by mutableStateOf<ListMove?>(null)

    /** Those being ticked, null the rest of the time, and the way out of it. */
    internal var ticks by mutableStateOf<TickedCategories?>(null)
    internal val leaving = LeavingTicks()

    /** Whether the categories hidden are shown in place of the rows. */
    internal var showsHidden by mutableStateOf(false)

    internal val isArranging: Boolean get() = move != null || ticks != null

    internal fun endArranging() {
        move = null
        ticks = null
    }

    /** The viewer is shown no title any more: nothing that it did with them stays open. */
    internal fun endGestures() {
        endArranging()
        closeOwn()
        showsHidden = false
    }

    /**
     * How the categories that show are sorted, null until it is known: what the button says. It is not always what was last told of it: what
     * changes by itself, as a catalogue is found to have dates, moves nothing the viewer is in.
     */
    internal var sort by mutableStateOf<ShownSort?>(null)
        private set
    private var lastTold: ShownSort? = null

    /** The screen was opened, and what shows of it is not sorted yet by what is told now. */
    private var isOpening = false

    /** The keys are on something of the lists. */
    internal var hasFocus = false

    /** Nothing was gone through, down nor across: what shows may change its order. */
    private val isAtStart: Boolean get() = !hasFocus && rows.isAtStart && across.all { (key, row) -> key !is MovieCategory || row.isAtStart }

    internal fun enter() {
        isOpening = true
    }

    /** The sort is [now] told to be this one: the rows follow it when they are at their start, or as the screen opens. */
    internal fun follow(now: ShownSort) {
        lastTold = now
        val shown = sort
        sort = if (shown == null || category == null && (isOpening || isAtStart)) now
        else ShownSort(shown.inUse, TitleOrder.entries.filter { it in now.offered || it == shown.inUse.order })
        isOpening = false
    }

    /** The viewer chose [chosen]: at once, wherever they are. */
    internal fun sortBy(chosen: TitleSort) {
        lastTold = lastTold?.copy(inUse = chosen)
        sort = sort?.copy(inUse = chosen)
    }

    /** Whether a list whose titles are read again is to stay on its first ones, for those that come before them to show. */
    internal fun staysAtStart(list: LazyListState): Boolean = !hasFocus && list.isAtStart

    internal fun staysAtStart(list: LazyGridState): Boolean = !hasFocus && list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0

    /** Something is to come above the rows that are there: at their start, they would stay on the one they show first, with it out of sight. */
    internal fun showWhatComesAbove() {
        if (staysAtStart(rows)) rows.requestScrollToItem(0)
    }

    private val LazyListState.isAtStart: Boolean get() = firstVisibleItemIndex == 0 && firstVisibleItemScrollOffset == 0

    /** By the place of a list, the row of a category or the grid, how what it last showed was sorted. */
    private val sorted = HashMap<Any, TitleSort>()

    /** What the list at [place] shows is now sorted by [sort]: whether it was by another one before. */
    internal fun isSortedAnew(place: Any, sort: TitleSort?): Boolean = sort != null && sorted.put(place, sort).let { it != null && it != sort }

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
        sort = lastTold
    }

    internal fun closeCategory() {
        category = null
        sort = lastTold
    }
}
