package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.JournalEntry
import io.github.zimbrel.qorvel.core.crypto.Keyring
import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException
import io.github.zimbrel.qorvel.core.crypto.SecretBytes
import io.github.zimbrel.qorvel.core.crypto.SeenCounters
import io.github.zimbrel.qorvel.core.crypto.openEntry
import io.github.zimbrel.qorvel.core.crypto.sha256
import io.github.zimbrel.qorvel.core.crypto.signedEpoch
import io.github.zimbrel.qorvel.core.db.GuideStore
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.overlay.OverlayRows
import io.github.zimbrel.qorvel.core.profile.keepAnAdult
import io.github.zimbrel.qorvel.core.vault.OpenedVault
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock

/** What became of a page of the journal. */
internal enum class Reception {
    DONE,

    /** An entry is of a device that the keyring held here does not know, or of a later vault key than its own: there may be a later one. Nothing was applied. */
    KEYRING_BEHIND,

    /** The clock of this device is wrong: it could not go on from what it received. Nothing was applied. */
    CLOCK_REFUSED,
}

/**
 * Reads the entries of the journal, the own ones of this device included, and merges them ([RecordReceiver]): those of a page together with how far
 * the journal is read, in one transaction. When something there cannot be merged, each record is by itself, and that one alone is left out. Whatever stops the app, a page is applied or is read again, and reading one again changes nothing.
 */
internal class JournalReception(
    private val database: QorvelDatabase,
    private val receiver: RecordReceiver,
    private val guides: GuideStore,
    private val wall: Clock,
    private val ioContext: CoroutineContext,
    private val noted: JournalWarnings = JournalWarnings(),
    private val readAgain: ReadAgain? = null,
    private val refusals: RefusedEntries = RefusedEntries(database, appVersion = ""),
) {
    private val seen = database.entrySeenQueries
    private val positions = database.syncCursorQueries
    private val snapshots = database.snapshotReadQueries
    private val counters = JournalCounters(database)
    private val laterKeys = LaterKeys(database)
    val warnings: StateFlow<Set<JournalWarning>> = noted.all

    /** How far the journal of storage [storageId] is read, null for its beginning. */
    suspend fun position(storageId: String): String? = withContext(ioContext) { positions.selectPosition(storageId).executeAsOneOrNull() }

    /**
     * Has the journal of storage [storageId] read again from what waited for a later key, when that of [vault] is one, and from its beginning when another
     * version of the app refused something of it. The latter waits for a device that [isAway] to have read it once: it would forget since when it is.
     */
    suspend fun takeUp(storageId: String, vault: OpenedVault, isAway: Boolean): Unit = withContext(ioContext) {
        database.transaction {
            laterKeys.takeUp(storageId, vault.keyring.epoch)
            if (!isAway) refusals.takeUp(storageId, wall.now().toEpochMilliseconds())
        }
    }

    /** Notes that the journal of storage [storageId] is read to its end, and whether something is missing from it. */
    suspend fun noteEnd(storageId: String, vault: OpenedVault) {
        val end = withContext(ioContext) {
            database.transactionWithResult {
                positions.touch(laterKeys.readAt(storageId, wall.now().toEpochMilliseconds()), storageId)
                JournalEnd(
                    counters.held(), laterKeys.isHeldUp(storageId, wall.now().toEpochMilliseconds()),
                    isRefusedHere = refusals.of(storageId).isNotEmpty(), isRefusedElsewhere = refusals.isElsewhere(storageId),
                    isPartial = snapshots.selectOne(storageId).executeAsOneOrNull()?.is_whole == false,
                )
            }
        }
        val held = end.held
        noted.set(JournalWarning.LATER_KEY, end.isWaiting)
        if (end.isRefusedHere) noted.add(JournalWarning.REFUSED_ENTRY)
        noted.set(
            JournalWarning.MISSING_ENTRY,
            end.isRefusedElsewhere || end.isPartial || vault.keyring.body.devices.any { device -> device.seen?.let { !(held covers mapOf(device.identifier to it)) } ?: held[device.identifier]?.gaps.orEmpty().isNotEmpty() },
        )
    }

    private class JournalEnd(val held: Map<Identifier, SeenCounters>, val isWaiting: Boolean, val isRefusedHere: Boolean, val isRefusedElsewhere: Boolean, val isPartial: Boolean)

    /** The storage does not know how far this device had read any more: its journal is read again from its beginning ([ReadAgain]). */
    suspend fun startAgain(): Unit = withContext(ioContext) { database.transaction { readAgain!!.begin(wall.now().toEpochMilliseconds()) } }

    /** Goes on with what a former launch did not see to its end. */
    suspend fun resumeReadingAgain(): Unit = withContext(ioContext) {
        database.transaction { readAgain?.run { if (isDue()) begin(wall.now().toEpochMilliseconds()) } }
    }

    /**
     * Applies [entries], read from storage [storageId] up to [position]. Unless [isKeyringLast], an entry of a device that the keyring of [vault] does not
     * know, or of a later key than its own, asks for a later one first. If there is none, the first is left out. The second waits for a keyring that has
     * its key ([LaterKeys]), and the rest is read: nothing proves the epoch that it says, so that it is not to stop the household, nor to be lost.
     */
    suspend fun receive(entries: List<ByteArray>, storageId: String, position: String, vault: OpenedVault, isKeyringLast: Boolean): Reception {
        val opened = withContext(ioContext) { open(entries, storageId, vault.keyring, isKeyringLast) } ?: return Reception.KEYRING_BEHIND
        val keep = { refused: Set<Opened> ->
            // A snapshot of this device would stand for what it left out, and have it deleted: that is for one that can read it.
            refusals.note(storageId, opened.entries.map { it.number }, refused.mapTo(HashSet()) { it.number }, wall.now().toEpochMilliseconds())
            opened.laterEpoch?.let { laterKeys.note(storageId, it, wall.now().toEpochMilliseconds()) }
            positions.replace(storageId, position, laterKeys.readAt(storageId, wall.now().toEpochMilliseconds()))
            snapshots.insertNone(storageId)
            snapshots.count(entries.size.toLong(), entries.sumOf { it.size.toLong() }, storageId)
            Unit
        }
        val isRead = try {
            apply(opened.entries, vault) { keep(emptySet()) }
        } catch (_: RefusedBytesException) {
            applyOneByOne(opened.entries, vault, keep)
        }
        if (!isRead) return Reception.CLOCK_REFUSED
        return Reception.DONE
    }

    /** Settles what two devices did without knowing of one another, once the journal is read to its end. */
    suspend fun settle() {
        withContext(ioContext) {
            database.transaction {
                database.keepAnAdult(wall.now().toEpochMilliseconds())
                OverlayRows(database).clearGroupsLeftNowhere()
            }
        }
        guides.dropTwins()
    }

    /** Applies [entries], and has the position kept with them by [keep]; false, and nothing written, under a wrong clock. */
    private suspend fun apply(entries: List<Opened>, vault: OpenedVault, keep: () -> Unit): Boolean = receiver.receive(recordsOf(entries), isWhole = false) {
        entries.forEach { noteSeen(it, vault) }
        keep()
    }

    /**
     * One of [entries] describes what no device can hold. The records are merged each by itself, but for the fields of one, which go together: what is
     * refused is left out alone, whatever else its entry tells. [keep] is told of which entries. The entries count as read at the end only.
     */
    private suspend fun applyOneByOne(entries: List<Opened>, vault: OpenedVault, keep: (refused: Set<Opened>) -> Unit): Boolean {
        val refused = HashSet<Opened>()
        entries.forEach { entry ->
            recordsOf(listOf(entry)).byRecord().forEach { record ->
                try {
                    if (!receiver.receive(record, isWhole = false)) return false
                } catch (_: RefusedBytesException) {
                    warn(JournalWarning.REFUSED_ENTRY)
                    refused += entry
                }
            }
        }
        withContext(ioContext) {
            database.transaction {
                entries.forEach { noteSeen(it, vault) }
                keep(refused)
            }
        }
        return true
    }

    private fun recordsOf(entries: List<Opened>) = ReceivedRecords.of(JsonArray(entries.flatMap { it.entry.records }))

    private fun noteSeen(entry: Opened, vault: OpenedVault) {
        if (!entry.isSeen) seen.insert(entry.entry.author.toByteArray(), entry.entry.counter, entry.hash)
        if (entry.entry.author == vault.author) counters.noteOwn(entry.entry.counter)
    }

    /** [isSeen] when it was read before, and something of it refused. */
    private class Opened(val entry: JournalEntry, val hash: ByteArray, val isSeen: Boolean) {
        val number: Pair<Identifier, Long> get() = entry.author to entry.counter
    }

    /** The [entries] of a page that are to be applied, and the lowest epoch of those that wait for a later key, null when none does. */
    private class OpenedPage(val entries: List<Opened>, val laterEpoch: Long?)

    /** Null when there may be a later keyring, which this page needs. */
    private fun open(entries: List<ByteArray>, storageId: String, keyring: Keyring, isKeyringLast: Boolean): OpenedPage? {
        var laterEpoch: Long? = null
        val keys = HashMap<Long, SecretBytes?>()
        val hashes = HashMap<Pair<Identifier, Long>, ByteArray>()
        val (covered, refused) = database.transactionWithResult { counters.covered() to refusals.of(storageId) }
        try {
            val opened = entries.mapNotNull { bytes ->
                val entry = try {
                    val epoch = signedEpoch(bytes)
                    val key = keys.getOrPut(epoch) { keyring.vaultKeyOf(epoch) }
                    if (key == null) {
                        if (epoch > keyring.epoch) {
                            if (!isKeyringLast) return null
                            laterEpoch = minOf(epoch, laterEpoch ?: epoch)
                            return@mapNotNull null
                        }
                        throw RefusedBytesException(RefusedBytesException.Check.EPOCH)
                    }
                    openEntry(bytes, keyring.vault, key) { author -> keyring.body.devices.find { it.identifier == author }?.signingKey }
                } catch (e: RefusedBytesException) {
                    if (e.check == RefusedBytesException.Check.AUTHOR && !isKeyringLast) return null
                    warn(JournalWarning.REFUSED_ENTRY)
                    return@mapNotNull null
                }
                readAgain?.note(entry.author, entry.counter)
                // What a revoked device wrote counts as far as whoever revoked it had read, and no further.
                val known = keyring.body.devices.first { it.identifier == entry.author }.seen
                if (known != null && entry.counter !in known) {
                    warn(JournalWarning.REFUSED_ENTRY)
                    return@mapNotNull null
                }
                // Nothing tells whether it is the one that a snapshot stood for: it still has its keys, and could write another one of that number.
                if (known != null && covered[entry.author]?.contains(entry.counter) == true) return@mapNotNull null
                val hash = sha256(entry.body)
                val number = entry.author to entry.counter
                val onThisPage = hashes[number]
                val former = onThisPage ?: seen.selectHash(entry.author.toByteArray(), entry.counter).executeAsOneOrNull()
                val isToRetry = onThisPage == null && former.contentEquals(hash) && refused[entry.author]?.contains(entry.counter) == true
                if (former != null && !isToRetry) {
                    if (!former.contentEquals(hash)) warn(JournalWarning.TWO_ENTRIES_OF_ONE_NUMBER)
                    return@mapNotNull null
                }
                hashes[number] = hash
                Opened(entry, hash, isSeen = isToRetry)
            }
            return OpenedPage(opened, laterEpoch)
        } finally {
            keys.values.forEach { it?.close() }
        }
    }

    private fun warn(warning: JournalWarning) = noted.add(warning)
}
