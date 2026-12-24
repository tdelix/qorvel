package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.secret.decryptOrNull
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * The overlay fields that may hold credentials ([isSecretField]), the addresses of the logos above all: encrypted by [vault] before they reach their table
 * ([OverlayRows]), and decrypted out of it. They go to the other devices in clear, each having a key of its own.
 */
class OverlaySecrets(private val database: QorvelDatabase, private val vault: SecretVault, private val ioContext: CoroutineContext) {
    private val queries = database.overlayFieldQueries

    /**
     * Encrypts the fields that a former version stored in clear, as they were written. To be left for later as long as the key of
     * the vault does not outlive the app: the user's logos would go with it.
     */
    suspend fun sealStored() = withContext(ioContext) {
        val sealed = queries.selectTexts(SECRET_FIELDS, SECRET_PREFIX).executeAsList().map { row ->
            val text = checkNotNull(row.value_text)
            Triple(row, text, seal(text))
        }
        // No transaction for nothing: this runs at each start.
        if (sealed.isEmpty()) return@withContext
        database.transaction {
            sealed.forEach { (row, text, value) -> queries.sealText(value.cipher, value.digest, row.record_id, row.field_, text) }
        }
    }

    internal suspend fun seal(writes: Collection<OverlayField>): List<OverlayField> = writes.map { write ->
        val value = write.value
        if (value is OverlayValue.Text && isSecretField(write.field)) write.copy(value = seal(value.value)) else write
    }

    /**
     * As [seal], of writes that may have the very clock of one another or of the row of their field. What they say then decides
     * ([OverlayField.mergedWith]), which only their clear texts tell: those that lose are left out.
     */
    internal suspend fun sealReceived(writes: Collection<OverlayField>): List<OverlayField> {
        val (secrets, others) = writes.partition { isSecretField(it.field) }
        val latest = secrets.groupBy { it.recordId to it.field }.values.map { it.reduce(OverlayField::mergedWith) }
        return others + seal(latest.filterNot { it.losesToItsRow() })
    }

    private suspend fun OverlayField.losesToItsRow(): Boolean {
        val stored = withContext(ioContext) { queries.selectField(recordId, field).executeAsOneOrNull()?.toField() }
        if (stored == null || stored.hlc != hlc) return false
        return open(stored)?.let { it.mergedWith(this) == it } == true
    }

    /** [fields] in clear; one that no longer decrypts, the key being gone, is left out. */
    internal suspend fun open(fields: Map<String, OverlayField>): Map<String, OverlayField> = buildMap {
        fields.forEach { (name, field) -> open(field)?.let { put(name, it) } }
    }

    private suspend fun open(field: OverlayField): OverlayField? = when (val value = field.value) {
        is OverlayValue.Sealed -> vault.decryptOrNull(value.cipher)?.let { field.copy(value = OverlayValue.Text(it)) }
        else -> field
    }

    private suspend fun seal(text: String) = OverlayValue.Sealed(vault.encrypt(text), vault.digest(text))
}
