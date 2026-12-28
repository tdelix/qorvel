package io.github.zimbrel.qorvel.server.sync

import java.security.SecureRandom

/** Limits of the attachments and the snapshots fixed by `spec/api/sync-v1.yaml`. */
object StorageLimits {
    /** 50 MiB of padded content and what sealing adds. */
    const val BLOB_BYTES = 52_442_425L
    const val SNAPSHOT_PURGE_DAYS = 30L

    /** How many snapshots a vault keeps, that wait for those before them to be deleted. */
    const val SNAPSHOTS = 8

    /** A sealed snapshot header is a few hundred bytes: far above that is not one. */
    const val HEADER_BYTES = 65_536
    const val KEYRING_BYTES = 1_048_576

    /**
     * What a vault may keep over its quota: one more state, and then the header of its snapshot and keyrings. A full vault would otherwise stay full, as only a snapshot
     * has entries deleted, and could shut nobody out any more.
     */
    const val STATE_RESERVE = BLOB_BYTES
    const val KEYRING_RESERVE = STATE_RESERVE + 16L * 1_048_576L

    /** What the 24 words have besides: whoever filled the vault, the room of its keyrings included, is still to be shut out. */
    const val WORDS_RESERVE = KEYRING_RESERVE + 2L * 1_048_576L

    /** How long a state waits for its snapshot. */
    const val FORGOTTEN_STATE_MILLIS = 3_600_000L

    /** How long a sending may go without a byte before it is taken for dead and its room given back. */
    const val IDLE_UPLOAD_MILLIS = 120_000L

    /** How long an attachment waits for the entry it was sent for: the device that will name it may be offline for days. */
    const val PENDING_MILLIS = 30L * 24 * 3_600_000L

    /** How many sendings of attachments a vault may have under way at once. */
    const val SENDINGS = 4
}

/** True when [vault] has no room for [size] bytes more, even in the [reserve] it has over [maxBytes]. */
internal fun SyncStore.isFull(vault: String, size: Long, maxBytes: Long, reserve: Long = 0L): Boolean = usageBytes(vault) + size - reserve > maxBytes

// ---- Keyring ----

sealed interface SwapResult {
    /** The keyring is in force, at [version]. */
    class Swapped(val version: Long) : SwapResult

    /** What the caller saw in force is not, or is not kept: another keyring came first. */
    data object Changed : SwapResult

    /** The device has no place in the vault: its token waits for a keyring to name it. */
    data object Forbidden : SwapResult

    /** Not framed as a keyring, of another vault, or not the next of the chain. */
    data object Malformed : SwapResult

    data object QuotaExceeded : SwapResult
}

/**
 * Puts [next] in force when it follows the keyring [expected]: its vault, version one above, and the hash of that keyring. A device
 * [expected] must be the version in force. With [anyKept] (the recovery token) it may be any version served; the versions above are then
 * no longer served, but stay kept, and the snapshots of a later epoch than that of [next] are deleted. No token is left then but those of the devices that [next] names. All in one transaction: of two writers from the same version, one wins
 * and the other gets [SwapResult.Changed].
 *
 * [inForceHash] is that of the keyring that the caller saw in force, which says more than a version: one that was set aside gives its number back. [device] is the caller,
 * when it is one. Null for either is not checked.
 */
fun SyncStore.swapKeyring(
    vault: String,
    expected: Long,
    next: ByteArray,
    anyKept: Boolean,
    maxBytes: Long,
    inForceHash: ByteArray? = null,
    device: String? = null,
): SwapResult = writing {
    val inForce = keyringInForce(vault) ?: return@writing SwapResult.Changed
    // In the transaction: the keyring that names it, or that does not any more, may have come meanwhile.
    if (device != null && !deviceSettled(vault, device)) return@writing SwapResult.Forbidden
    if (inForceHash != null && !constantTimeEquals(inForceHash, inForce.hash)) return@writing SwapResult.Changed
    val base = when {
        expected == inForce.version -> inForce.bytes
        anyKept -> keyringVersion(vault, expected)
        else -> null
    } ?: return@writing SwapResult.Changed
    val header = KeyringHeader.parse(next)
    if (header == null || KeyringHeader.parse(base)?.let { header.follows(it, sha256(base)) } != true) return@writing SwapResult.Malformed
    val isTakenBack = expected != inForce.version
    // First: what it sets aside makes room for it.
    if (isTakenBack) database.keyringQueries.setAsideAbove(vault, expected)
    // So does what it has forgotten of the snapshots that are gone: whoever published for ever does not keep out the keyring that shuts it out.
    val freed = if (header.epoch > (epochInForce(vault) ?: 0L)) formerBytes(vault) else 0L
    if (isFull(vault, next.size - freed, maxBytes, if (anyKept) StorageLimits.WORDS_RESERVE else StorageLimits.KEYRING_RESERVE)) rollback(SwapResult.QuotaExceeded)
    putInForce(vault, header, next, isOfWords = anyKept, isAlone = anyKept)
    if (isTakenBack) dropSnapshotsAbove(vault, header.epoch)
    SwapResult.Swapped(header.version)
}

sealed interface KeepResult {
    /** Nobody else has a token. The keyring in force is [version], of this [hash]. */
    class Kept(val version: Long, val hash: ByteArray) : KeepResult

    /** The keyrings served are not those that the caller saw: nobody was cut off. */
    data object Changed : KeepResult

    /** The caller has no right to it any more. */
    data object Refused : KeepResult
}

/**
 * Revokes every token of [vault] but those of the devices [kept], the ones that wait for a keyring included, in one transaction: cut off one by one, each could have more let in
 * before its turn. Only when the version [version] has the hash [hash], and is in force, or is followed by the keyring of hash [noise], which the caller saw that nobody takes: whatever came on
 * top of that one is no better. The same again does nothing more, and answers the same. [isAllowed] is asked in the transaction: the words may have changed since the caller was let in.
 */
fun SyncStore.keepOnly(vault: String, kept: Set<String>, version: Long, hash: ByteArray, noise: ByteArray?, isAllowed: () -> Boolean = { true }): KeepResult = writing {
    if (!isAllowed()) return@writing KeepResult.Refused
    val inForce = keyringInForce(vault) ?: return@writing KeepResult.Changed
    fun isServed(number: Long, itsHash: ByteArray) = keyringVersion(vault, number)?.let { constantTimeEquals(sha256(it), itsHash) } == true
    val isAsSeen = isServed(version, hash) && if (noise == null) inForce.version == version else isServed(version + 1, noise)
    if (!isAsSeen) return@writing KeepResult.Changed
    database.deviceQueries.unrevoked(vault).executeAsList().filter { it.id !in kept }.forEach { database.deviceQueries.revokeDevice(now, vault, it.id) }
    KeepResult.Kept(inForce.version, inForce.hash)
}

// ---- Attachments ----

/** Deletes the attachments that no entry named within [StorageLimits.PENDING_MILLIS], but for those of [keep]: whoever sends or names one now still has a use for it. */
internal fun SyncStore.deleteForgottenPending(vault: String, keep: Set<String>) =
    database.attachmentQueries.pendingBefore(vault, now - StorageLimits.PENDING_MILLIS).executeAsList().filter { it !in keep }.forEach { database.attachmentQueries.deletePending(vault, it) }

sealed interface BlobResult {
    data object Stored : BlobResult

    /** The device that sent it was cut off meanwhile: nothing is stored. */
    data object TokenInvalid : BlobResult

    /** The identifier is taken by other bytes. */
    data object Exists : BlobResult

    data object TooLarge : BlobResult

    data object QuotaExceeded : BlobResult

    /** What was sent is not all of what was announced, or another sending of the same attachment took its place: nothing is stored. */
    data object Incomplete : BlobResult
}

/** Why the attachment of [size] bytes is refused whatever its content, so that its bytes are not even read; null when it may come. The room is looked for by [beginBlob], once what nobody needs is deleted. */
fun SyncStore.blobRefusal(size: Long): BlobResult? = if (size > StorageLimits.BLOB_BYTES) BlobResult.TooLarge else null

private fun SyncStore.deleteForgottenStates(vault: String) =
    database.attachmentQueries.deleteForgottenStates(vault, now - StorageLimits.FORGOTTEN_STATE_MILLIS)

/** How many bytes of an attachment are in a row of the database, and in memory at once when it is read or written. */
const val CHUNK_BYTES = 1_048_576

private fun partsOf(size: Long): Int = ((size + CHUNK_BYTES - 1) / CHUNK_BYTES).toInt()

/** An attachment as stored: how many bytes it has, and the upload whose chunks hold them. */
class BlobHead internal constructor(val size: Long, internal val upload: String) {
    val parts: Int get() = partsOf(size)
}

/** How a sending begins. */
sealed interface BlobBegin {
    /** It may go on: [token] names it for [stageBlobChunk], [commitBlob] and [abandonBlob]. */
    class Begun(val token: String) : BlobBegin

    data object QuotaExceeded : BlobBegin

    /** The vault has [StorageLimits.SENDINGS] sendings under way: one of them may be a dead connection that the server has not seen end. */
    data object Busy : BlobBegin

    /** The device that sends it was cut off since its request began. */
    data object TokenInvalid : BlobBegin
}

/**
 * Begins the sending of the attachment [id], of [size] bytes. The sendings under way are counted here only, in the room of the vault: they are no usage of it (a keyring or a
 * recovery is never refused for them), and a vault has [StorageLimits.SENDINGS] of them at most. A sending of the same attachment takes the place of one that is under way: the former
 * fails at its next chunk. The chunks of a sending that received no byte for [StorageLimits.IDLE_UPLOAD_MILLIS] are deleted when the next one begins, or when the server starts.
 * [device] is the caller; null is not checked.
 */
fun SyncStore.beginBlob(vault: String, id: String, size: Long, maxBytes: Long, isState: Boolean = false, device: String? = null): BlobBegin {
    val token = encodeBase64Url(ByteArray(16).also(SecureRandom()::nextBytes))
    return writing {
        if (device != null && !deviceActive(vault, device)) return@writing BlobBegin.TokenInvalid
        deleteForgottenStates(vault)
        deleteForgottenPending(vault, keep = setOf(id))
        val before = now - StorageLimits.IDLE_UPLOAD_MILLIS
        database.attachmentQueries.deleteForgottenUploadChunks(vault, before)
        database.attachmentQueries.deleteForgottenUploads(vault, before)
        database.attachmentQueries.deleteChunksOfUploadsOf(vault, id)
        database.attachmentQueries.deleteUploadsOf(vault, id)
        if (database.attachmentQueries.uploadsOfVault(vault).executeAsOne() >= StorageLimits.SENDINGS) return@writing BlobBegin.Busy
        // One that is there already takes no more room: it is read to be compared.
        val isThere = database.attachmentQueries.attachmentExists(vault, id).executeAsOne() > 0
        // A state has its reserve, out of the reach of the files: the sendings under way do not count against it.
        val underWay = if (isState) 0L else database.attachmentQueries.uploadsUsage(vault).executeAsOne()
        if (!isThere && !(if (isState) hasRoomForSnapshot(vault, size, maxBytes, StorageLimits.STATE_RESERVE) else !isFull(vault, size + underWay, maxBytes))) return@writing BlobBegin.QuotaExceeded
        // What is there already reserves no room.
        database.attachmentQueries.insertUpload(vault, id, token, if (isThere) 0L else size, now)
        BlobBegin.Begun(token)
    }
}

/** What the sendings under way announced, over every vault: the disk has to hold them all. */
fun SyncStore.uploadsBytes(): Long = database.attachmentQueries.uploadsTotal().executeAsOne()

/** Throws away every sending that was under way: none outlives the server that was receiving it, and none is to keep its room for good. */
fun SyncStore.dropUnfinishedUploads() = writing<Unit> {
    database.attachmentQueries.deleteEveryUploadChunk()
    database.attachmentQueries.deleteEveryUpload()
}

/** Keeps the chunk number [part] (from 0) of the sending [token], false when it is not under way any more: [CHUNK_BYTES] bytes, the last one fewer. A write of its own: nothing waits for the next chunk with the database locked. */
fun SyncStore.stageBlobChunk(vault: String, id: String, token: String, part: Int, bytes: ByteArray): Boolean = writing {
    // Not for a sending that another took the place of, or that was forgotten: its chunks would be nobody's.
    if (database.attachmentQueries.uploadIsOpen(vault, id, token).executeAsOne() == 0L) return@writing false
    database.attachmentQueries.insertChunk(vault, id, token, part.toLong(), bytes)
    database.attachmentQueries.touchUpload(now, vault, id, token)
    true
}

/** Throws away what was sent of [token]. */
fun SyncStore.abandonBlob(vault: String, id: String, token: String) = writing<Unit> {
    // Only while it is under way: a sending that [commitBlob] ended has chunks that are the attachment's now.
    database.attachmentQueries.deleteOpenUploadChunks(vault, id, token)
    database.attachmentQueries.deleteUpload(vault, id, token)
}

/**
 * Ends the sending [token] of [size] bytes: the attachment, whole or not at all. The same bytes again are [BlobResult.Stored]. With [isState] it is what a snapshot to come will name: it
 * may use the reserve, and is deleted an hour later when no snapshot names it. With [isPending] it is what an entry to come will name (see [appendEntries]). What was sent is deleted when the
 * attachment is not stored by it. [device] is the caller, as in [beginBlob].
 */
fun SyncStore.commitBlob(vault: String, id: String, token: String, size: Long, maxBytes: Long, isState: Boolean = false, isPending: Boolean = false, device: String? = null): BlobResult = writing {
    deleteForgottenStates(vault)
    val isOpen = database.attachmentQueries.uploadIsOpen(vault, id, token).executeAsOne() > 0
    val held = database.attachmentQueries.chunksHeld(vault, id, token).executeAsOne()
    // No longer a sending under way, whose room would count twice.
    database.attachmentQueries.deleteUpload(vault, id, token)
    val there = database.attachmentQueries.attachmentUpload(vault, id).executeAsOneOrNull()
    var kept = false
    val result = when {
        device != null && !deviceActive(vault, device) -> BlobResult.TokenInvalid
        // Whatever the clock did, what is kept is what was announced and nothing else.
        !isOpen || held.parts != partsOf(size).toLong() || held.total != size -> BlobResult.Incomplete
        size > StorageLimits.BLOB_BYTES -> BlobResult.TooLarge
        there != null -> {
            val same = there.size == size && database.attachmentQueries.equalChunks(token, vault, id, there.upload).executeAsOne() == partsOf(size).toLong()
            if (same) {
                // For an entry to come it waits from now, if it waits; for nothing in particular it waits no more: its sender will not say when an entry names it.
                if (isPending) database.attachmentQueries.renewPending(now, vault, id) else if (!isState) database.attachmentQueries.stopWaiting(vault, id)
                BlobResult.Stored
            } else {
                BlobResult.Exists
            }
        }
        if (isState) !hasRoomForSnapshot(vault, size, maxBytes, StorageLimits.STATE_RESERVE) else isFull(vault, size, maxBytes) -> BlobResult.QuotaExceeded
        else -> {
            database.attachmentQueries.insertAttachment(vault, id, size, now, if (isState) 1 else 0, token, if (isPending) now else null)
            kept = true
            BlobResult.Stored
        }
    }
    if (!kept) database.attachmentQueries.deleteUploadChunks(vault, id, token)
    result
}

/** Stores the attachment from [bytes], which are held whole: for what is small, and for tests. The server cuts what it receives with [beginBlob] and [commitBlob]. */
fun SyncStore.putBlob(vault: String, id: String, bytes: ByteArray, maxBytes: Long, isState: Boolean = false, isPending: Boolean = false): BlobResult {
    if (bytes.size > StorageLimits.BLOB_BYTES) return BlobResult.TooLarge
    val token = when (val begun = beginBlob(vault, id, bytes.size.toLong(), maxBytes, isState)) {
        is BlobBegin.Begun -> begun.token
        BlobBegin.QuotaExceeded -> return BlobResult.QuotaExceeded
        BlobBegin.Busy -> error("The vault has too many sendings under way")
        BlobBegin.TokenInvalid -> return BlobResult.TokenInvalid
    }
    try {
        for (part in 0 until partsOf(bytes.size.toLong())) {
            stageBlobChunk(vault, id, token, part, bytes.copyOfRange(part * CHUNK_BYTES, minOf(bytes.size, (part + 1) * CHUNK_BYTES)))
        }
        return commitBlob(vault, id, token, bytes.size.toLong(), maxBytes, isState, isPending)
    } catch (e: Throwable) {
        abandonBlob(vault, id, token)
        throw e
    }
}

/** How many bytes an attachment has, null when it is not there. */
fun SyncStore.blobSize(vault: String, id: String): Long? = database.attachmentQueries.attachmentSize(vault, id).executeAsOneOrNull()

/** What an attachment is, null when it is not there. */
fun SyncStore.blobHead(vault: String, id: String): BlobHead? =
    database.attachmentQueries.attachmentUpload(vault, id).executeAsOneOrNull()?.let { BlobHead(it.size, it.upload) }

/** The chunk number [part] of the attachment [id] as [head] says it, null when it is gone (the attachment was deleted since). A read of its own, in no transaction: nothing is held between two. */
fun SyncStore.blobChunk(vault: String, id: String, head: BlobHead, part: Int): ByteArray? =
    database.attachmentQueries.attachmentChunk(vault, id, head.upload, part.toLong()).executeAsOneOrNull()

/** The attachment whole, which a reader of the server is never to ask: for what is small, and for tests. */
fun SyncStore.getBlob(vault: String, id: String): ByteArray? {
    val head = blobHead(vault, id) ?: return null
    val out = ByteArray(head.size.toInt())
    for (part in 0 until head.parts) blobChunk(vault, id, head, part)?.copyInto(out, part * CHUNK_BYTES) ?: return null
    return out
}

/** Deletes the attachment [id], which its entry was the last to need; false when a snapshot names it. One that is not there is deleted already. */
fun SyncStore.deleteBlob(vault: String, id: String): Boolean = writing {
    database.attachmentQueries.deleteUnreferencedAttachment(vault, id)
    database.attachmentQueries.attachmentExists(vault, id).executeAsOne() == 0L
}

// ---- Snapshots ----

sealed interface SnapshotResult {
    data object Stored : SnapshotResult

    /** Not framed as a snapshot header. */
    data object Malformed : SnapshotResult

    /** What it covers is not a position of this journal. */
    data object CursorInvalid : SnapshotResult

    data object BlobMissing : SnapshotResult

    /** As in [AppendResult.TokenInvalid]. */
    data object TokenInvalid : SnapshotResult

    data object Older : SnapshotResult

    /** Sealed under an epoch earlier than that of the keyring in force: its writer did not know of the change of key. */
    data object EpochOlder : SnapshotResult

    /** It says an epoch later than that of the keyring in force, as in [AppendResult.EpochNewer]. */
    data object EpochNewer : SnapshotResult

    data object QuotaExceeded : SnapshotResult
}

/** The clear part of a sealed snapshot header (`format-v1.md` § 9): the attachment it names, and its epoch. */
private class SnapshotFraming(val attachment: String, val epoch: Long)

private fun snapshotFraming(header: ByteArray): SnapshotFraming? {
    if (header.size < 45 + 256 + 16 || header.size > StorageLimits.HEADER_BYTES || header[0] != 1.toByte()) return null
    val epoch = (1..4).fold(0L) { acc, i -> (acc shl 8) or (header[i].toLong() and 0xff) }
    if (epoch < 1) return null
    return SnapshotFraming(header.copyOfRange(5, 21).joinToString("") { "%02x".format(it) }, epoch)
}

/**
 * Publishes a snapshot of [device] whose attachment [blob] is stored. What it covers (the entries up to [covers], a cursor) and the snapshots before it are
 * deleted [StorageLimits.SNAPSHOT_PURGE_DAYS] days later, by the first read or write of the vault after that, if [device] has its place still. Nothing here tells one that can be read
 * from another: until then those before it are served too, [StorageLimits.SNAPSHOTS] in all.
 *
 * An attachment is that of one snapshot, once: whoever sent a header again could have it stand for more than it does.
 */
fun SyncStore.putSnapshot(vault: String, device: String, blob: String, header: ByteArray, covers: String, maxBytes: Long): SnapshotResult {
    val framing = snapshotFraming(header)
    if (framing == null || framing.attachment != blob) return SnapshotResult.Malformed
    purgeDue(vault)
    return writing {
        if (!deviceActive(vault, device)) return@writing SnapshotResult.TokenInvalid
        if (database.attachmentQueries.attachmentExists(vault, blob).executeAsOne() == 0L) return@writing SnapshotResult.BlobMissing
        // In the transaction of the write, as a change of keyring is.
        val inForce = epochInForce(vault)
        if (inForce != null && framing.epoch < inForce) return@writing SnapshotResult.EpochOlder
        if (inForce != null && framing.epoch > inForce) return@writing SnapshotResult.EpochNewer
        val covered = positionOf(vault, covers) ?: return@writing SnapshotResult.CursorInvalid
        val same = database.snapshotQueries.snapshotOf(vault, blob).executeAsOneOrNull()
        // Its answer was lost.
        if (same != null && same.covers == covered && same.snapshotHeader.contentEquals(header)) return@writing SnapshotResult.Stored
        if (same != null || database.snapshotQueries.isFormer(vault, blob).executeAsOne() > 0) return@writing SnapshotResult.Older
        val latest = database.snapshotQueries.latestSnapshot(vault).executeAsOneOrNull()
        if (latest != null && covered < latest.covers) return@writing SnapshotResult.Older
        if (!hasRoomForSnapshot(vault, header.size.toLong(), maxBytes, StorageLimits.KEYRING_RESERVE)) return@writing SnapshotResult.QuotaExceeded
        val purgeAfter = now + StorageLimits.SNAPSHOT_PURGE_DAYS * 86_400_000L
        database.snapshotQueries.insertSnapshot(vault, blob, header, covered, now, purgeAfter, device)
        if (database.snapshotQueries.everySnapshot(vault).executeAsList().size > StorageLimits.SNAPSHOTS) dropOneSnapshot(vault, isLatestKept = true)
        SnapshotResult.Stored
    }
}

/** The [snapshots] that are kept, the newest first. With [isWhole] no entry of the journal was ever deleted: it can be read from its beginning without any of them. */
class KeptSnapshots(val snapshots: List<SnapshotRow>, val isWhole: Boolean)

/** Every snapshot of [vault] that is kept, for whoever cannot read the latest one. */
fun SyncStore.readSnapshots(vault: String): KeptSnapshots {
    purgeDue(vault)
    return database.reading {
        KeptSnapshots(
            database.snapshotQueries.servedSnapshots(vault).executeAsList().map { SnapshotRow(it.attachment, it.snapshotHeader, cursorOf(vault, it.covers)) },
            isWhole = database.entryQueries.entryCount(vault).executeAsOne() == lastSeq(vault),
        )
    }
}

/**
 * Deletes one of the snapshots of [vault], and false when there is none to delete. Never the oldest: with the journal, of which nothing was deleted since, it gives all that the others do,
 * and those may be of whoever stole a device. Those of devices that have no place any more go first, the only ones [ofCutOff]; then those of the device that has the most, so that it crowds
 * nobody out. The newest go before the others, but for the latest when [isLatestKept].
 */
private fun SyncStore.dropOneSnapshot(vault: String, isLatestKept: Boolean = false, ofCutOff: Boolean = false): Boolean {
    val every = database.snapshotQueries.everySnapshot(vault).executeAsList()
    val counts = every.groupingBy { it.device }.eachCount()
    val leaving = every.dropLast(1).drop(if (isLatestKept) 1 else 0).filter { it.is_cut_off || !ofCutOff }
        .maxWithOrNull(compareBy({ it.is_cut_off }, { if (it.is_cut_off) 0 else counts.getValue(it.device) }, { it.seq })) ?: return false
    database.snapshotQueries.deleteSnapshot(vault, leaving.seq)
    forgetStateOf(vault, leaving.attachment)
    return true
}

/** Deletes the snapshots of [vault] that say an epoch above [epoch], that of the keyring that the 24 words put in the place of those: nobody will have their key. */
private fun SyncStore.dropSnapshotsAbove(vault: String, epoch: Long) =
    database.snapshotQueries.snapshotHeaders(vault).executeAsList().filter { row -> snapshotFraming(row.snapshotHeader)?.let { it.epoch > epoch } == true }.forEach {
        database.snapshotQueries.deleteSnapshot(vault, it.seq)
        forgetStateOf(vault, it.attachment)
    }

private fun SyncStore.forgetStateOf(vault: String, attachment: String) {
    database.snapshotQueries.keepFormer(vault, attachment)
    database.attachmentQueries.deleteUnreferencedAttachment(vault, attachment)
}

/** Deletes snapshots that devices without a place any more left, until [size] bytes fit; false when they do not all the same. */
internal fun SyncStore.makeRoom(vault: String, size: Long, maxBytes: Long, reserve: Long = 0L): Boolean {
    while (isFull(vault, size, maxBytes, reserve)) if (!dropOneSnapshot(vault, ofCutOff = true)) return false
    return true
}

/** The same for a snapshot. The oldest one, left by a device without a place, does not count: it stays until another one takes its place, which it would otherwise keep out for good. */
private fun SyncStore.hasRoomForSnapshot(vault: String, size: Long, maxBytes: Long, reserve: Long): Boolean {
    val oldest = database.snapshotQueries.everySnapshot(vault).executeAsList().lastOrNull()?.takeIf { it.is_cut_off }
    return makeRoom(vault, size - (oldest?.bytes ?: 0L), maxBytes, reserve)
}

/** Deletes what a snapshot published more than 30 days ago covers, and the snapshots (with their attachments) before it, on the word of a device that has its place. */
internal fun SyncStore.purgeDue(vault: String) {
    val due = database.snapshotQueries.dueSnapshot(vault, now).executeAsOne()
    if (due.seq == null) return
    writing<Unit> {
        val current = database.snapshotQueries.dueSnapshot(vault, now).executeAsOne()
        val seq = current.seq ?: return@writing
        current.covers?.let { database.entryQueries.deleteEntriesUpTo(vault, it) }
        val older = database.snapshotQueries.snapshotAttachmentsBefore(vault, seq).executeAsList()
        database.snapshotQueries.deleteSnapshotsBefore(vault, seq)
        older.forEach { forgetStateOf(vault, it) }
        database.snapshotQueries.markPurged(vault, seq)
    }
}
