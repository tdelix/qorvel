package io.github.zimbrel.qorvel.server.sync

/** Limits of the attachments and the snapshots fixed by `spec/api/sync-v1.yaml`. */
object StorageLimits {
    /** 50 MiB of padded content and what sealing adds. */
    const val BLOB_BYTES = 52_442_425L
    const val SNAPSHOT_PURGE_DAYS = 30L

    /** A sealed snapshot header is a few hundred bytes: far above that is not one. */
    const val HEADER_BYTES = 65_536
    const val KEYRING_BYTES = 1_048_576

    /**
     * What a vault may keep over its quota: one more state, and then the header of its snapshot and keyrings. A full vault would otherwise stay full, as only a snapshot
     * has entries deleted, and could shut nobody out any more.
     */
    const val STATE_RESERVE = BLOB_BYTES
    const val KEYRING_RESERVE = STATE_RESERVE + 16L * 1_048_576L

    /** How long a state waits for its snapshot. */
    const val FORGOTTEN_STATE_MILLIS = 3_600_000L
}

/** True when [vault] has no room for [size] bytes more, even in the [reserve] it has over [maxBytes]. */
internal fun SyncStore.isFull(vault: String, size: Long, maxBytes: Long, reserve: Long = 0L): Boolean = usageBytes(vault) + size - reserve > maxBytes

// ---- Keyring ----

sealed interface SwapResult {
    /** The keyring is in force, at [version]. */
    class Swapped(val version: Long) : SwapResult

    /** What the caller saw in force is not, or is not kept: another keyring came first. */
    data object Changed : SwapResult

    /** Not framed as a keyring, of another vault, or not the next of the chain. */
    data object Malformed : SwapResult

    data object QuotaExceeded : SwapResult
}

/**
 * Puts [next] in force when it follows the keyring [expected]: its vault, version one above, and the hash of that keyring. A device
 * [expected] must be the version in force. With [anyKept] (the recovery token) it may be any version served; the versions above are then
 * no longer served, but stay kept. All in one transaction: of two writers from the same version, one wins and the other gets [SwapResult.Changed].
 */
fun SyncStore.swapKeyring(vault: String, expected: Long, next: ByteArray, anyKept: Boolean, maxBytes: Long): SwapResult = writing {
    val inForce = keyringInForce(vault) ?: return@writing SwapResult.Changed
    val base = when {
        expected == inForce.version -> inForce.bytes
        anyKept -> keyringVersion(vault, expected)
        else -> null
    } ?: return@writing SwapResult.Changed
    val header = KeyringHeader.parse(next)
    if (header == null || header.vault != vault || header.version != expected + 1 || !constantTimeEquals(header.previousHash, sha256(base))) {
        return@writing SwapResult.Malformed
    }
    if (isFull(vault, next.size.toLong(), maxBytes, StorageLimits.KEYRING_RESERVE)) return@writing SwapResult.QuotaExceeded
    if (expected != inForce.version) database.keyringQueries.setAsideAbove(vault, expected)
    putInForce(vault, header, next, isNewCode = false)
    SwapResult.Swapped(header.version)
}

// ---- Attachments ----

sealed interface BlobResult {
    data object Stored : BlobResult

    /** The identifier is taken by other bytes. */
    data object Exists : BlobResult

    data object TooLarge : BlobResult

    data object QuotaExceeded : BlobResult
}

/** Why the attachment [id] of [size] bytes is refused whatever its content, so that its bytes are not even read; null when it may come. */
fun SyncStore.blobRefusal(vault: String, id: String, size: Long, maxBytes: Long, isState: Boolean = false): BlobResult? {
    if (size > StorageLimits.BLOB_BYTES) return BlobResult.TooLarge
    val reserve = if (isState) StorageLimits.STATE_RESERVE else 0L
    // One that is there already takes no more room.
    if (!isFull(vault, size, maxBytes, reserve) || database.attachmentQueries.attachmentExists(vault, id).executeAsOne() > 0) return null
    writing<Unit> { deleteForgottenStates(vault) }
    return if (isFull(vault, size, maxBytes, reserve)) BlobResult.QuotaExceeded else null
}

private fun SyncStore.deleteForgottenStates(vault: String) =
    database.attachmentQueries.deleteForgottenStates(vault, now - StorageLimits.FORGOTTEN_STATE_MILLIS)

/**
 * Stores the attachment once, whole or not at all. The same bytes again are [BlobResult.Stored]. With [isState] it is what a snapshot to come will name: it may use the
 * reserve, and is deleted an hour later when no snapshot names it.
 */
fun SyncStore.putBlob(vault: String, id: String, bytes: ByteArray, maxBytes: Long, isState: Boolean = false): BlobResult {
    if (bytes.size > StorageLimits.BLOB_BYTES) return BlobResult.TooLarge
    return writing {
        deleteForgottenStates(vault)
        val there = database.attachmentQueries.attachmentById(vault, id).executeAsOneOrNull()
        when {
            there != null -> if (there.contentEquals(bytes)) BlobResult.Stored else BlobResult.Exists
            isFull(vault, bytes.size.toLong(), maxBytes, if (isState) StorageLimits.STATE_RESERVE else 0L) -> BlobResult.QuotaExceeded
            else -> {
                database.attachmentQueries.insertAttachment(vault, id, bytes.size.toLong(), bytes, now, if (isState) 1 else 0)
                BlobResult.Stored
            }
        }
    }
}

/** How many bytes an attachment has, null when it is not there. */
fun SyncStore.blobSize(vault: String, id: String): Long? = database.attachmentQueries.attachmentSize(vault, id).executeAsOneOrNull()

fun SyncStore.getBlob(vault: String, id: String): ByteArray? = database.attachmentQueries.attachmentById(vault, id).executeAsOneOrNull()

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
 * Publishes a snapshot whose attachment [blob] is stored. What it covers (the entries up to [covers], a cursor) and the snapshots before it are
 * deleted [StorageLimits.SNAPSHOT_PURGE_DAYS] days later, by the first read or write of the vault after that.
 */
fun SyncStore.putSnapshot(vault: String, blob: String, header: ByteArray, covers: String, maxBytes: Long): SnapshotResult {
    val framing = snapshotFraming(header)
    if (framing == null || framing.attachment != blob) return SnapshotResult.Malformed
    purgeDue(vault)
    return writing {
        if (database.attachmentQueries.attachmentExists(vault, blob).executeAsOne() == 0L) return@writing SnapshotResult.BlobMissing
        // In the transaction of the write, as a change of keyring is.
        val inForce = epochInForce(vault)
        if (inForce != null && framing.epoch < inForce) return@writing SnapshotResult.EpochOlder
        if (inForce != null && framing.epoch > inForce) return@writing SnapshotResult.EpochNewer
        val latest = database.snapshotQueries.latestSnapshot(vault).executeAsOneOrNull()
        val covered = positionOf(vault, covers) ?: return@writing SnapshotResult.CursorInvalid
        if (latest != null && covered < latest.covers) return@writing SnapshotResult.Older
        if (isFull(vault, header.size.toLong(), maxBytes, StorageLimits.KEYRING_RESERVE)) return@writing SnapshotResult.QuotaExceeded
        val purgeAfter = now + StorageLimits.SNAPSHOT_PURGE_DAYS * 86_400_000L
        database.snapshotQueries.insertSnapshot(vault, blob, header, covered, now, purgeAfter)
        SnapshotResult.Stored
    }
}

/** Deletes what a snapshot published more than 30 days ago covers, and the snapshots (with their attachments) before it. */
internal fun SyncStore.purgeDue(vault: String) {
    val due = database.snapshotQueries.dueSnapshot(vault, now).executeAsOne()
    if (due.seq == null) return
    writing<Unit> {
        val current = database.snapshotQueries.dueSnapshot(vault, now).executeAsOne()
        val seq = current.seq ?: return@writing
        current.covers?.let { database.entryQueries.deleteEntriesUpTo(vault, it) }
        val older = database.snapshotQueries.snapshotAttachmentsBefore(vault, seq).executeAsList()
        database.snapshotQueries.deleteSnapshotsBefore(vault, seq)
        older.forEach { database.attachmentQueries.deleteUnreferencedAttachment(vault, it) }
        database.snapshotQueries.markPurged(vault, now)
    }
}
