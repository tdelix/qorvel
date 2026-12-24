package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.secret.decryptOrNull
import io.github.zimbrel.qorvel.core.sources.SecretField
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/** The [field] of [recordId] is there as [value], which this device cannot decrypt any more. */
internal class UnreadableField(val recordId: String, val field: String, val value: OverlayValue)

/**
 * The credentials that this device holds and lost the key of: those of the sources, the addresses of the guides and the logos. They are nothing it can
 * tell, nor anything to prefer to what another device or a backup says, whenever they were written.
 */
internal class UnreadableSecrets(private val database: QorvelDatabase, private val vault: SecretVault, private val ioContext: CoroutineContext) {
    private val tables = SharedTables(database)
    private val fields = database.overlayFieldQueries

    suspend fun find(): List<UnreadableField> {
        val held = withContext(ioContext) {
            database.transactionWithResult {
                val told = fields.selectSealed().executeAsList().map { it.record_id to it.field_ }
                val sources = database.sourceQueries.selectAll().executeAsList().map { SharedRecord.Source(it.id).encode() to SOURCE_ACCESS }
                val guides = database.epgSourceQueries.selectAll().executeAsList().map { SharedRecord.Guide(it.id).encode() to GUIDE_URL }
                (told + sources + guides).distinct().mapNotNull { (record, field) -> held(record, field)?.let { UnreadableField(record, field, it) } }
            }
        }
        return held.filterNot { isReadable(it) }
    }

    /**
     * Makes the clock value of each of [unreadable] that is still as it was found one that any other comes after. The row stays: what this device
     * holds is not whole without it. In a transaction. Returns those concerned.
     */
    fun giveWay(unreadable: List<UnreadableField>): List<UnreadableField> = unreadable.filter { held(it.recordId, it.field) == it.value }.onEach {
        fields.updateClock(0, 0, "", it.recordId, it.field)
    }

    /** As the tables have it, for they are what the app reads, or else as the overlay does. */
    private fun held(recordId: String, field: String): OverlayValue? =
        OverlayRecord.decode(recordId)?.let { tables.fields(it) }?.get(field) ?: fields.selectField(recordId, field).executeAsOneOrNull()?.toField()?.value

    private suspend fun isReadable(held: UnreadableField): Boolean {
        val source = OverlayRecord.decode(held.recordId) as? SharedRecord.Source
        val type = source?.takeIf { held.field == SOURCE_ACCESS }?.let { withContext(ioContext) { database.sourceQueries.selectById(it.sourceId).executeAsOneOrNull() } }?.type
        if (type != null) return SourceSecrets.of(type, SecretField.entries.mapNotNull { field -> vault.get(field.keyOf(source.sourceId))?.let { field to it } }.toMap()) != null
        return held.value !is OverlayValue.Sealed || vault.decryptOrNull(held.value.cipher) != null
    }
}
