package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.Keyring
import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException
import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException.Check
import io.github.zimbrel.qorvel.core.crypto.SeenCounters
import io.github.zimbrel.qorvel.core.crypto.SnapshotHeader
import io.github.zimbrel.qorvel.core.crypto.openSnapshotHeader
import io.github.zimbrel.qorvel.core.crypto.openSnapshotState
import io.github.zimbrel.qorvel.core.crypto.sealSnapshot
import io.github.zimbrel.qorvel.core.crypto.sha256
import io.github.zimbrel.qorvel.core.crypto.signedEpoch
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.overlay.CorrectedTime
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.OverlaySetEntry
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.vault.OpenedVault
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration.Companion.days
import kotlin.uuid.Uuid

/** The parts of a snapshot that is not merged as one. */
private enum class Part { OWNERS, TWINS, REST }

/** What became of the latest snapshot. */
internal enum class SnapshotUse {
    /** Nothing more is to be done of it: it was merged, or tells nothing new, or was left out. */
    DONE,

    /** The same, and the journal goes on from where it was made. */
    STARTED_FROM,

    /** As [Reception.KEYRING_BEHIND]. */
    KEYRING_BEHIND,

    /** As [Reception.CLOCK_REFUSED]. */
    CLOCK_REFUSED,
}

/**
 * The snapshots of the shared state, which stand for the entries of the journal that were read before them: the storage deletes these 30 days later.
 * This device takes the latest one when it says more than what it has read, and makes one when much was written since.
 *
 * A removal is remembered for [REMEMBERED] and no longer. What a snapshot does not hold any more, though it stands for every entry that said so, was
 * therefore removed.
 */
internal class Snapshots(
    private val database: QorvelDatabase,
    private val storage: JournalStorage,
    private val receiver: RecordReceiver,
    private val reader: SharedStateReader,
    private val warnings: JournalWarnings,
    private val time: CorrectedTime,
    private val readAgain: ReadAgain,
    private val refusals: RefusedEntries,
    private val ioContext: CoroutineContext,
) {
    private val counters = JournalCounters(database)
    private val laterKeys = LaterKeys(database)
    private val bare = BareStorage(database)
    private val takenOver = TakenOverSnapshot(database)
    private val positions = database.syncCursorQueries
    private val latest = database.snapshotReadQueries

    /** The one that was left out last, and what it says that it stands for, null when it cannot be read. */
    private var refused: Refused? = null

    /** The one that waits for a later key, by the hash of its header, and its epoch. */
    private var later: Pair<ByteArray, Long>? = null

    /** The storage gave none at the last reading. */
    private var isNoneThere = false

    /** The one that was read last is of a device that lost its place since: whoever joins refuses it, and the entries that it stands for go. */
    private var isOrphan = false

    /** [laterEpoch] is the one it says, when that key was waited for in vain. */
    private class Refused(val hash: ByteArray, val covered: Map<Identifier, SeenCounters>?, val laterEpoch: Long?)

    /** Whether the last reading was longer ago than removals are remembered. */
    suspend fun wasAway(): Boolean = withContext(ioContext) {
        positions.selectUpdatedAt(storage.id).executeAsOneOrNull()?.let { it < forgottenBefore() } == true
    }

    /**
     * The storage has no snapshot. One may have stood for the beginning of the journal and be gone, with whoever put it there: a device that has read nothing yet asks whether anything was
     * ever deleted, once, and says of itself that it has not everything if so. Another one has a place to fill ([isDue]).
     */
    suspend fun takeNone() {
        isNoneThere = true
        isOrphan = false
        if (refused != null) warnings.set(JournalWarning.REFUSED_SNAPSHOT, holds = false)
        refused = null
        val isNew = withContext(ioContext) { database.transactionWithResult { latest.selectOne(storage.id).executeAsOneOrNull() == null && !bare.isIt() } }
        if (isNew && storage.snapshots().isWhole == false) withContext(ioContext) { database.transaction { markPartial() } }
    }

    /**
     * Takes [snapshot], the latest one, unless it was taken already. The journal goes on from it when none of it was read, or when this device [isAway].
     * One that is refused, or that waits for a later key, leaves its place to the one before, for a device that has not all that came before ([takeFormer]).
     * Unless [isKeyringLast], one of a device that the keyring of [vault] does not know, or of a later key, asks for a later keyring first. If there is none, the second waits for one ([LaterKeys]).
     */
    suspend fun take(snapshot: StoredSnapshot, vault: OpenedVault, isAway: Boolean, isKeyringLast: Boolean): SnapshotUse {
        isNoneThere = false
        isOrphan = false
        val hash = sha256(snapshot.header)
        val (position, former) = withContext(ioContext) { positions.selectPosition(storage.id).executeAsOneOrNull() to latest.selectOne(storage.id).executeAsOneOrNull() }
        refused = refused?.takeUnless { it.laterEpoch != null && it.laterEpoch <= vault.keyring.epoch }
        if (refused?.hash.contentEquals(hash)) return SnapshotUse.DONE
        if (position != null && former?.header_sha256.contentEquals(hash)) {
            isOrphan = isOfNobody(snapshot, vault.keyring)
            return SnapshotUse.DONE
        }
        later?.let { (known, epoch) ->
            if (known.contentEquals(hash) && epoch > vault.keyring.epoch && !isGivenUp()) {
                noteLater(epoch)
                return SnapshotUse.DONE
            }
        }
        // It needs none of those that came before: it publishes its own.
        val hasAll = former?.is_whole == true && !isAway
        var covered: Map<Identifier, SeenCounters>? = null
        try {
            return merge(snapshot, hash, openTaken(snapshot, hash, vault) { covered = it.covered }, vault, position, isAway)
        } catch (e: RefusedBytesException) {
            val laterEpoch = if (e.check == Check.EPOCH) signedEpoch(snapshot.header).takeIf { it > vault.keyring.epoch } else null
            if (laterEpoch != null) {
                if (!isKeyringLast) return SnapshotUse.KEYRING_BEHIND
                if (!isGivenUp()) {
                    noteLater(laterEpoch)
                    // Nobody may ever have that key: what can be read is not to wait for it.
                    val use = if (hasAll) SnapshotUse.DONE else takeFormer(hash, vault, position, isAway)
                    // Whoever took nothing is to look for it again.
                    if (use != SnapshotUse.CLOCK_REFUSED) later = hash to laterEpoch
                    return use
                }
            }
            if (covered == null && e.check == Check.AUTHOR && !isKeyringLast) return SnapshotUse.KEYRING_BEHIND
            val use = if (hasAll) SnapshotUse.DONE else takeFormer(hash, vault, position, isAway)
            if (use == SnapshotUse.CLOCK_REFUSED) return use
            refused = Refused(hash, covered, laterEpoch)
            warnings.add(JournalWarning.REFUSED_SNAPSHOT)
            return use
        }
    }

    /**
     * Takes the latest that can be read of those before the one of hash [unreadable]: the token of a device is enough to put one there that nobody reads. Without any, the journal is read
     * from its beginning, and something is missing from it unless nothing was ever deleted there.
     */
    private suspend fun takeFormer(unreadable: ByteArray, vault: OpenedVault, position: String?, isAway: Boolean): SnapshotUse {
        val kept = storage.snapshots()
        for (snapshot in kept.all) {
            val hash = sha256(snapshot.header)
            if (hash.contentEquals(unreadable)) continue
            try {
                return merge(snapshot, hash, openTaken(snapshot, hash, vault), vault, position, isAway)
            } catch (_: RefusedBytesException) {
                // The one before it.
            }
        }
        if (kept.isWhole != true) withContext(ioContext) { database.transaction { markPartial() } }
        return SnapshotUse.DONE
    }

    /** The header of [snapshot], of hash [hash], when it is of a device whose word is taken. */
    private suspend fun openTaken(snapshot: StoredSnapshot, hash: ByteArray, vault: OpenedVault, onOpened: (SnapshotHeader) -> Unit = {}): SnapshotHeader = withContext(ioContext) {
        val header = open(snapshot.header, vault.keyring)
        onOpened(header)
        // Whoever revoked a device had read what that one published, and publishes in its place.
        if (vault.keyring.signingKeyOf(header.author) == null && !takenOver.isIt(hash)) throw RefusedBytesException(Check.AUTHOR)
        header
    }

    /** Whether no device of [keyring] stands behind [snapshot], one that was taken. */
    private suspend fun isOfNobody(snapshot: StoredSnapshot, keyring: Keyring): Boolean = withContext(ioContext) {
        try {
            keyring.signingKeyOf(open(snapshot.header, keyring).author) == null
        } catch (_: RefusedBytesException) {
            // Made on a branch of the keyring that was set aside.
            true
        }
    }

    private suspend fun isGivenUp(): Boolean = withContext(ioContext) { laterKeys.isGivenUp(storage.id, now()) }

    /** The journal is read without the latest snapshot, which stood for its beginning. */
    private fun markPartial() {
        latest.insertNone(storage.id)
        latest.markPartial(storage.id)
    }

    private suspend fun noteLater(epoch: Long): Unit = withContext(ioContext) { database.transaction { laterKeys.note(storage.id, epoch, now()) } }

    /** Of a revoked device too: what it had read tells whether another one is to be published in the place of this one. */
    private fun open(header: ByteArray, keyring: Keyring): SnapshotHeader {
        val key = keyring.vaultKeyOf(signedEpoch(header)) ?: throw RefusedBytesException(Check.EPOCH)
        return key.use { openSnapshotHeader(header, keyring.vault, it) { author -> keyring.body.devices.find { it.identifier == author }?.signingKey } }
    }

    private suspend fun merge(snapshot: StoredSnapshot, hash: ByteArray, header: SnapshotHeader, vault: OpenedVault, position: String?, isAway: Boolean): SnapshotUse {
        class Before(val isKnown: Boolean, val isWhole: Boolean, val isOwnWhole: Boolean)
        val before = withContext(ioContext) {
            database.transactionWithResult {
                Before(
                    // What was refused is not here, though it was read.
                    isKnown = counters.known(vault.author) covers header.covered && refusals.all().let { it.without(header.covered) == it },
                    isWhole = header.covered covers counters.held() - vault.author,
                    isOwnWhole = header.covered covers counters.writtenBy(vault.author),
                )
            }
        }
        val self = Uuid.fromByteArray(vault.author.toByteArray()).toString()
        val isStart = position == null || (isAway && before.isWhole && !before.isKnown)
        val keep = {
            counters.cover(header.covered)
            readAgain.noteCovered(header.covered)
            refusals.drop(header.covered, now())
            header.covered[vault.author]?.let { counters.noteOwn(it.max) }
            latest.replace(storage.id, hash, header.epoch)
            bare.end()
            if (isStart) positions.replace(storage.id, snapshot.position, now())
        }
        if (before.isKnown) {
            withContext(ioContext) { database.transaction { keep() } }
        } else {
            val attachment = storage.readAttachment(header.attachment.identifier.toString()) ?: throw RefusedBytesException(Check.CONTENT)
            val state = withContext(ioContext) {
                vault.keyring.vaultKeyOf(header.epoch)!!.use { ReceivedRecords.of(openSnapshotState(attachment, header, vault.keyring.vault, it)) }
            }
            val gone = if (before.isWhole) withContext(ioContext) { database.transactionWithResult { absentFrom(state) } } else emptyList()
            // An entry of this device may still be on its way there: with what it added, which is told again, or with what a backup brought it of the others.
            val untold = if (before.isOwnWhole) emptyList() else gone.filter { it.tag.deviceId == self }
            val removals = if (before.isOwnWhole) gone.map { it.copy(removedAtMillis = now()) } else emptyList()
            val records = ReceivedRecords(state.fields, state.entries + removals)
            val keepAll = {
                untold.forEach { database.outboxQueries.noteDated(it.recordId, it.element, true) }
                database.overlaySetQueries.deleteOldTombstones(forgottenBefore())
                keep()
            }
            val isMerged = try {
                receiver.receive(records, isWhole = false, alongside = keepAll)
            } catch (_: RefusedBytesException) {
                mergeApart(records, header, keepAll)
            }
            if (!isMerged) return SnapshotUse.CLOCK_REFUSED
            if (isAway) warnings.add(JournalWarning.AWAY_TOO_LONG)
        }
        refused = null
        warnings.set(JournalWarning.REFUSED_SNAPSHOT, holds = false)
        return if (isStart) SnapshotUse.STARTED_FROM else SnapshotUse.DONE
    }

    /**
     * Something of [records] describes what no device can hold: that record is left out alone, for it to keep nobody from all the rest. Nothing tells which entries it came
     * from: those of the author of [header], who vouches for it, stand for them, so that what this device publishes does not, and that another version reads it again.
     * The snapshot counts as taken at the end only, by [keep]. False under a wrong clock.
     *
     * As long as that author keeps its place, this device publishes no snapshot any more, even with a full storage ([isDue]). It ends as the author is taken out of the
     * vault, with a snapshot that has nothing to refuse, or with an update of the app.
     *
     * In parts, each after what it refers to: the sources and the profiles, for something to be there to take what the merged ones leave; what was deleted, with where
     * it went, or what is of it here would go with it; then all the rest, which follows it there too.
     */
    private suspend fun mergeApart(records: ReceivedRecords, header: SnapshotHeader, keep: () -> Unit): Boolean {
        val fields = records.fields.groupBy {
            when (OverlayRecord.decode(it.recordId)) {
                is SharedRecord.Source, is SharedRecord.Profile -> Part.OWNERS
                is SharedRecord.SourceTwins, is SharedRecord.ProfileTwins -> Part.TWINS
                else -> Part.REST
            }
        }
        if (!mergeFields(fields[Part.OWNERS])) return false
        // Neither what the sets hold nor that something was merged is ever refused.
        if (!receiver.receive(ReceivedRecords(fields[Part.TWINS].orEmpty(), records.entries), isWhole = false, isLast = false)) return false
        if (!mergeFields(fields[Part.REST])) return false
        val isKept = receiver.receive(ReceivedRecords(emptyList(), emptyList()), isWhole = false, first = {}) {
            keep()
            refusals.add(storage.id, mapOf(header.author to (header.covered[header.author]?.takeIf { it.max > 0 } ?: SeenCounters(1))), now())
        }
        if (!isKept) return false
        warnings.add(JournalWarning.REFUSED_ENTRY)
        return true
    }

    private suspend fun mergeFields(fields: List<OverlayField>?): Boolean = fields == null || mergeRecords(ReceivedRecords(fields, emptyList()).byRecord())

    /** Merges [records] together, or each half of them by itself: there may be thousands of them, and one that is refused. */
    private suspend fun mergeRecords(records: List<ReceivedRecords>): Boolean {
        try {
            return receiver.receive(ReceivedRecords(records.flatMap { it.fields }, emptyList()), isWhole = false, isLast = false)
        } catch (_: RefusedBytesException) {
            if (records.size == 1) return true
        }
        return records.chunked((records.size + 1) / 2).all { mergeRecords(it) }
    }

    /**
     * What stands here, was told and is not in [state]: someone took it out. What is of a source or of a profile deleted there left with it, which says nothing of what
     * someone wants: it is given to the one that it was merged into, if any.
     */
    private fun absentFrom(state: ReceivedRecords): List<OverlaySetEntry> {
        val gone = listOf(OverlayRecord.DeletedSources, OverlayRecord.DeletedProfiles)
            .associateWith { record -> state.entries.filter { it.recordId == record.encode() }.mapNotNullTo(HashSet()) { record.idOf(it.element) } }
        val held = state.entries.mapTo(HashSet()) { Triple(it.recordId, it.element, it.tag) }
        return reader.standing().filter {
            Triple(it.recordId, it.element, it.tag) !in held && database.outboxQueries.selectWaitingItem(it.recordId, true, it.element).executeAsOneOrNull() == null &&
                gone.none { (record, ids) -> record.namedIn(it.recordId, it.element).any(ids::contains) }
        }
    }

    /**
     * Publishes a snapshot when it is time for one, once all that this device had to tell is sent. It is when much was written since the latest one, when the
     * vault key is new, for whoever changed it, when the latest one is of a device that is out, whoever took it out, when the storage has none any more and others may have nothing to start from, when the latest one is refused and this device can do without it, and when the storage lost what this device
     * knows ([ReadAgain]). The first one of a storage that this device put the vault on ([BareStorage]), under a new key, is due even with a gap in what it
     * has of the others, or when it refused something of a former journal: there is nothing else to start from, nor anything there for the storage to delete, and
     * the snapshot says what it does not stand for. What was refused of the journal of this storage holds it back as any other.
     * [mayStart] is asked before the state is read, which takes long too, and stops it as well.
     * When it is full ([isStorageFull]), anything written since is reason enough, and what this device had to tell is not sent. [checkInForce] runs right
     * before it leaves, and stops it by what it throws.
     */
    suspend fun publishIfDue(vault: OpenedVault, isStorageFull: Boolean = false, mayStart: suspend () -> Unit, checkInForce: suspend () -> Unit) {
        if (!withContext(ioContext) { database.transactionWithResult { isDue(vault, isStorageFull) } }) return
        mayStart()
        class Seen(val position: String?, val covered: Map<Identifier, SeenCounters>, val former: ByteArray?)
        val (state, seen) = reader.read {
            database.overlaySetQueries.deleteOldTombstones(forgottenBefore())
            Seen(positions.selectPosition(storage.id).executeAsOneOrNull(), told(vault), latest.selectOne(storage.id).executeAsOneOrNull()?.header_sha256)
        }
        // Whoever starts from it would go without what is not in it.
        if (!state.isWhole || seen.position == null) return
        val sealed = withContext(ioContext) { sealSnapshot(vault.keyring, vault.author, vault.pairs.signing.privateKey, seen.covered, state.toRecords()) }
        // Another device may have published one meanwhile.
        val there = storage.readSince(seen.position, 1).snapshot?.let { sha256(it.header) }
        if (there != null && !there.contentEquals(refused?.hash ?: seen.former)) return
        checkInForce()
        if (!storage.publishSnapshot(StoredSnapshot(sealed.header, seen.position), sealed.identifier.toString(), sealed.content)) return
        withContext(ioContext) {
            database.transaction {
                latest.replace(storage.id, sha256(sealed.header), vault.keyring.epoch)
                bare.end()
                readAgain.end()
            }
        }
        refused = null
        isOrphan = false
        warnings.set(JournalWarning.REFUSED_SNAPSHOT, holds = false)
    }

    private fun isDue(vault: OpenedVault, isStorageFull: Boolean): Boolean {
        // The storage would delete what waits, which this one does not hold.
        if (laterKeys.isHeldUp(storage.id, now())) return false
        val read = latest.selectOne(storage.id).executeAsOneOrNull()?.takeIf { it.is_whole } ?: return false
        val known = counters.known(vault.author)
        val body = vault.keyring.body
        // Of a revoked device it holds nobody back: it could otherwise leave behind what no device can read, for good.
        // Until its author is, nothing leaves from here, even with a full storage, unless a sound snapshot or an update of the app comes first.
        val refusedOf = refusals.of(storage.id).keys
        if (body.devices.any { it.isActive && it.identifier in refusedOf }) return false
        if (bare.isIt() && vault.keyring.epoch > read.epoch && refused == null) return true
        if (body.devices.any { it.isActive && known[it.identifier]?.gaps.orEmpty().isNotEmpty() }) return false
        if (readAgain.isMissing(known)) return true
        readAgain.end()
        refused?.let { return it.covered == null || known covers it.covered }
        // Whoever took that device out may be gone before it publishes.
        if (isOrphan) return true
        if (isNoneThere && read.header_sha256 != null) return true
        val isOfNewKey = vault.keyring.epoch > read.epoch && (isNoneThere || body.signer == vault.author || body.signer == Identifier.RECOVERY)
        return isOfNewKey || (isStorageFull && read.entry_count > 0) || read.entry_count > MOST_ENTRIES || read.byte_count > MOST_BYTES
    }

    /** What a snapshot of this device stands for: of the entries that it read, those whose every record it could hold. */
    private fun told(vault: OpenedVault) = counters.known(vault.author).without(refusals.all())

    private fun now() = time.now().toEpochMilliseconds()

    private fun forgottenBefore() = (time.earliest() - REMEMBERED).toEpochMilliseconds()

    internal companion object {
        val REMEMBERED = 180.days
        const val MOST_ENTRIES = 2_000L
        const val MOST_BYTES = 4L * 1024 * 1024
    }
}
