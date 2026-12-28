package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.movies.TitleOrder
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadTitle
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Instant

/** The tables of one kind of catalogue, for a [CatalogueWriter], which calls them where and when it can block. */
internal interface CatalogueTables<T : ReadTitle> {
    /** The key in `device_setting` of when the catalogue of [sourceId] was read, in UTC milliseconds: never to change. */
    fun readKey(sourceId: String): String

    /** The keys of the titles there, [limit] of them at most, a negative one being none. */
    fun keys(sourceId: String, limit: Long): List<String>
    fun withoutPoster(title: T): T
    /** [rank] is its place in the answer of the provider. */
    fun stage(sourceId: String, title: T, poster: ByteArray?, rank: Long)

    /** How many titles there are. */
    fun count(sourceId: String): Long
    fun countStaged(sourceId: String): Long

    /** The staged titles take the place of those of the source. */
    fun promoteStaged(sourceId: String)

    /** Of every source for a null one. */
    fun clearStaged(sourceId: String?)
    fun put(sourceId: String, title: T, poster: ByteArray?, rank: Long)
    fun remove(sourceId: String, key: String)
    fun writeCategories(sourceId: String, categories: List<ReadCategory>)

    /** In the transaction that makes the catalogue whole: what depends on a title that is gone goes too. */
    fun onWhole(sourceId: String) = Unit
}

/**
 * Writes the catalogues kept in [tables].
 *
 * A write brings the catalogue of its source to the list it read. Over a whole catalogue, whole or not at all: the download lasts and
 * encrypting suspends, so no transaction can hold them; each batch is sealed, then staged in a transaction of its own, and the staged
 * titles replace those in place in a single one at the end. A write that fails leaves the catalogue of before as it was, and so does one too
 * short to be believed ([ShrunkLists]), which is as good as read: its provider is not asked again before its time. Where there is
 * none, the titles are stored as they come, to be seen meanwhile, and what a write that fails stored stays, as [MoviesHeld.Part].
 *
 * The writes are one at a time, and stop when the source is gone, or no longer what it was as they began: its catalogue may be that of
 * another provider.
 */
internal class CatalogueWriter<T : ReadTitle>(
    private val database: QorvelDatabase,
    private val vault: SecretVault,
    private val clock: Clock,
    private val ioContext: CoroutineContext,
    private val tables: CatalogueTables<T>,
) {
    private val settings = database.deviceSettingQueries
    private val shrunkLists = ShrunkLists(database) { shrunkKey(tables.readKey(it)) }
    private val writing = Mutex()

    suspend fun held(sourceId: String): MoviesHeld = withContext(ioContext) { heldNow(sourceId) }

    private fun heldNow(sourceId: String): MoviesHeld = when (val read = settings.selectByKey(tables.readKey(sourceId)).executeAsOneOrNull()?.value_) {
        PART -> MoviesHeld.Part
        // Also what a version that kept no date stored: only whole.
        null -> if (tables.keys(sourceId, 1).isEmpty()) MoviesHeld.Nothing else MoviesHeld.Whole(readAt = null)
        else -> MoviesHeld.Whole(read.toLongOrNull()?.let(Instant::fromEpochMilliseconds))
    }

    /** What the titles of [sourceId] can be sorted by beside what they always can, now, then each time it changes: nothing of a catalogue that was read before it was kept. */
    fun sortable(sourceId: String): Flow<Set<TitleOrder>> {
        val query = settings.selectByKey(sortableKey(tables.readKey(sourceId)))
        return query.changes().map { ordersOf(query.executeAsOneOrNull()?.value_) }.distinctUntilChanged().flowOn(ioContext)
    }

    private fun ordersOf(noted: String?): Set<TitleOrder> = noted.orEmpty().split(',').let { keys -> TitleOrder.entries.filterTo(mutableSetOf()) { it.key in keys } }

    /**
     * In a transaction. It is written only when it changes, for those who follow it. Those of a catalogue that is not [isWhole] come beside the ones
     * there are: what the titles have varies from one batch to the next, and an order does not come and go with it.
     */
    private fun noteSortable(sourceId: String, tally: SortableTally, isWhole: Boolean) {
        val key = sortableKey(tables.readKey(sourceId))
        val before = ordersOf(settings.selectByKey(key).executeAsOneOrNull()?.value_)
        val now = if (isWhole) tally.orders() else before + tally.orders()
        if (now == before) return
        if (now.isEmpty()) settings.deleteByKey(key) else settings.replace(key, TitleOrder.entries.filter { it in now }.joinToString(",") { it.key }, clock.now().toEpochMilliseconds())
    }

    suspend fun expire(sourceId: String) = withContext(ioContext) {
        database.transaction {
            val read = settings.selectByKey(tables.readKey(sourceId)).executeAsOneOrNull()
            if (read != null && read.value_ != PART) settings.replace(read.key, EXPIRED, clock.now().toEpochMilliseconds())
        }
    }

    /**
     * Brings the catalogue of [sourceId] to [categories] and [titles]: what the list no longer has is gone, an empty list included.
     * Null when the source no longer exists or changed meanwhile. A failure of [titles] is raised.
     * A title holding more text than [ChannelLimits.MAX_OTHER_LENGTH] is not stored, a poster address past
     * [ChannelLimits.MAX_ADDRESS_LENGTH] is dropped from its title.
     *
     * @param onStored more of a catalogue that is not whole yet is there to be read: its categories, then titles.
     */
    suspend fun write(sourceId: String, categories: List<ReadCategory>, titles: Flow<T>, onStored: () -> Unit): MovieWrite? = writing.withLock {
        val (held, source) = withContext(ioContext) { heldNow(sourceId) to database.stampOf(sourceId) }
        if (source == null) return@withLock null
        if (held is MoviesHeld.Whole) replaceWhole(sourceId, source, categories, titles) else storeAsRead(sourceId, source, categories, titles, onStored)
    }

    private suspend fun replaceWhole(sourceId: String, source: Long, categories: List<ReadCategory>, titles: Flow<T>): MovieWrite? = try {
        withContext(ioContext) { tables.clearStaged(sourceId) }
        val tally = SortableTally()
        val refused = titles.inBatches { batch ->
            batch.forEach { tally.add(it.title.facts) }
            database.inPlace(sourceId, source) { batch.forEach { tables.stage(sourceId, it.title, it.poster, it.rank) } }
        }
        if (refused == null) null else withContext(ioContext) { replace(sourceId, source, categories, refused, tally) }
    } finally {
        withContext(NonCancellable + ioContext) { tables.clearStaged(sourceId) }
    }

    private suspend fun storeAsRead(sourceId: String, source: Long, categories: List<ReadCategory>, titles: Flow<T>, onStored: () -> Unit): MovieWrite? {
        // What an earlier read that was cut stored and this one has not come to.
        val left = withContext(ioContext) { tables.keys(sourceId, NO_LIMIT).toMutableSet() }
        val isThere = withContext(ioContext) {
            database.inPlace(sourceId, source) {
                settings.replace(tables.readKey(sourceId), PART, clock.now().toEpochMilliseconds())
                writeCategories(sourceId, categories)
            }
        }
        if (!isThere) return null
        onStored()
        val stored = mutableSetOf<String>()
        val tally = SortableTally()
        val refused = titles.inBatches { batch ->
            batch.forEach { tally.add(it.title.facts) }
            val isStored = database.inPlace(sourceId, source) {
                batch.forEach { tables.put(sourceId, it.title, it.poster, it.rank) }
                noteSortable(sourceId, tally, isWhole = false)
            }
            batch.forEach { stored += it.title.key }
            isStored.also { if (it) onStored() }
        } ?: return null
        left -= stored
        val isWhole = withContext(ioContext) {
            database.inPlace(sourceId, source) {
                left.forEach { tables.remove(sourceId, it) }
                noteWhole(sourceId, stored.size, tally)
            }
        }
        return if (isWhole) MovieWrite(stored.size, refused) else null
    }

    /** Stores the titles by batches of [BATCH] with [store], which tells whether to go on; how many were refused, null once it did not. */
    private suspend fun Flow<T>.inBatches(store: (List<Sealed<T>>) -> Boolean): Int? {
        var refused = 0
        var rank = 0L
        val batch = ArrayList<Pair<T, Long>>(BATCH)
        suspend fun flush(): Boolean {
            if (batch.isEmpty()) return true
            val sealed = seal(batch)
            batch.clear()
            return withContext(ioContext) { store(sealed) }
        }
        var isThere = true
        collect { title ->
            if (!isThere) return@collect
            val storable = storable(title)
            if (storable == null) refused++ else batch += storable to rank
            rank++
            if (batch.size >= BATCH) isThere = flush()
        }
        return refused.takeIf { isThere && flush() }
    }

    /** A title ready to be stored, the [rank]th its provider gave. */
    private class Sealed<T>(val title: T, val poster: ByteArray?, val rank: Long)

    private suspend fun seal(titles: List<Pair<T, Long>>): List<Sealed<T>> = withContext(ioContext) {
        titles.map { (title, rank) -> Sealed(title, title.posterUrl?.let { url -> vault.encrypt(url) }, rank) }
    }

    private fun storable(title: T): T? = when {
        title.key.length + title.name.length + (title.categoryKey?.length ?: 0) > ChannelLimits.MAX_OTHER_LENGTH -> null
        (title.posterUrl?.length ?: 0) > ChannelLimits.MAX_ADDRESS_LENGTH -> tables.withoutPoster(title)
        else -> title
    }

    private fun replace(sourceId: String, source: Long, categories: List<ReadCategory>, refused: Int, tally: SortableTally): MovieWrite? {
        var stored = 0
        val isWritten = database.inPlace(sourceId, source) {
            val count = tables.countStaged(sourceId)
            if (isTooShort(sourceId, count)) {
                noteRead(sourceId)
            } else {
                stored = count.toInt()
                shrunkLists.forget(sourceId)
                tables.promoteStaged(sourceId)
                writeCategories(sourceId, categories)
                noteWhole(sourceId, stored, tally)
            }
        }
        return if (isWritten) MovieWrite(stored, refused) else null
    }

    /**
     * In a transaction. Whether [count] titles are too few beside those in place to be believed yet. An empty list never is: it is believed at
     * once, as a provider that takes its catalogue away gives one. Nor is any list once the source was given other secrets, which leaves no
     * date of the last read.
     */
    private fun isTooShort(sourceId: String, count: Long): Boolean =
        count > 0 && settings.selectByKey(tables.readKey(sourceId)).executeAsOneOrNull() != null && shrunkLists.refuses(sourceId, tables.count(sourceId), count, clock.now())

    private fun writeCategories(sourceId: String, categories: List<ReadCategory>) =
        tables.writeCategories(sourceId, categories.map { it.copy(name = it.name.take(ChannelLimits.MAX_GROUP_NAME_LENGTH)) })

    /** A catalogue without a title is none: it is asked for at each opening. */
    private fun noteWhole(sourceId: String, stored: Int, tally: SortableTally) {
        tables.onWhole(sourceId)
        noteSortable(sourceId, tally, isWhole = true)
        if (stored == 0) settings.deleteByKey(tables.readKey(sourceId)) else noteRead(sourceId)
    }

    private fun noteRead(sourceId: String) {
        val now = clock.now().toEpochMilliseconds()
        settings.replace(tables.readKey(sourceId), now.toString(), now)
    }

    suspend fun clearStaged() = writing.withLock { withContext(ioContext) { tables.clearStaged(sourceId = null) } }

    internal companion object {
        private const val BATCH = 500
        private const val NO_LIMIT = -1L

        /** In place of the date, while the catalogue is not whole. */
        const val PART = "part"

        /** In place of the date of a whole catalogue that is to be read again; a migration writes it too. */
        private const val EXPIRED = "expired"

        /** The key in `device_setting` of when the catalogue read at [readKey] was first too short to be believed: never to change. */
        fun shrunkKey(readKey: String) = "shrunk:$readKey"

        /** The key in `device_setting` of what the catalogue read at [readKey] can be sorted by: never to change. */
        fun sortableKey(readKey: String) = "sortable:$readKey"
    }
}

/** What tells the source as the user set it from what it becomes; null when it is gone. */
internal fun QorvelDatabase.stampOf(sourceId: String): Long? = sourceQueries.selectById(sourceId).executeAsOneOrNull()?.updated_at

/** Runs [write] in a transaction; false, and nothing written, when the source is gone or changed since [source], its [stampOf]. */
internal fun QorvelDatabase.inPlace(sourceId: String, source: Long, write: () -> Unit): Boolean = transactionWithResult {
    if (stampOf(sourceId) != source) return@transactionWithResult false
    write()
    true
}
