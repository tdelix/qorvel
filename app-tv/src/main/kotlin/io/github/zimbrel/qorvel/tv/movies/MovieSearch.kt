package io.github.zimbrel.qorvel.tv.movies

import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.overlay.CategoryArrangement
import io.github.zimbrel.qorvel.core.search.MovieNames
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A movie, or a series, with the name of its category if it has one. */
data class ShelvedMovie(val movie: MovieEntry, val category: String?) {
    /** Its name as it is shown; it is looked for by the one its provider gave it. */
    val title: String = movie.title
}

/** The [movies] that answer a text; not [isRead], the catalogue was never read from its provider and holds none yet. */
data class MoviesFound(val movies: List<ShelvedMovie>, val isRead: Boolean = true)

/** The movies, or the series, as the search of the whole app looks through them: in the catalogue that is there, without ever asking the provider for one. */
interface MovieSearch {

    /** Where the profile keeps those it chose, as beside the wall; null where it has no lists. */
    val lists: OwnLists? get() = null

    /** Whether there may be movies to find: not for a profile that is shown none, nor for a source that has none. */
    suspend fun isThere(): Boolean

    /** Makes the first [find] as quick as those after it. */
    suspend fun prepare()

    /** At most [count] movies; null when there are none to be found, whatever is asked for. */
    suspend fun find(query: SearchQuery, count: Int): MoviesFound?

    object None : MovieSearch {
        override suspend fun isThere() = false
        override suspend fun prepare() = Unit
        override suspend fun find(query: SearchQuery, count: Int): MoviesFound? = null
    }
}

/**
 * That of the catalogue in [store]. It keeps the names of its titles: to be let go with the search.
 *
 * @param hasTitles whether the source may have some, known without asking its provider.
 * @param arrangement what the profile did of the categories: nothing is found in one it hid.
 * @param shelf what the profile is shown, read at each search: the adults may be shown or hidden meanwhile.
 */
internal class CatalogueSearch(
    private val store: Store,
    private val hasTitles: suspend () -> Boolean,
    private val arrangement: suspend () -> CategoryArrangement,
    private val shelf: () -> MovieShelf,
) : MovieSearch {

    /** Where the titles of one source are kept, movies or series. */
    interface Store {
        suspend fun held(): MoviesHeld
        suspend fun categories(): List<ReadCategory>
        suspend fun names(): MovieNames
        suspend fun find(names: MovieNames, query: SearchQuery, count: Int, isShown: (MovieEntry) -> Boolean): List<MovieEntry>
    }

    private val reading = Mutex()
    private var kept: Pair<MoviesHeld, MovieNames>? = null

    override suspend fun isThere(): Boolean = !shelf().isNoneShown && hasTitles()

    override suspend fun prepare() {
        if (isThere()) names()
    }

    /** Those of the catalogue as it is now, null when none was ever read. One that is being read has more at each time. */
    private suspend fun names(): MovieNames? = reading.withLock {
        val held = store.held()
        if (held is MoviesHeld.Nothing) return null
        kept?.takeIf { held is MoviesHeld.Whole && it.first == held }?.second ?: store.names().also { kept = held to it }
    }

    override suspend fun find(query: SearchQuery, count: Int): MoviesFound? {
        if (!isThere()) return null
        val names = names() ?: return MoviesFound(emptyList(), isRead = false)
        val shelf = shelf()
        val categories = store.categories()
        val hidden = shelf.hidden(categories) + arrangement().hidden
        val byKey = categories.associate { it.key to it.name }
        return MoviesFound(store.find(names, query, count) { shelf.shows(it, hidden) }.map { ShelvedMovie(it, byKey[it.categoryKey]) })
    }
}
