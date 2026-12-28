package io.github.zimbrel.qorvel.core.db

import app.cash.sqldelight.Query
import io.github.zimbrel.qorvel.core.classify.MovieTitles
import io.github.zimbrel.qorvel.core.movies.TitleOrder
import io.github.zimbrel.qorvel.core.movies.TitleSort
import io.github.zimbrel.qorvel.core.search.MovieNames
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.secret.decryptOrNull
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadMovie
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Instant

/** What a write of a catalogue kept: [stored] movies or series, none of a list too short to be believed, and [refused] that held too much text to be stored. */
data class MovieWrite(val stored: Int, val refused: Int)

/** What the cache holds of a catalogue of a source, its movies or its series. */
sealed interface MoviesHeld {
    data object Nothing : MoviesHeld

    /** What a first read left before its end, or has stored so far. */
    data object Part : MoviesHeld

    /** The whole catalogue, read at [readAt]; null when it is to be read again whatever its age. */
    data class Whole(val readAt: Instant?) : MoviesHeld
}

/** Some of the movies asked for: all of them when [isWhole]. [sort] is how they are sorted, where who reads them did not say. */
data class MoviePage(val movies: List<MovieEntry>, val isWhole: Boolean, val sort: TitleSort? = null)

/**
 * The cached movie catalogue of the sources (tables `movie_category` and `movie`). It holds no address: the poster addresses
 * are encrypted by [vault] and read for one movie at a time, the movies are played from their key and their extension.
 *
 * Its catalogue is written by a [CatalogueWriter].
 *
 * Whether the catalogue is whole, and when it was read, is kept in `device_setting`: this device only, as the catalogue itself.
 */
class MovieStore(
    database: QorvelDatabase,
    private val vault: SecretVault,
    clock: Clock,
    private val ioContext: CoroutineContext,
) {
    private val queries = database.movieQueries
    private val catalogue = CatalogueWriter(database, vault, clock, ioContext, Tables())

    /** What is there of the movies of [sourceId]. */
    suspend fun held(sourceId: String): MoviesHeld = catalogue.held(sourceId)

    /** The catalogue of [sourceId] is to be read again, whatever its age; it stays meanwhile. */
    suspend fun expire(sourceId: String) = catalogue.expire(sourceId)

    /** Brings the catalogue of [sourceId] to [categories] and [movies]: see [CatalogueWriter.write]. */
    suspend fun write(sourceId: String, categories: List<ReadCategory>, movies: Flow<ReadMovie>, onStored: () -> Unit = {}): MovieWrite? =
        catalogue.write(sourceId, categories, movies, onStored)

    /** The movie categories of [sourceId], in delivery order. */
    suspend fun categories(sourceId: String): List<ReadCategory> = withContext(ioContext) {
        queries.selectCategories(sourceId) { key, name, order -> ReadCategory(key, name, order.toInt()) }.executeAsList()
    }

    /**
     * The movies of [categoryKey] (null: those without one) of [sourceId], sorted by [sort], the first [limit] alone if it is given. By name, they are
     * compared by [MovieTitles.sortKey]; so are those of one date, one year or one rating. Those [isShown] refuses are left out, before anyone sees them.
     */
    suspend fun movies(sourceId: String, categoryKey: String?, limit: Int? = null, sort: TitleSort = TitleSort.BY_NAME, isShown: (MovieEntry) -> Boolean = { true }): MoviePage = withContext(ioContext) {
        val read = sorted(sort, sourceId, categoryKey, limit?.toLong() ?: NO_LIMIT).executeAsList()
        MoviePage(read.filter(isShown), isWhole = limit == null || read.size < limit)
    }

    private fun sorted(sort: TitleSort, sourceId: String, categoryKey: String?, limit: Long): Query<MovieEntry> = when (sort.order) {
        TitleOrder.ADDED -> queries.selectByAdded(sourceId, categoryKey, limit, ::MovieEntry)
        TitleOrder.NAME -> if (sort.isReversed) queries.selectByNameDown(sourceId, categoryKey, limit, ::MovieEntry) else queries.selectByCategory(sourceId, categoryKey, limit, ::MovieEntry)
        TitleOrder.YEAR -> if (sort.isReversed) queries.selectByYear(sourceId, categoryKey, limit, ::MovieEntry) else queries.selectByYearDown(sourceId, categoryKey, limit, ::MovieEntry)
        TitleOrder.RATING -> queries.selectByRating(sourceId, categoryKey, limit, ::MovieEntry)
        TitleOrder.PROVIDER -> queries.selectByRank(sourceId, categoryKey, limit, ::MovieEntry)
    }

    /** What the movies of [sourceId] can be sorted by beside their names and the order of their provider, now, then each time it changes. */
    fun sortable(sourceId: String): Flow<Set<TitleOrder>> = catalogue.sortable(sourceId)

    /** The names of all the movies of [sourceId], made ready for [find]: it takes longer than [find] does. */
    suspend fun names(sourceId: String): MovieNames = withContext(ioContext) { MovieNames(queries.selectNames(sourceId, MovieNames::Name).executeAsList()) }

    /** The first [count] movies of [sourceId] that [query] finds in its [names], those gone since and those [isShown] refuses left out. */
    suspend fun find(sourceId: String, names: MovieNames, query: SearchQuery, count: Int, isShown: (MovieEntry) -> Boolean = { true }): List<MovieEntry> = withContext(ioContext) {
        names.find(query).mapNotNull { queries.selectByKey(sourceId, it, ::MovieEntry).executeAsOneOrNull() }.filter(isShown).take(count).toList()
    }

    /** The movie [key] of [sourceId], null when the catalogue has none. */
    suspend fun movie(sourceId: String, key: String): MovieEntry? = withContext(ioContext) { queries.selectByKey(sourceId, key, ::MovieEntry).executeAsOneOrNull() }

    /**
     * The poster address of the movie [key] of [sourceId], to be read for a movie that shows: null when it has none, or one that no longer
     * decrypts.
     */
    suspend fun poster(sourceId: String, key: String): String? = withContext(ioContext) {
        queries.selectPoster(sourceId, key).executeAsOneOrNull()?.poster_cipher?.let { vault.decryptOrNull(it) }
    }

    /** Forgets every staged movie, those a killed process left; only while no write runs. */
    suspend fun clearStaged() = catalogue.clearStaged()

    private inner class Tables : CatalogueTables<ReadMovie> {
        override fun readKey(sourceId: String) = MovieStore.readKey(sourceId)
        override fun keys(sourceId: String, limit: Long) = queries.selectKeys(sourceId, limit).executeAsList()
        override fun withoutPoster(title: ReadMovie) = title.copy(posterUrl = null)
        override fun stage(sourceId: String, title: ReadMovie, poster: ByteArray?, rank: Long) {
            queries.insertStaged(sourceId, title.key, title.name, title.categoryKey, poster, title.extension, title.facts.addedAt?.toEpochMilliseconds(), title.facts.year?.toLong(), title.facts.rating, rank, MovieTitles.sortKey(title.name))
        }

        override fun count(sourceId: String) = queries.countBySource(sourceId).executeAsOne()
        override fun countStaged(sourceId: String) = queries.countStaged(sourceId).executeAsOne()

        override fun promoteStaged(sourceId: String) {
            queries.deleteBySource(sourceId)
            queries.promoteStaged(sourceId)
        }

        override fun clearStaged(sourceId: String?) {
            if (sourceId == null) queries.deleteAllStaged() else queries.deleteStagedBySource(sourceId)
        }

        override fun put(sourceId: String, title: ReadMovie, poster: ByteArray?, rank: Long) {
            queries.replace(sourceId, title.key, title.name, title.categoryKey, poster, title.extension, title.facts.addedAt?.toEpochMilliseconds(), title.facts.year?.toLong(), title.facts.rating, rank, MovieTitles.sortKey(title.name))
        }

        override fun remove(sourceId: String, key: String) {
            queries.deleteOne(sourceId, key)
        }

        override fun writeCategories(sourceId: String, categories: List<ReadCategory>) {
            queries.deleteCategoriesBySource(sourceId)
            categories.forEach { queries.insertCategory(sourceId, it.key, it.name, it.order.toLong()) }
        }
    }

    internal companion object {
        private const val NO_LIMIT = -1L

        /** The key in `device_setting` of when the movies of source [id] were read, in UTC milliseconds: never to be renamed. */
        fun readKey(id: String) = "movies_read:$id"
    }
}
