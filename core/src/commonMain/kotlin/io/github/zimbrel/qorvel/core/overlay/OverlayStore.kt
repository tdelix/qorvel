package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.secret.SecretVault
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * The fields of the overlay records (table `overlay_field`): of each field, the last write is kept with its
 * clock. [clock] is the only one of the database.
 *
 * The clock is asked before the transaction: a failed write may leave it ahead, which is harmless.
 */
class OverlayStore(
    private val database: QorvelDatabase,
    vault: SecretVault,
    private val clock: HybridLogicalClock,
    private val ioContext: CoroutineContext,
) {
    private val queries = database.overlayFieldQueries
    private val rows = OverlayRows(database)
    private val secrets = OverlaySecrets(database, vault, ioContext)

    /**
     * Writes [values], by field, in the record [recordId]: all of them at one clock value, or none. Fields that only make
     * sense together (a guide and its channel) go in one call, so that one device wins them all. Unless the clock
     * [issued][HlcResult.Issued] a value, nothing was written.
     *
     * @throws IllegalStateException if the last clock value cannot be read; any error of the database.
     */
    suspend fun write(recordId: String, values: Map<String, OverlayValue>): HlcResult {
        require(values.isNotEmpty()) { "Nothing to write" }
        return clock.now().alsoIssued { hlc -> keep(secrets.seal(values.map { (field, value) -> OverlayField(recordId, field, value, hlc) }), isOwn = true) }
    }

    /**
     * Merges writes of other devices, in one transaction, in any order and however often. The clock follows the latest of
     * them first, with no bound: otherwise the next local write would lose to it in silence. Unless the clock
     * [issued][HlcResult.Issued] a value, nothing was written, not even the fields it could have followed.
     *
     * @throws IllegalStateException if the last clock value cannot be read; any error of the database.
     */
    suspend fun merge(fields: Collection<OverlayField>): HlcResult {
        require(fields.isNotEmpty()) { "Nothing to merge" }
        return clock.receive(fields.maxOf { it.hlc }).alsoIssued { keep(secrets.sealReceived(fields), isOwn = false) }
    }

    /**
     * The fields of the record [recordId] ever written, the cleared ones included, by name. An address of a logo that no longer
     * decrypts, the key of the vault being gone, is not among them.
     */
    suspend fun read(recordId: String): Map<String, OverlayField> = withContext(ioContext) {
        secrets.open(queries.selectByRecord(recordId).executeAsList().associate { it.field_ to it.toField() })
    }

    private suspend fun keep(writes: Collection<OverlayField>, isOwn: Boolean) = withContext(ioContext) {
        database.transaction { rows.keepFields(writes, isOwn) }
    }
}
