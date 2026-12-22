package io.github.zimbrel.qorvel.tv.movies

import io.github.zimbrel.qorvel.core.classify.MovieTitles
import io.github.zimbrel.qorvel.core.db.MovieStore
import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.search.MovieNames
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A movie, with the name of its category if it has one. */
data class ShelvedMovie(val movie: MovieEntry, val category: String?) {
    /** Its name as it is shown; it is looked for by the one its provider gave it. */
    val title: String = MovieTitles.shown(movie.name)
}

/** The [movies] that answer a text; not [isRead], the catalogue was never read from its provider and holds none yet. */
data class MoviesFound(val movies: List<ShelvedMovie>, val isRead: Boolean = true)

/** The movies as the search of the whole app looks through them: in the catalogue that is there, without ever asking the provider for one. */
interface MovieSearch {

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
 * That of the catalogue of [sourceId]. It keeps the names of the movies: to be let go with the search.
 *
 * @param hasMovies whether the source may have some, known without asking its provider.
 * @param shelf what the profile is shown, read at each search: the adults may be shown or hidden meanwhile.
 */
internal class CatalogueSearch(private val sourceId: String, private val store: suspend () -> MovieStore, private val hasMovies: suspend () -> Boolean, private val shelf: () -> MovieShelf) : MovieSearch {
    private val reading = Mutex()
    private var kept: Pair<MoviesHeld, MovieNames>? = null

    override suspend fun isThere(): Boolean = !shelf().isNoneShown && hasMovies()

    override suspend fun prepare() {
        if (isThere()) names()
    }

    /** Those of the catalogue as it is now, null when none was ever read. One that is being read has more at each time. */
    private suspend fun names(): MovieNames? = reading.withLock {
        val held = store().held(sourceId)
        if (held is MoviesHeld.Nothing) return null
        kept?.takeIf { held is MoviesHeld.Whole && it.first == held }?.second ?: store().names(sourceId).also { kept = held to it }
    }

    override suspend fun find(query: SearchQuery, count: Int): MoviesFound? {
        if (!isThere()) return null
        val names = names() ?: return MoviesFound(emptyList(), isRead = false)
        val shelf = shelf()
        val categories = store().categories(sourceId)
        val hidden = shelf.hidden(categories)
        val byKey = categories.associate { it.key to it.name }
        return MoviesFound(store().find(sourceId, names, query, count) { shelf.shows(it, hidden) }.map { ShelvedMovie(it, byKey[it.categoryKey]) })
    }
}
