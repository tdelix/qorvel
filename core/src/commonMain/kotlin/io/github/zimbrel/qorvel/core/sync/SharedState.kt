package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.MOST_STATE_BYTES
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.OverlaySecrets
import io.github.zimbrel.qorvel.core.overlay.OverlaySetEntry
import io.github.zimbrel.qorvel.core.overlay.SharedTables
import io.github.zimbrel.qorvel.core.overlay.sourcesOf
import io.github.zimbrel.qorvel.core.overlay.toField
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.settings.SettingRegistry
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlin.coroutines.CoroutineContext

/** All that the devices share, as the rows of the overlay hold it, credentials in clear. [isWhole] is false when some could not be decrypted: they are left out. */
internal class SharedState(val fields: List<OverlayField>, val entries: List<OverlaySetEntry>, val isWhole: Boolean) {
    fun toRecords() = JsonArray(fields.map { it.toJson() } + entries.map { it.toJson() })

    override fun toString(): String = "SharedState(hidden)"
}

/** Reads the [SharedState], for a backup or for a snapshot. What waits to be told is to be dated first: the tables of the app say nothing of their clock values. */
internal class SharedStateReader(
    private val database: QorvelDatabase,
    secrets: SecretVault,
    private val settings: SettingRegistry,
    private val ioContext: CoroutineContext,
) {
    private val overlaySecrets = OverlaySecrets(database, secrets, ioContext)
    private val tables = SharedTables(database)

    /** [alongside] runs in the transaction that reads. */
    suspend fun <T> read(alongside: () -> T): Pair<SharedState, T> {
        val (rows, more) = withContext(ioContext) { database.transactionWithResult { rows() to alongside() } }
        val (fields, entries) = rows
        val clear = fields.groupBy { it.recordId }.values.flatMap { record -> overlaySecrets.open(record.associateBy { it.field }).values }
        return SharedState(clear, entries, isWhole = clear.size == fields.size) to more
    }

    /** The additions that stand, but for the deletions. To be called in a transaction. */
    fun standing(): List<OverlaySetEntry> = rows().second.filter { it.removedAtMillis == null && OverlayRecord.decode(it.recordId) !is OverlayRecord.Deletions }

    private fun rows(): Pair<List<OverlayField>, List<OverlaySetEntry>> {
        // One that is just added is taken back without a trace if its list cannot be read.
        val untold = database.sourceQueries.selectAll().executeAsList().map { it.id }.filter(tables::isUntold).toSet()
        fun isShared(recordId: String, item: String) = settings.isPublishable(recordId, item) && sourcesOf(recordId, item).none { it in untold }
        return database.overlayFieldQueries.selectAll().executeAsList().map { it.toField() }.filter { isShared(it.recordId, it.field) } to
            database.overlaySetQueries.selectAll().executeAsList().filter { isShared(it.record_id, it.element) }
                .mapNotNull { row -> Hlc.decode(row.tag)?.let { OverlaySetEntry(row.record_id, row.element, it, row.removed_at) } }
    }
}

/** About how many bytes the shared state takes in a snapshot, which holds [MOST_STATE_BYTES] at most. To be called in a transaction. */
internal fun QorvelDatabase.stateBytes(): Long = overlayFieldQueries.selectBytes().executeAsOne() + overlaySetQueries.selectBytes().executeAsOne()

/** From there on, its user is told that the shared state is soon too large. */
internal const val HEAVY_STATE_BYTES = MOST_STATE_BYTES * 3 / 4
