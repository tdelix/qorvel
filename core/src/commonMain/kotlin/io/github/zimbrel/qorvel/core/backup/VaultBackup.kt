package io.github.zimbrel.qorvel.core.backup

import io.github.zimbrel.qorvel.core.crypto.RecoveryCode
import io.github.zimbrel.qorvel.core.crypto.RecoveryKeys
import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException
import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException.Check
import io.github.zimbrel.qorvel.core.crypto.openBackup
import io.github.zimbrel.qorvel.core.crypto.sealBackup
import io.github.zimbrel.qorvel.core.crypto.sha256
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.UnreadableField
import io.github.zimbrel.qorvel.core.overlay.UnreadableSecrets
import io.github.zimbrel.qorvel.core.overlay.sourcesOf
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.settings.SettingRegistry
import io.github.zimbrel.qorvel.core.sync.ChangeJournal
import io.github.zimbrel.qorvel.core.sync.JournalCounters
import io.github.zimbrel.qorvel.core.sync.ReceivedRecords
import io.github.zimbrel.qorvel.core.sync.RecordReceiver
import io.github.zimbrel.qorvel.core.sync.RefusedEntries
import io.github.zimbrel.qorvel.core.sync.SealOutcome
import io.github.zimbrel.qorvel.core.sync.SharedState
import io.github.zimbrel.qorvel.core.sync.SharedStateReader
import io.github.zimbrel.qorvel.core.sync.without
import io.github.zimbrel.qorvel.core.vault.HouseholdVault
import io.github.zimbrel.qorvel.core.vault.OpenedVault
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.io.Buffer
import kotlinx.io.Sink
import kotlinx.io.Source
import kotlinx.serialization.json.JsonArray

/** What became of a backup to write. */
sealed interface ExportOutcome {
    /**
     * It is written. [leftOut] are the sources of this device that it does not bring back whole: just added, their list never read, they are not in it;
     * their secrets lost, or those of a guide of theirs, or the address of a logo, they are at most as they were last told, without them.
     */
    data class Done(val leftOut: List<String>) : ExportOutcome

    /** There is no vault, or this device cannot open it. */
    data object NoVault : ExportOutcome

    /** The clock of the device is wrong, or that of the storage it was last measured against. */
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
    settings: SettingRegistry = SettingRegistry.ALL,
) {
    private val counters = JournalCounters(database)
    private val refusals = RefusedEntries(database, appVersion = "")
    private val reader = SharedStateReader(database, secrets, settings, ioContext)
    private val unreadableSecrets = UnreadableSecrets(database, secrets, ioContext)

    /**
     * Writes a backup to [to], which gets nothing unless it is [ExportOutcome.Done]. Every value in it has the clock value it is kept with here from
     * then on, so that whatever changes later wins over this file.
     */
    suspend fun export(to: Sink): ExportOutcome = exportChanged(to, known = null).outcome!!

    /** What [exportChanged] did: null in [outcome] for a state of which nothing is to be written. [digest] stands for the state it read. */
    internal class Exported(val outcome: ExportOutcome?, val digest: BackupDigest? = null)

    /**
     * As [export], unless what it would write says the same as the backup that gave the digest [known], or tells apart nothing but what was watched while that is
     * not due: [to] then gets nothing.
     */
    internal suspend fun exportChanged(to: Sink, known: BackupDigest?, isWatchedDue: Boolean = true): Exported =
        household.writing { export(to, it, known, isWatchedDue) } ?: Exported(ExportOutcome.NoVault)

    private suspend fun export(to: Sink, vault: OpenedVault, known: BackupDigest?, isWatchedDue: Boolean): Exported {
        if (journal.dateWaiting() != SealOutcome.DONE) return Exported(ExportOutcome.ClockRefused)
        val (state, more) = reader.read { counters.known(vault.author).without(refusals.all()) to database.sourceQueries.selectAll().executeAsList().map { it.id } }
        val (seen, sources) = more
        val records = state.toRecords()
        val digest = BackupDigest(digestOf(vault, records), digestOf(vault, state.butWatched().toRecords()))
        if (digest == known || !isWatchedDue && digest.butWatched == known?.butWatched) return Exported(outcome = null, digest)
        val unreadable = sources.filter { journal.hasNoSecrets(it) } + sourcesOf(unreadableSecrets.find())
        val sealed = Buffer()
        return withContext(ioContext) {
            try {
                // It stands for the entries whose content is all there: not for those of which this device refused something.
                val covered = if (state.isWhole) seen else emptyMap()
                sealBackup(sealed, vault.keyring, vault.author, vault.pairs.signing.privateKey, covered, records)
                to.write(sealed, sealed.size)
                val told = state.fields.mapTo(HashSet()) { it.recordId }
                Exported(ExportOutcome.Done(sources.filter { SharedRecord.Source(it).encode() !in told || it in unreadable }), digest)
            } catch (_: RefusedBytesException) {
                Exported(ExportOutcome.TooLarge)
            }
        }
    }

    /** Those that [unreadable] is about, the ones a guide serves included. */
    private suspend fun sourcesOf(unreadable: List<UnreadableField>): Set<String> {
        if (unreadable.isEmpty()) return emptySet()
        val links = withContext(ioContext) { database.sourceEpgQueries.selectAll().executeAsList() }
        return unreadable.flatMapTo(HashSet()) { lost ->
            val guide = OverlayRecord.decode(lost.recordId) as? SharedRecord.Guide
            sourcesOf(lost.recordId, lost.field) + links.filter { it.epg_source_id == guide?.guideId }.map { it.source_id }
        }
    }

    /** As [HouseholdVault.newWords]. */
    internal suspend fun newWords() = household.newWords()

    /** The same for the same records under the same keyring, whatever their order. Without the key of this device it lets nobody check a guess. */
    private suspend fun digestOf(vault: OpenedVault, records: JsonArray): String {
        val said = withContext(ioContext) { sha256(records.map { "$it" }.sorted().joinToString("\n").encodeToByteArray()) }
        return secrets.digest((vault.keyring.hash + said).toHexString())
    }

    /**
     * Merges the backup [from] with what this device holds: of each thing the latest change stays. [words] are the 24 words it was made for, as typed.
     * What it changes here is to be told to the other devices, which have no other way to it. A source that was deleted since comes back as another one, that each child waits for.
     */
    suspend fun import(from: Source, words: String): ImportOutcome {
        val vault = household.open() ?: return ImportOutcome.NO_VAULT
        return vault.use {
            val typed = RecoveryCode.read(words) as? RecoveryCode.Reading.Valid ?: return ImportOutcome.WRONG_WORDS
            try {
                val (records, covered) = withContext(ioContext) {
                    typed.entropy.use(RecoveryKeys::of).use { keys -> openBackup(from, keys, vault.keyring).use { ReceivedRecords.of(it.state) to it.covered } }
                }
                if (receiver.receive(records, isToBeTold = true, bringsBack = true) { counters.cover(covered) }) ImportOutcome.DONE else ImportOutcome.CLOCK_REFUSED
            } catch (e: RefusedBytesException) {
                e.asOutcome()
            }
        }
    }
}

/** What stands for the state of a backup: [all] of it, and all of it but what was watched, and how far. */
internal data class BackupDigest(val all: String, val butWatched: String)

/** Without what is written as something plays. */
private fun SharedState.butWatched(): SharedState {
    val watched = fields.mapTo(HashSet()) { it.recordId }.filterTo(HashSet()) {
        when (OverlayRecord.decode(it)) {
            is SharedRecord.History, is SharedRecord.Resume, is SharedRecord.SeriesWatched, is SharedRecord.EpisodesSeen, is SharedRecord.MoviesSeen -> true
            else -> false
        }
    }
    return SharedState(fields.filter { it.recordId !in watched }, entries, isWhole)
}

internal fun RefusedBytesException.asOutcome(): ImportOutcome = when (check) {
    Check.DECRYPTION -> ImportOutcome.NOT_OPENED
    Check.VAULT -> ImportOutcome.OTHER_VAULT
    Check.AUTHOR -> ImportOutcome.UNKNOWN_AUTHOR
    Check.VERSION -> ImportOutcome.UNKNOWN_FORMAT
    else -> ImportOutcome.DAMAGED
}
