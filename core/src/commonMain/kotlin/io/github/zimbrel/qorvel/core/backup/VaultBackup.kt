package io.github.zimbrel.qorvel.core.backup

import io.github.zimbrel.qorvel.core.crypto.RecoveryCode
import io.github.zimbrel.qorvel.core.crypto.RecoveryKeys
import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException
import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException.Check
import io.github.zimbrel.qorvel.core.crypto.SeenCounters
import io.github.zimbrel.qorvel.core.crypto.openBackup
import io.github.zimbrel.qorvel.core.crypto.sealBackup
import io.github.zimbrel.qorvel.core.crypto.sha256
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlaySecrets
import io.github.zimbrel.qorvel.core.overlay.OverlaySetEntry
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.SharedTables
import io.github.zimbrel.qorvel.core.overlay.sourcesOf
import io.github.zimbrel.qorvel.core.overlay.toField
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.settings.SettingRegistry
import io.github.zimbrel.qorvel.core.sync.ChangeJournal
import io.github.zimbrel.qorvel.core.sync.ReceivedRecords
import io.github.zimbrel.qorvel.core.sync.RecordReceiver
import io.github.zimbrel.qorvel.core.sync.SealOutcome
import io.github.zimbrel.qorvel.core.sync.toJson
import io.github.zimbrel.qorvel.core.vault.HouseholdVault
import io.github.zimbrel.qorvel.core.vault.OpenedVault
import kotlinx.coroutines.withContext
import kotlinx.io.Buffer
import kotlinx.io.Sink
import kotlinx.io.Source
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlin.coroutines.CoroutineContext

/** What became of a backup to write. */
sealed interface ExportOutcome {
    /**
     * It is written. [leftOut] are the sources of this device that it does not bring back whole: just added, their list never read, they are not in it;
     * their secrets lost, they are at most as they were last told, without them.
     */
    data class Done(val leftOut: List<String>) : ExportOutcome

    /** There is no vault, or this device cannot open it. */
    data object NoVault : ExportOutcome

    /** The clock of the device is wrong. */
    data object ClockRefused : ExportOutcome

    /** There is more to keep than a backup holds. */
    data object TooLarge : ExportOutcome
}

/** What became of a backup to read. But for [DONE], nothing changed. */
enum class ImportOutcome {
    DONE,

    /** There is no vault, or this device cannot open it. */
    NO_VAULT,
    CLOCK_REFUSED,

    /** They are not 24 words that go together. */
    WRONG_WORDS,

    /** Either these words are not those of the file, or it was changed since: nothing tells one from the other. */
    NOT_OPENED,

    /** Of another vault. */
    OTHER_VAULT,

    /** Written by no active device of this vault. */
    UNKNOWN_AUTHOR,

    /** Not a backup, or of a later version. */
    UNKNOWN_FORMAT,

    /** Cut, or not what a backup holds. */
    DAMAGED,
}

/**
 * The backup of the household in one file, which its 24 words alone open: the state that the devices share, with the credentials of the sources and
 * without their lists. Any device of the vault writes one, and any of them merges one with what it holds.
 */
class VaultBackup(
    private val database: QorvelDatabase,
    private val household: HouseholdVault,
    private val journal: ChangeJournal,
    private val receiver: RecordReceiver,
    private val secrets: SecretVault,
    private val ioContext: CoroutineContext,
    private val settings: SettingRegistry = SettingRegistry.ALL,
) {
    private val overlaySecrets = OverlaySecrets(database, secrets, ioContext)
    private val tables = SharedTables(database)

    /**
     * Writes a backup to [to], which gets nothing unless it is [ExportOutcome.Done]. Every value in it has the clock value it is kept with here from
     * then on, so that whatever changes later wins over this file.
     */
    suspend fun export(to: Sink): ExportOutcome = exportChanged(to, known = null).outcome!!

    /** What [exportChanged] did: null in [outcome] for a state that is the known one. [digest] stands for the state it read. */
    internal class Exported(val outcome: ExportOutcome?, val digest: String? = null)

    /** As [export], unless what it would write says the same as the backup that gave the digest [known]: [to] then gets nothing. */
    internal suspend fun exportChanged(to: Sink, known: String?): Exported = household.writing { export(to, it, known) } ?: Exported(ExportOutcome.NoVault)

    private suspend fun export(to: Sink, vault: OpenedVault, known: String?): Exported {
        if (journal.dateWaiting() != SealOutcome.DONE) return Exported(ExportOutcome.ClockRefused)
        val state = withContext(ioContext) { database.transactionWithResult { read() } }
        val clear = state.fields.groupBy { it.recordId }.values.flatMap { fields -> overlaySecrets.open(fields.associateBy { it.field }).values }
        val records = clear.map { it.toJson() } + state.entries.map { it.toJson() }
        val digest = digestOf(vault, records)
        if (digest == known) return Exported(outcome = null, digest)
        val unreadable = state.sources.filter { journal.hasNoSecrets(it) }
        val sealed = Buffer()
        return withContext(ioContext) {
            try {
                val covered = if (state.lastCounter == 0L) emptyMap() else mapOf(vault.author to SeenCounters(state.lastCounter))
                sealBackup(sealed, vault.keyring, vault.author, vault.pairs.signing.privateKey, covered, JsonArray(records))
                to.write(sealed, sealed.size)
                val told = clear.mapTo(HashSet()) { it.recordId }
                Exported(ExportOutcome.Done(state.sources.filter { SharedRecord.Source(it).encode() !in told || it in unreadable }), digest)
            } catch (_: RefusedBytesException) {
                Exported(ExportOutcome.TooLarge)
            }
        }
    }

    /** The same for the same records under the same keyring, whatever their order. Without the key of this device it lets nobody check a guess. */
    private suspend fun digestOf(vault: OpenedVault, records: List<JsonObject>): String {
        val said = withContext(ioContext) { sha256(records.map { "$it" }.sorted().joinToString("\n").encodeToByteArray()) }
        return secrets.digest((vault.keyring.hash + said).toHexString())
    }

    private class State(val fields: List<OverlayField>, val entries: List<OverlaySetEntry>, val lastCounter: Long, val sources: List<String>)

    private fun read(): State {
        val sources = database.sourceQueries.selectAll().executeAsList().map { it.id }
        // One that is just added is taken back without a trace if its list cannot be read.
        val untold = sources.filter(tables::isUntold).toSet()
        fun isShared(recordId: String, item: String) = settings.isPublishable(recordId, item) && sourcesOf(recordId, item).none { it in untold }
        return State(
            database.overlayFieldQueries.selectAll().executeAsList().map { it.toField() }.filter { isShared(it.recordId, it.field) },
            database.overlaySetQueries.selectAll().executeAsList().filter { isShared(it.record_id, it.element) }
                .mapNotNull { row -> Hlc.decode(row.tag)?.let { OverlaySetEntry(row.record_id, row.element, it, row.removed_at) } },
            database.vaultQueries.selectOne().executeAsOne().last_counter,
            sources,
        )
    }

    /**
     * Merges the backup [from] with what this device holds: of each thing the latest change stays. [words] are the 24 words it was made for, as typed.
     * What it changes here is to be told to the other devices, which have no other way to it.
     */
    suspend fun import(from: Source, words: String): ImportOutcome {
        val vault = household.open() ?: return ImportOutcome.NO_VAULT
        return vault.use {
            val typed = RecoveryCode.read(words) as? RecoveryCode.Reading.Valid ?: return ImportOutcome.WRONG_WORDS
            try {
                val records = withContext(ioContext) {
                    typed.entropy.use(RecoveryKeys::of).use { keys -> openBackup(from, keys, vault.keyring).use { ReceivedRecords.of(it.state) } }
                }
                if (receiver.receive(records, isToBeTold = true)) ImportOutcome.DONE else ImportOutcome.CLOCK_REFUSED
            } catch (e: RefusedBytesException) {
                e.asOutcome()
            }
        }
    }
}

internal fun RefusedBytesException.asOutcome(): ImportOutcome = when (check) {
    Check.DECRYPTION -> ImportOutcome.NOT_OPENED
    Check.VAULT -> ImportOutcome.OTHER_VAULT
    Check.AUTHOR -> ImportOutcome.UNKNOWN_AUTHOR
    Check.VERSION -> ImportOutcome.UNKNOWN_FORMAT
    else -> ImportOutcome.DAMAGED
}
