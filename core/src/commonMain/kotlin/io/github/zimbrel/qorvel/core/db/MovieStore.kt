package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.search.MovieNames
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.secret.decryptOrNull
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadMovie
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Instant

/** What [MovieStore.write] kept: [stored] movies, and [refused] that held too much text to be stored. */
data class MovieWrite(val stored: Int, val refused: Int)

/** What the cache holds of the movies of a source. */
sealed interface MoviesHeld {
    data object Nothing : MoviesHeld

    /** What a first read left before its end, or has stored so far. */
    data object Part : MoviesHeld

    /** The whole catalogue, read at [readAt]; null when it is to be read again whatever its age. */
    data class Whole(val readAt: Instant?) : MoviesHeld
}

/** Some of the movies asked for: all of them when [isWhole]. */
data class MoviePage(val movies: List<MovieEntry>, val isWhole: Boolean)

/**
 * The cached movie catalogue of the sources (tables `movie_category` and `movie`). It holds no address: the poster addresses
 * are encrypted by [vault] and read for one movie at a time, the movies are played from their key and their extension.
 *
 * A write brings the catalogue of its source to the list it read. Over a whole catalogue, whole or not at all: the download lasts and
 * encrypting suspends, so no transaction can hold them; each batch is sealed, then staged in a transaction of its own, and the staged
 * movies replace those in place in a single one at the end. A write that fails leaves the catalogue of before as it was. Where there is
 * none, the movies are stored as they come, to be seen meanwhile, and what a write that fails stored stays, as [MoviesHeld.Part].
 *
 * The writes of the store are one at a time, and stop when the source is gone, or no longer what it was as they began: its movies may be
 * those of another provider.
 *
 * Whether the catalogue is whole, and when it was read, is kept in `device_setting`: this device only, as the catalogue itself.
 */
class MovieStore(
    private val database: QorvelDatabase,
    private val vault: SecretVault,
    private val clock: Clock,
    private val ioContext: CoroutineContext,
) {
    private val queries = database.movieQueries
    private val settings = database.deviceSettingQueries
    private val writing = Mutex()

    /** What is there of the movies of [sourceId]. */
    suspend fun held(sourceId: String): MoviesHeld = withContext(ioContext) { heldNow(sourceId) }

    private fun heldNow(sourceId: String): MoviesHeld = when (val read = settings.selectByKey(readKey(sourceId)).executeAsOneOrNull()?.value_) {
        PART -> MoviesHeld.Part
        // Also what a version that kept no date stored: only whole.
        null -> if (queries.selectKeys(sourceId, 1).executeAsList().isEmpty()) MoviesHeld.Nothing else MoviesHeld.Whole(readAt = null)
        else -> MoviesHeld.Whole(read.toLongOrNull()?.let(Instant::fromEpochMilliseconds))
    }

    /** The catalogue of [sourceId] is to be read again, whatever its age; it stays meanwhile. */
    suspend fun expire(sourceId: String) = withContext(ioContext) {
        database.transaction { if (heldNow(sourceId) is MoviesHeld.Whole) settings.deleteByKey(readKey(sourceId)) }
    }

    /**
     * Brings the catalogue of [sourceId] to [categories] and [movies]: what the list no longer has is gone, an empty list included.
     * Null when the source no longer exists or changed meanwhile. A failure of [movies] is raised.
     * A movie holding more text than [ChannelLimits.MAX_OTHER_LENGTH] is not stored, a poster address past
     * [ChannelLimits.MAX_ADDRESS_LENGTH] is dropped from its movie.
     *
     * @param onStored more of a catalogue that is not whole yet is there to be read: its categories, then movies.
     */
    suspend fun write(sourceId: String, categories: List<ReadCategory>, movies: Flow<ReadMovie>, onStored: () -> Unit = {}): MovieWrite? = writing.withLock {
        val (held, source) = withContext(ioContext) { heldNow(sourceId) to stamp(sourceId) }
        if (source == null) return@withLock null
        if (held is MoviesHeld.Whole) replaceWhole(sourceId, source, categories, movies) else storeAsRead(sourceId, source, categories, movies, onStored)
    }

    private suspend fun replaceWhole(sourceId: String, source: Long, categories: List<ReadCategory>, movies: Flow<ReadMovie>): MovieWrite? = try {
        withContext(ioContext) { queries.deleteStagedBySource(sourceId) }
        val refused = movies.inBatches { batch ->
            inPlace(sourceId, source) { batch.forEach { (movie, poster) -> queries.insertStaged(sourceId, movie.key, movie.name, movie.categoryKey, poster, movie.extension) } }
        }
        if (refused == null) null else withContext(ioContext) { replace(sourceId, source, categories, refused) }
    } finally {
        withContext(NonCancellable + ioContext) { queries.deleteStagedBySource(sourceId) }
    }

    private suspend fun storeAsRead(sourceId: String, source: Long, categories: List<ReadCategory>, movies: Flow<ReadMovie>, onStored: () -> Unit): MovieWrite? {
        // What an earlier read that was cut stored and this one has not come to.
        val left = withContext(ioContext) { queries.selectKeys(sourceId, NO_LIMIT).executeAsList().toMutableSet() }
        val isThere = withContext(ioContext) {
            inPlace(sourceId, source) {
                settings.replace(readKey(sourceId), PART, clock.now().toEpochMilliseconds())
                writeCategories(sourceId, categories)
            }
        }
        if (!isThere) return null
        onStored()
        val stored = mutableSetOf<String>()
        val refused = movies.inBatches { batch ->
            val isStored = inPlace(sourceId, source) { batch.forEach { (movie, poster) -> queries.replace(sourceId, movie.key, movie.name, movie.categoryKey, poster, movie.extension) } }
            batch.forEach { (movie, _) -> stored += movie.key }
            isStored.also { if (it) onStored() }
        } ?: return null
        left -= stored
        val isWhole = withContext(ioContext) {
            inPlace(sourceId, source) {
                left.forEach { queries.deleteOne(sourceId, it) }
                noteWhole(sourceId, stored.size)
            }
        }
        return if (isWhole) MovieWrite(stored.size, refused) else null
    }

    /** Stores the movies by batches of [BATCH] with [store], which tells whether to go on; how many were refused, null once it did not. */
    private suspend fun Flow<ReadMovie>.inBatches(store: (List<Sealed>) -> Boolean): Int? {
        var refused = 0
        val batch = ArrayList<ReadMovie>(BATCH)
        suspend fun flush(): Boolean {
            if (batch.isEmpty()) return true
            val sealed = seal(batch)
            batch.clear()
            return withContext(ioContext) { store(sealed) }
        }
        var isThere = true
        collect { movie ->
            if (!isThere) return@collect
            val storable = movie.storable()
            if (storable == null) refused++ else batch += storable
            if (batch.size >= BATCH) isThere = flush()
        }
        return refused.takeIf { isThere && flush() }
    }

    private data class Sealed(val movie: ReadMovie, val poster: ByteArray?)

    private suspend fun seal(movies: List<ReadMovie>): List<Sealed> = withContext(ioContext) {
        movies.map { Sealed(it, it.posterUrl?.let { url -> vault.encrypt(url) }) }
    }

    /** What tells the source as the user set it from what it becomes; null when it is gone. */
    private fun stamp(sourceId: String): Long? = database.sourceQueries.selectById(sourceId).executeAsOneOrNull()?.updated_at

    /** Runs [write] in a transaction; false, and nothing written, when the source is gone or changed since [source]. */
    private fun inPlace(sourceId: String, source: Long, write: () -> Unit): Boolean = database.transactionWithResult {
        if (stamp(sourceId) != source) return@transactionWithResult false
        write()
        true
    }

    private fun replace(sourceId: String, source: Long, categories: List<ReadCategory>, refused: Int): MovieWrite? {
        var stored = 0
        val isWritten = inPlace(sourceId, source) {
            queries.deleteBySource(sourceId)
            queries.promoteStaged(sourceId)
            writeCategories(sourceId, categories)
            stored = queries.countStaged(sourceId).executeAsOne().toInt()
            noteWhole(sourceId, stored)
        }
        return if (isWritten) MovieWrite(stored, refused) else null
    }

    private fun writeCategories(sourceId: String, categories: List<ReadCategory>) {
        queries.deleteCategoriesBySource(sourceId)
        categories.forEach { queries.insertCategory(sourceId, it.key, it.name.take(ChannelLimits.MAX_GROUP_NAME_LENGTH), it.order.toLong()) }
    }

    /** A catalogue without a movie is none: it is asked for at each opening. */
    private fun noteWhole(sourceId: String, stored: Int) {
        val now = clock.now().toEpochMilliseconds()
        if (stored == 0) settings.deleteByKey(readKey(sourceId)) else settings.replace(readKey(sourceId), now.toString(), now)
    }

    /** The movie categories of [sourceId], in delivery order. */
    suspend fun categories(sourceId: String): List<ReadCategory> = withContext(ioContext) {
        queries.selectCategories(sourceId) { key, name, order -> ReadCategory(key, name, order.toInt()) }.executeAsList()
    }

    /**
     * The movies of [categoryKey] (null: those without one) of [sourceId], by name, the first [limit] alone if it is given: the case of
     * the ASCII letters is folded, an accented letter sorts after `z`. Those [isShown] refuses are left out, before anyone sees them.
     */
    suspend fun movies(sourceId: String, categoryKey: String?, limit: Int? = null, isShown: (MovieEntry) -> Boolean = { true }): MoviePage = withContext(ioContext) {
        val read = queries.selectByCategory(sourceId, categoryKey, limit?.toLong() ?: NO_LIMIT, ::MovieEntry).executeAsList()
        MoviePage(read.filter(isShown), isWhole = limit == null || read.size < limit)
    }

    /** The first [limit] movies of [sourceId] whose name holds [text], by name, with the folding of [movies] and what [isShown] refuses left out. */
    suspend fun search(sourceId: String, text: String, limit: Int = SEARCH_LIMIT, isShown: (MovieEntry) -> Boolean = { true }): List<MovieEntry> = withContext(ioContext) {
        val pattern = "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        queries.selectByName(sourceId, pattern, limit.toLong(), ::MovieEntry).executeAsList().filter(isShown)
    }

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

    private fun ReadMovie.storable(): ReadMovie? = when {
        key.length + name.length + (categoryKey?.length ?: 0) > ChannelLimits.MAX_OTHER_LENGTH -> null
        (posterUrl?.length ?: 0) > ChannelLimits.MAX_ADDRESS_LENGTH -> copy(posterUrl = null)
        else -> this
    }

    /** Forgets every staged movie, those a killed process left; only while no write runs. */
    suspend fun clearStaged() = writing.withLock { withContext(ioContext) { queries.deleteAllStaged() } }

    internal companion object {
        private const val BATCH = 500
        private const val SEARCH_LIMIT = 200
        private const val NO_LIMIT = -1L

        /** In place of the date, while the catalogue is not whole. */
        const val PART = "part"

        /** The key in `device_setting` of when the movies of source [id] were read, in UTC milliseconds: never to be renamed. */
        fun readKey(id: String) = "movies_read:$id"
    }
}
