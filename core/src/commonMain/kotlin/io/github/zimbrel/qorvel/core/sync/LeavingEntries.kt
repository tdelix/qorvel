package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.Keyring
import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException
import io.github.zimbrel.qorvel.core.crypto.SecretBytes
import io.github.zimbrel.qorvel.core.crypto.SeenCounters
import io.github.zimbrel.qorvel.core.crypto.openEntry
import io.github.zimbrel.qorvel.core.crypto.openSnapshotHeader
import io.github.zimbrel.qorvel.core.crypto.sha256
import io.github.zimbrel.qorvel.core.crypto.signedEpoch

/**
 * What a journal holds of devices about to lose their place, for a device that has read nothing of it: the [counters] of their entries, and the hash of the
 * header of the latest snapshot that can be read when one of them made it, null otherwise.
 */
internal class LeavingEntries(val counters: Map<Identifier, SeenCounters>, val snapshot: ByteArray?)

/**
 * Reads the whole journal, a [page] after the other, for what it holds of the devices [leaving], by the keys of [keyring]. Nothing is applied. What cannot
 * be read is not counted, nor is the snapshot of one of [revoked], which lost its place before it may have made it: the one before is then looked at, among [snapshots]. Of what a snapshot stands for, only the word of a device that stays is taken: one that leaves could count what it is still to write.
 */
internal suspend fun leavingEntries(
    leaving: Set<Identifier>,
    keyring: Keyring,
    revoked: Set<Identifier>,
    snapshots: suspend () -> StoredSnapshots,
    page: suspend (position: String?) -> JournalPage,
): LeavingEntries {
    val keys = HashMap<Long, SecretBytes?>()
    fun keyOf(epoch: Long) = keys.getOrPut(epoch) { keyring.vaultKeyOf(epoch) } ?: throw RefusedBytesException(RefusedBytesException.Check.EPOCH)
    fun signingKeyOf(author: Identifier) = keyring.body.devices.find { it.identifier == author }?.signingKey
    try {
        val read = HashMap<Identifier, MutableSet<Long>>()
        var latest: StoredSnapshot? = null
        var position: String? = null
        do {
            val next = page(position)
            next.entries.forEach { bytes ->
                val entry = orNull { openEntry(bytes, keyring.vault, keyOf(signedEpoch(bytes)), ::signingKeyOf) }
                if (entry != null && entry.author in leaving) read.getOrPut(entry.author, ::HashSet) += entry.counter
            }
            latest = next.snapshot ?: latest
            position = next.position
        } while (next.hasMore)
        val counters = read.mapValues { (_, counters) -> seenCountersOf(counters.sorted()) }
        fun read(snapshot: StoredSnapshot) =
            orNull { openSnapshotHeader(snapshot.header, keyring.vault, keyOf(signedEpoch(snapshot.header)), ::signingKeyOf) }?.takeIf { it.author !in revoked }?.let { snapshot to it }
        val (snapshot, header) = latest?.let { read(it) ?: snapshots().all.firstNotNullOfOrNull(::read) } ?: return LeavingEntries(counters, snapshot = null)
        if (header.author in leaving) return LeavingEntries(counters, sha256(snapshot.header))
        return LeavingEntries(counters + header.covered.filterKeys { it in leaving }, snapshot = null)
    } finally {
        keys.values.forEach { it?.close() }
    }
}

private fun <T : Any> orNull(open: () -> T): T? = try {
    open()
} catch (_: RefusedBytesException) {
    null
}
