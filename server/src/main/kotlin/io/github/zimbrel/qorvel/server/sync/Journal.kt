package io.github.zimbrel.qorvel.server.sync

/** Limits of the journal fixed by `spec/api/sync-v1.yaml`. */
object JournalLimits {
    const val ENTRY_BYTES = 1_048_576
    const val BATCH = 100
    const val PAGE = 500
    const val DEFAULT_PAGE = 200

    /** What a page holds at most, in bytes, but for one entry: more entries come in the next page (`more`). */
    const val PAGE_BYTES = 8L * 1_048_576L
}

/** The clear part of a sealed entry (`format-v1.md` § 7): the identifier and the epoch, read from the bytes. */
internal class EntryHeader(val id: String, val epoch: Long) {
    companion object {
        // 1 + 4 + 16 + 24, then at least the smallest tier (256) and the tag (16).
        private const val MIN_SIZE = 45 + 256 + 16

        fun parse(bytes: ByteArray): EntryHeader? {
            if (bytes.size < MIN_SIZE || bytes[0] != 1.toByte()) return null
            val epoch = (1..4).fold(0L) { acc, i -> (acc shl 8) or (bytes[i].toLong() and 0xff) }
            if (epoch < 1) return null
            return EntryHeader(bytes.copyOfRange(5, 21).joinToString("") { "%02x".format(it) }, epoch)
        }
    }
}

sealed interface AppendResult {
    /** Stored (or already there); [cursor] is the position of the last entry of the vault. */
    class Appended(val cursor: String) : AppendResult

    /** An identifier is there with other bytes: nothing was stored. */
    data object EntryExists : AppendResult

    /** No entry, too many, or one that is not framed as an entry. */
    data object Malformed : AppendResult

    /** An entry over 1 MiB. */
    data object TooLarge : AppendResult

    /** What the vault keeps would pass its quota. */
    data object QuotaExceeded : AppendResult

    /**
     * A new entry is sealed under an epoch earlier than that of the keyring in force: its writer did not know of the change of key. Nothing was
     * stored. An entry that is there already, with the same bytes, is never refused for it.
     */
    data object EpochOlder : AppendResult

    /**
     * A new entry says an epoch later than that of the keyring in force. Whoever changes the key puts the keyring there before anything sealed under it, so no
     * device of the vault writes that. Nothing was stored.
     */
    data object EpochNewer : AppendResult

    /** An attachment that the batch names is not there (never sent, or given back after it waited too long): nothing was stored. */
    data object BlobMissing : AppendResult

    /** The device was cut off since it was let in. */
    data object TokenInvalid : AppendResult
}

class SnapshotRow(val attachment: String, val header: ByteArray, val covers: String)

class JournalPage(val entries: List<ByteArray>, val cursor: String, val more: Boolean, val snapshot: SnapshotRow?)

sealed interface ReadResult {
    class Read(val page: JournalPage) : ReadResult

    /** The cursor is not a position of this journal. */
    data object CursorInvalid : ReadResult

    /** The limit is out of range. */
    data object Malformed : ReadResult
}

/**
 * Adds the [entries] that [device] sends to the journal of [vault], all or none, each with the sequence number the storage gives it, in one transaction.
 * An identifier already there with the same bytes is not stored twice; with other bytes, nothing is stored. [blobs] are the attachments that the entries
 * name: a new entry needs them all, and they wait for nothing any more.
 */
fun SyncStore.appendEntries(vault: String, device: String, entries: List<ByteArray>, maxBytes: Long, blobs: List<String> = emptyList()): AppendResult {
    if (entries.isEmpty() || entries.size > JournalLimits.BATCH || blobs.size > JournalLimits.BATCH || blobs.any { !isId(it) }) return AppendResult.Malformed
    if (entries.any { it.size > JournalLimits.ENTRY_BYTES }) return AppendResult.TooLarge
    val headers = entries.map { EntryHeader.parse(it) ?: return AppendResult.Malformed }
    purgeDue(vault)
    return appendInTransaction(vault, device, entries, headers, maxBytes, blobs.toSet())
}

private fun SyncStore.appendInTransaction(vault: String, device: String, entries: List<ByteArray>, headers: List<EntryHeader>, maxBytes: Long, blobs: Set<String>): AppendResult =
    writing {
        // Between the moment it was let in and this one a slow sender has all the time there is, and the words may have cut it off.
        if (!deviceActive(vault, device)) return@writing AppendResult.TokenInvalid
        val queries = database.entryQueries
        val known = HashMap<String, ByteArray>()
        val fresh = ArrayList<Pair<EntryHeader, ByteArray>>()
        entries.forEachIndexed { i, bytes ->
            val header = headers[i]
            val there = known[header.id] ?: queries.entryById(vault, header.id).executeAsOneOrNull()?.bytes
            if (there != null) {
                if (!there.contentEquals(bytes)) return@writing AppendResult.EntryExists
            } else {
                fresh += header to bytes
            }
            known[header.id] = bytes
        }
        val added = fresh.distinctBy { it.first.id }
        // In the transaction of the write, as a change of keyring is: whichever comes first, the other sees it.
        if (added.isNotEmpty()) {
            val inForce = epochInForce(vault)
            if (inForce != null && added.any { it.first.epoch < inForce }) return@writing AppendResult.EpochOlder
            if (inForce != null && added.any { it.first.epoch > inForce }) return@writing AppendResult.EpochNewer
        }
        // A batch already stored is answered as it was, whatever became of the attachments it named.
        if (added.isNotEmpty() && blobs.any { database.attachmentQueries.attachmentExists(vault, it).executeAsOne() == 0L }) return@writing AppendResult.BlobMissing
        // What is there already is accepted again, however full the vault is.
        val size = added.sumOf { it.second.size.toLong() }
        if (added.isNotEmpty() && isFull(vault, size, maxBytes)) {
            deleteForgottenPending(vault, keep = blobs)
            if (!makeRoom(vault, size, maxBytes)) return@writing AppendResult.QuotaExceeded
        }
        if (added.isNotEmpty()) noteGeneration(vault)
        added.forEach { (header, bytes) ->
            database.vaultQueries.bumpSeq(vault)
            queries.insertEntry(vault, header.id, header.epoch, bytes, now)
        }
        blobs.forEach { database.attachmentQueries.confirmAttachment(vault, it) }
        AppendResult.Appended(cursorOf(vault, lastSeq(vault)))
    }

/** The entries of [vault] after the cursor [after] (all of them without it), in the order they were received. */
fun SyncStore.readEntries(vault: String, after: String?, limit: Int): ReadResult {
    if (limit < 1 || limit > JournalLimits.PAGE) return ReadResult.Malformed
    purgeDue(vault)
    return database.reading {
        val latest = database.snapshotQueries.latestSnapshot(vault).executeAsOneOrNull()
        val last = lastSeq(vault)
        val from = if (after == null) 0L else positionOf(vault, after) ?: return@reading ReadResult.CursorInvalid
        // The sizes first: a page of full entries (1 MiB each) is never held whole when it would be far over what a request may cost.
        val sizes = database.entryQueries.entrySizesAfter(vault, from, limit + 1L).executeAsList()
        var total = 0L
        val count = sizes.take(limit).takeWhile { size -> (total == 0L || total + size.size <= JournalLimits.PAGE_BYTES).also { total += size.size } }.size
        val rows = database.entryQueries.entriesAfter(vault, from, count.toLong()).executeAsList()
        val page = rows
        val more = sizes.size > count
        val cursor = if (more) page.last().seq else maxOf(from, last)
        ReadResult.Read(
            JournalPage(page.map { it.bytes }, cursorOf(vault, cursor), more, latest?.let { SnapshotRow(it.attachment, it.snapshotHeader, cursorOf(vault, it.covers)) }),
        )
    }
}

/** How many bytes the entries of the page that [readEntries] would give have, about: it says nothing of a cursor that is refused. */
fun SyncStore.pageBytes(vault: String, after: String?, limit: Int): Long = database.reading {
    val from = if (after == null) 0L else positionOf(vault, after) ?: return@reading 0L
    val sizes = database.entryQueries.entrySizesAfter(vault, from, limit.coerceIn(1, JournalLimits.PAGE).toLong()).executeAsList()
    minOf(sizes.sumOf { it.size }, JournalLimits.PAGE_BYTES)
}

/** The last position given in the journal of [vault], 0 before the first entry; it never goes back, purged entries included. */
internal fun SyncStore.lastSeq(vault: String): Long = database.vaultQueries.lastSeq(vault).executeAsOneOrNull() ?: 0L
