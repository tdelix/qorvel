package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.JournalEntry
import io.github.zimbrel.qorvel.core.crypto.Keyring
import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException
import io.github.zimbrel.qorvel.core.crypto.SecretBytes
import io.github.zimbrel.qorvel.core.crypto.SeenCounters
import io.github.zimbrel.qorvel.core.crypto.signedEpoch
import io.github.zimbrel.qorvel.core.crypto.openEntry
import io.github.zimbrel.qorvel.core.crypto.sha256
import io.github.zimbrel.qorvel.core.db.GuideStore
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.profile.keepAnAdult
import io.github.zimbrel.qorvel.core.vault.OpenedVault
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock

/** What is wrong with a journal that is read all the same. */
enum class JournalWarning {
    /** An entry was left out: no device of the household wrote it, it was changed since, or it describes what no device can hold. */
    REFUSED_ENTRY,

    /** An author gave one number to two entries: the first one read counts alone. */
    TWO_ENTRIES_OF_ONE_NUMBER,
}

/** What became of a page of the journal. */
internal enum class Reception {
    DONE,

    /** An entry is of a device or of an epoch that the keyring held here does not know. Nothing was applied. */
    KEYRING_BEHIND,

    /** The clock of this device is wrong: it could not go on from what it received. Nothing was applied. */
    CLOCK_REFUSED,
}

/**
 * Reads the entries of the journal, the own ones of this device included, and merges them ([RecordReceiver]): those of a page together with how far
 * the journal is read, in one transaction; one that cannot be merged is left out, those around it one at a time. Whatever stops the app, a page is applied or is read again, and reading one again changes nothing.
 */
internal class JournalReception(
    private val database: QorvelDatabase,
    private val receiver: RecordReceiver,
    private val guides: GuideStore,
    private val wall: Clock,
    private val ioContext: CoroutineContext,
) {
    private val seen = database.entrySeenQueries
    private val positions = database.syncCursorQueries
    private val _warnings = MutableStateFlow(emptySet<JournalWarning>())
    val warnings: StateFlow<Set<JournalWarning>> = _warnings.asStateFlow()

    /** How far the journal of storage [storageId] is read, null for its beginning. */
    suspend fun position(storageId: String): String? = withContext(ioContext) { positions.selectPosition(storageId).executeAsOneOrNull() }

    suspend fun forgetPosition(storageId: String): Unit = withContext(ioContext) { positions.forget(storageId) }

    /**
     * Applies [entries], read from storage [storageId] up to [position]. Unless [isKeyringLast], an entry that the keyring of [vault] does not
     * explain asks for a later one first; if there is none, it is left out.
     */
    suspend fun receive(entries: List<ByteArray>, storageId: String, position: String, vault: OpenedVault, isKeyringLast: Boolean): Reception {
        val opened = withContext(ioContext) { open(entries, vault.keyring, isKeyringLast) } ?: return Reception.KEYRING_BEHIND
        val isRead = try {
            apply(opened, storageId, position)
        } catch (_: RefusedBytesException) {
            applyOneByOne(opened) && apply(emptyList(), storageId, position)
        }
        if (!isRead) return Reception.CLOCK_REFUSED
        return Reception.DONE
    }

    /** Settles what two devices did without knowing of one another, once the journal is read to its end. */
    suspend fun settle() {
        withContext(ioContext) { database.transaction { database.keepAnAdult(wall.now().toEpochMilliseconds()) } }
        guides.dropTwins()
    }

    /** Applies [entries], and keeps [position] with them; false, and nothing written, under a wrong clock. */
    private suspend fun apply(entries: List<Opened>, storageId: String, position: String): Boolean = receiver.receive(recordsOf(entries), isWhole = false) {
        entries.forEach(::noteSeen)
        positions.replace(storageId, position, wall.now().toEpochMilliseconds())
    }

    /** One of [entries] describes what no device can hold: it is left out alone, whatever follows it being read. */
    private suspend fun applyOneByOne(entries: List<Opened>): Boolean = entries.all { entry ->
        try {
            receiver.receive(recordsOf(listOf(entry)), isWhole = false) { noteSeen(entry) }
        } catch (_: RefusedBytesException) {
            warn(JournalWarning.REFUSED_ENTRY)
            withContext(ioContext) { noteSeen(entry) }
            true
        }
    }

    private fun recordsOf(entries: List<Opened>) = ReceivedRecords.of(JsonArray(entries.flatMap { it.entry.records }))

    private fun noteSeen(entry: Opened) {
        seen.insert(entry.entry.author.toByteArray(), entry.entry.counter, entry.hash)
    }

    /** The counters read of [author], as a keyring that revokes it keeps them. */
    suspend fun countersSeenOf(author: Identifier): SeenCounters = withContext(ioContext) { seenCountersOf(seen.selectCounters(author.toByteArray()).executeAsList()) }

    private class Opened(val entry: JournalEntry, val hash: ByteArray)

    /** Those of [entries] that are to be applied; null when a later keyring is needed. */
    private fun open(entries: List<ByteArray>, keyring: Keyring, isKeyringLast: Boolean): List<Opened>? {
        val keys = HashMap<Long, SecretBytes?>()
        val hashes = HashMap<Pair<Identifier, Long>, ByteArray>()
        try {
            return entries.mapNotNull { bytes ->
                val entry = try {
                    val epoch = signedEpoch(bytes)
                    val key = keys.getOrPut(epoch) { keyring.vaultKeyOf(epoch) }
                    if (key == null) {
                        if (epoch > keyring.epoch && !isKeyringLast) return null
                        throw RefusedBytesException(RefusedBytesException.Check.EPOCH)
                    }
                    openEntry(bytes, keyring.vault, key) { author -> keyring.body.devices.find { it.identifier == author }?.signingKey }
                } catch (e: RefusedBytesException) {
                    if (e.check == RefusedBytesException.Check.AUTHOR && !isKeyringLast) return null
                    warn(JournalWarning.REFUSED_ENTRY)
                    return@mapNotNull null
                }
                // What a revoked device wrote counts as far as whoever revoked it had read, and no further.
                val counters = keyring.body.devices.first { it.identifier == entry.author }.seen
                if (counters != null && entry.counter !in counters) {
                    warn(JournalWarning.REFUSED_ENTRY)
                    return@mapNotNull null
                }
                val hash = sha256(entry.body)
                val number = entry.author to entry.counter
                val known = hashes[number] ?: seen.selectHash(entry.author.toByteArray(), entry.counter).executeAsOneOrNull()
                if (known != null) {
                    if (!known.contentEquals(hash)) warn(JournalWarning.TWO_ENTRIES_OF_ONE_NUMBER)
                    return@mapNotNull null
                }
                hashes[number] = hash
                Opened(entry, hash)
            }
        } finally {
            keys.values.forEach { it?.close() }
        }
    }

    private fun warn(warning: JournalWarning) = _warnings.update { it + warning }
}

private operator fun SeenCounters.contains(counter: Long): Boolean = counter <= max && gaps.none { counter in it }

/** [counters] are in order, each once. */
internal fun seenCountersOf(counters: List<Long>): SeenCounters = SeenCounters(
    max = counters.lastOrNull() ?: 0,
    gaps = (listOf(0L) + counters).zipWithNext { before, next -> before + 1..<next }.filterNot { it.isEmpty() }.map { it.first..it.last },
)
