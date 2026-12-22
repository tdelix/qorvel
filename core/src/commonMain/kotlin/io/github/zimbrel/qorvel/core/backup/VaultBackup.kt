package io.github.zimbrel.qorvel.core.backup

import io.github.zimbrel.qorvel.core.crypto.RecoveryCode
import io.github.zimbrel.qorvel.core.crypto.RecoveryKeys
import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException
import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException.Check
import io.github.zimbrel.qorvel.core.crypto.openBackup
import io.github.zimbrel.qorvel.core.crypto.sealBackup
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.settings.SettingRegistry
import io.github.zimbrel.qorvel.core.sync.ChangeJournal
import io.github.zimbrel.qorvel.core.sync.JournalCounters
import io.github.zimbrel.qorvel.core.sync.ReceivedRecords
import io.github.zimbrel.qorvel.core.sync.RecordReceiver
import io.github.zimbrel.qorvel.core.sync.SealOutcome
import io.github.zimbrel.qorvel.core.sync.SharedStateReader
import io.github.zimbrel.qorvel.core.vault.HouseholdVault
import io.github.zimbrel.qorvel.core.vault.OpenedVault
import kotlinx.coroutines.withContext
import kotlinx.io.Buffer
import kotlinx.io.Sink
import kotlinx.io.Source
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
    secrets: SecretVault,
    private val ioContext: CoroutineContext,
    settings: SettingRegistry = SettingRegistry.ALL,
) {
    private val counters = JournalCounters(database)
    private val reader = SharedStateReader(database, secrets, settings, ioContext)

    /**
     * Writes a backup to [to], which gets nothing unless it is [ExportOutcome.Done]. Every value in it has the clock value it is kept with here from
     * then on, so that whatever changes later wins over this file.
     */
    suspend fun export(to: Sink): ExportOutcome = household.open()?.use { export(to, it) } ?: ExportOutcome.NoVault

    private suspend fun export(to: Sink, vault: OpenedVault): ExportOutcome {
        if (journal.dateWaiting() != SealOutcome.DONE) return ExportOutcome.ClockRefused
        val (state, more) = reader.read { counters.known(vault.author) to database.sourceQueries.selectAll().executeAsList().map { it.id } }
        val (known, sources) = more
        val unreadable = sources.filter { journal.hasNoSecrets(it) }
        val sealed = Buffer()
        return withContext(ioContext) {
            try {
                // It stands for the entries whose content is all there.
                val covered = if (state.isWhole) known else emptyMap()
                sealBackup(sealed, vault.keyring, vault.author, vault.pairs.signing.privateKey, covered, state.toRecords())
                to.write(sealed, sealed.size)
                val told = state.fields.mapTo(HashSet()) { it.recordId }
                ExportOutcome.Done(sources.filter { SharedRecord.Source(it).encode() !in told || it in unreadable })
            } catch (_: RefusedBytesException) {
                ExportOutcome.TooLarge
            }
        }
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
                val (records, covered) = withContext(ioContext) {
                    typed.entropy.use(RecoveryKeys::of).use { keys -> openBackup(from, keys, vault.keyring).use { ReceivedRecords.of(it.state) to it.covered } }
                }
                if (receiver.receive(records, isToBeTold = true) { counters.cover(covered) }) ImportOutcome.DONE else ImportOutcome.CLOCK_REFUSED
            } catch (e: RefusedBytesException) {
                when (e.check) {
                    Check.DECRYPTION -> ImportOutcome.NOT_OPENED
                    Check.VAULT -> ImportOutcome.OTHER_VAULT
                    Check.AUTHOR -> ImportOutcome.UNKNOWN_AUTHOR
                    Check.VERSION -> ImportOutcome.UNKNOWN_FORMAT
                    else -> ImportOutcome.DAMAGED
                }
            }
        }
    }
}
