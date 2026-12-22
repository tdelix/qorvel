package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.secret.decryptOrNull
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadMovie
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/** What [MovieStore.write] kept: [stored] movies, and [refused] that held too much text to be stored. */
data class MovieWrite(val stored: Int, val refused: Int)

/**
 * The cached movie catalogue of the sources (tables `movie_category` and `movie`). It holds no address: the poster addresses
 * are encrypted by [vault], the movies are played from their key and their extension.
 *
 * A write brings the catalogue of its source to the list it read, whole or not at all. The download lasts and encrypting suspends,
 * so no transaction can hold them: each batch is sealed, then staged in a transaction of its own, and the staged movies replace
 * those in place in a single one at the end. A write that fails leaves the catalogue of before as it was.
 *
 * The writes of the store are one at a time, and check that the source still exists.
 */
class MovieStore(
    private val database: QorvelDatabase,
    private val vault: SecretVault,
    private val ioContext: CoroutineContext,
) {
    private val queries = database.movieQueries
    private val writing = Mutex()

    /**
     * Replaces the catalogue of [sourceId] by [categories] and [movies]: what the list no longer has is gone, an empty list included.
     * Null, and nothing written, when the source no longer exists. A failure of [movies] is raised, the catalogue of before kept.
     * A movie holding more text than [ChannelLimits.MAX_OTHER_LENGTH] is not stored, a poster address past
     * [ChannelLimits.MAX_ADDRESS_LENGTH] is dropped from its movie.
     */
    suspend fun write(sourceId: String, categories: List<ReadCategory>, movies: Flow<ReadMovie>): MovieWrite? = writing.withLock {
        try {
            withContext(ioContext) { queries.deleteStagedBySource(sourceId) }
            var refused = 0
            val batch = ArrayList<ReadMovie>(BATCH)
            suspend fun flush(): Boolean {
                if (batch.isEmpty()) return true
                val sealed = seal(batch)
                batch.clear()
                return withContext(ioContext) { stage(sourceId, sealed) }
            }
            var isThere = true
            movies.collect { movie ->
                if (!isThere) return@collect
                val storable = movie.storable()
                if (storable == null) refused++ else batch += storable
                if (batch.size >= BATCH) isThere = flush()
            }
            if (!isThere || !flush()) return@withLock null
            withContext(ioContext) { replace(sourceId, categories, refused) }
        } finally {
            withContext(NonCancellable + ioContext) { queries.deleteStagedBySource(sourceId) }
        }
    }

    private data class Sealed(val movie: ReadMovie, val poster: ByteArray?)

    private suspend fun seal(movies: List<ReadMovie>): List<Sealed> = withContext(ioContext) {
        movies.map { Sealed(it, it.posterUrl?.let { url -> vault.encrypt(url) }) }
    }

    /** False when the source is gone. */
    private fun stage(sourceId: String, batch: List<Sealed>): Boolean = database.transactionWithResult {
        if (database.sourceQueries.selectById(sourceId).executeAsOneOrNull() == null) return@transactionWithResult false
        batch.forEach { (movie, poster) ->
            queries.insertStaged(sourceId, movie.key, movie.name, movie.categoryKey, poster, movie.extension)
        }
        true
    }

    private fun replace(sourceId: String, categories: List<ReadCategory>, refused: Int): MovieWrite? = database.transactionWithResult {
        if (database.sourceQueries.selectById(sourceId).executeAsOneOrNull() == null) return@transactionWithResult null
        queries.deleteBySource(sourceId)
        queries.promoteStaged(sourceId)
        queries.deleteCategoriesBySource(sourceId)
        categories.forEach { queries.insertCategory(sourceId, it.key, it.name.take(ChannelLimits.MAX_GROUP_NAME_LENGTH), it.order.toLong()) }
        MovieWrite(queries.countStaged(sourceId).executeAsOne().toInt(), refused)
    }

    /** The movie categories of [sourceId], in delivery order. */
    suspend fun categories(sourceId: String): List<ReadCategory> = withContext(ioContext) {
        queries.selectCategories(sourceId) { key, name, order -> ReadCategory(key, name, order.toInt()) }.executeAsList()
    }

    /**
     * The movies of [categoryKey] (null: those without one) of [sourceId], by name: the case of the ASCII letters is folded, an
     * accented letter sorts after `z`. A poster that no longer decrypts is none.
     */
    suspend fun movies(sourceId: String, categoryKey: String?): List<ReadMovie> = withContext(ioContext) {
        queries.selectByCategory(sourceId, categoryKey).executeAsList().map { read(it.key, it.name, it.category_key, it.poster_cipher, it.extension) }
    }

    /** The first [limit] movies of [sourceId] whose name holds [text], by name, with the folding of [movies]. */
    suspend fun search(sourceId: String, text: String, limit: Int = SEARCH_LIMIT): List<ReadMovie> = withContext(ioContext) {
        val pattern = "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        queries.selectByName(sourceId, pattern, limit.toLong()).executeAsList().map { read(it.key, it.name, it.category_key, it.poster_cipher, it.extension) }
    }

    /** The movie [key] of [sourceId], null when the catalogue has none. */
    suspend fun movie(sourceId: String, key: String): ReadMovie? = withContext(ioContext) {
        queries.selectByKey(sourceId, key).executeAsOneOrNull()?.let { read(it.key, it.name, it.category_key, it.poster_cipher, it.extension) }
    }

    private suspend fun read(key: String, name: String, categoryKey: String?, poster: ByteArray?, extension: String) =
        ReadMovie(key, name, categoryKey, poster?.let { vault.decryptOrNull(it) }, extension)

    private fun ReadMovie.storable(): ReadMovie? = when {
        key.length + name.length + (categoryKey?.length ?: 0) > ChannelLimits.MAX_OTHER_LENGTH -> null
        (posterUrl?.length ?: 0) > ChannelLimits.MAX_ADDRESS_LENGTH -> copy(posterUrl = null)
        else -> this
    }

    /** Forgets every staged movie, those a killed process left; only while no write runs. */
    suspend fun clearStaged() = writing.withLock { withContext(ioContext) { queries.deleteAllStaged() } }

    private companion object {
        const val BATCH = 500
        const val SEARCH_LIMIT = 200
    }
}
