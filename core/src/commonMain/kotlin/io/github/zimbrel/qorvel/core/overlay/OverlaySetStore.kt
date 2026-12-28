package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * The sets of the overlay records (table `overlay_set`): favourites and hidden elements, as observed-remove sets
 * ([OverlaySetEntry]). A row goes only with its source or its profile ([OverlayRows]), not even to undo a hiding, which is a removal
 * like another: a tombstone deleted too early would let the element come back from a device that has not seen the removal. [clock] is the one
 * [OverlayStore] has: a second one would issue the same tag twice.
 *
 * As there, the clock is asked before the transaction, and unless it [issued][HlcResult.Issued] a value, nothing was written.
 */
class OverlaySetStore(private val database: QorvelDatabase, private val clock: HybridLogicalClock, private val ioContext: CoroutineContext) {
    private val queries = database.overlaySetQueries
    private val rows = OverlayRows(database)

    /**
     * Adds [elements] to the set [recordId], all of them or none. Each is a new addition even when the element is already
     * there: it must hold against a removal another device makes of the former one.
     *
     * @throws IllegalStateException if the last clock value cannot be read; any error of the database.
     */
    suspend fun add(recordId: String, elements: Collection<String>): HlcResult {
        require(elements.isNotEmpty()) { "Nothing to add" }
        return clock.now().alsoIssued { hlc -> keep(elements.map { OverlaySetEntry(recordId, it, hlc, removedAtMillis = null) }) }
    }

    /**
     * Removes [elements] from the set [recordId], all of them or none: every addition of them this database holds. An
     * addition made elsewhere and not received yet will stand. An element that is not there leaves no trace.
     *
     * @throws IllegalStateException if the last clock value cannot be read; any error of the database.
     */
    suspend fun remove(recordId: String, elements: Collection<String>): HlcResult {
        require(elements.isNotEmpty()) { "Nothing to remove" }
        return clock.now().alsoIssued { hlc ->
            withContext(ioContext) { database.transaction { rows.remove(recordId, elements, hlc.physicalMillis) } }
        }
    }

    /**
     * Merges additions and removals of other devices, in one transaction, in any order and however often; a removal may come
     * before its addition. The clock follows the latest of them first.
     *
     * @throws IllegalStateException if the last clock value cannot be read; any error of the database.
     */
    suspend fun merge(entries: Collection<OverlaySetEntry>): HlcResult {
        require(entries.isNotEmpty()) { "Nothing to merge" }
        return clock.receive(entries.maxOf { it.latestClock() }).alsoIssued { keep(entries) }
    }

    /** The elements of the set [recordId]. */
    suspend fun read(recordId: String): Set<String> = withContext(ioContext) {
        queries.selectElements(recordId).executeAsList().toSet()
    }

    private suspend fun keep(entries: Collection<OverlaySetEntry>) = withContext(ioContext) {
        database.transaction { rows.keepEntries(entries) }
    }

    /** A removal keeps its time alone: the highest counter stands for the unknown one, so that the next write is later. */
    private fun OverlaySetEntry.latestClock(): Hlc = maxOf(tag, removedAtMillis?.let { Hlc(it, Int.MAX_VALUE, "") } ?: tag)
}
