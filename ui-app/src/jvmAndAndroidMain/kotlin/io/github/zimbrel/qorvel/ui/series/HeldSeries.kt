package io.github.zimbrel.qorvel.ui.series

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.series.SeriesEpisodes
import io.github.zimbrel.qorvel.ui.movies.EndedTitle
import io.github.zimbrel.qorvel.ui.movies.HeldMovies
import io.github.zimbrel.qorvel.ui.movies.MovieTitle

/** Where the viewer is among the series, held as [HeldMovies] is: the catalogue is one as theirs, and each series opened is found again where it was left. */
@Stable
class HeldSeries {
    internal val titles = HeldMovies()
    private val places = HashMap<Pair<String, String>, SeriesPlace>()

    internal fun placeIn(series: MovieTitle): SeriesPlace = places.getOrPut(series.sourceId to series.entry.key) { SeriesPlace() }

    /** As [HeldMovies.open], for the page of [series]. */
    fun open(series: MovieTitle, onLeft: (() -> Unit)? = null) = titles.open(series, onLeft)

    /** As [HeldMovies.settle]. */
    fun settle() = titles.settle()
}

/** Where the viewer is in the page of a series, and what it last showed: it is there at once, as high, on the way back to it. */
@Stable
internal class SeriesPlace {
    /** The season chosen, null for that of the episode to go on with. */
    var season by mutableStateOf<Int?>(null)

    /** The key of the first episode in sight, null as long as the viewer scrolled to none. */
    var top: String? = null

    /** The end for which the list went up to the episode proposed after it. */
    var proposedFor: EndedTitle? = null

    /** Whether all of the summary shows. */
    var isTold by mutableStateOf(false)

    var known: SeriesEpisodes.Known? = null
    var watched: WatchedSeries? = null
    var summary: String? = null
}
