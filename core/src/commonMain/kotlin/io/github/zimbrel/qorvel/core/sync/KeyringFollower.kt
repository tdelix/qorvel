package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.ForkEnd
import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.Keyring
import io.github.zimbrel.qorvel.core.crypto.KeyringBranch
import io.github.zimbrel.qorvel.core.crypto.KeyringReader
import io.github.zimbrel.qorvel.core.crypto.endOfFork
import io.github.zimbrel.qorvel.core.crypto.sha256
import io.github.zimbrel.qorvel.core.vault.HouseholdVault
import io.github.zimbrel.qorvel.core.vault.OpenedVault

/** Why nothing is exchanged any more: the keyring of the storage is not one that this device can go on with by itself. */
class KeyringIssue(
    val kind: Kind,

    /** Those it is about, named as in the list of the devices: who left this one out, or who is back. */
    val devices: Set<String> = emptySet(),

    /** What the user says yes to, for a [Kind.RETURNED]. */
    internal val keyring: ByteArray? = null,
) {
    enum class Kind {
        /** This device has no place in it any more. If nobody of the household did that, the 24 words take the vault back. */
        LEFT_OUT,

        /** Two devices changed the vault without knowing of one another, and nothing tells who is right: the 24 words do. */
        WORDS_NEEDED,

        /** The right one brings back a device that this one knows as taken out: the user is to say whether it is so. */
        RETURNED,

        /** It is of before the one held here: the storage was put back from a copy, or was not told of the last change. */
        EARLIER,

        /** It is missing, or is not one: whoever could write to the storage put anything there. The 24 words put the right one back. */
        UNREADABLE,
    }

    override fun equals(other: Any?): Boolean = other is KeyringIssue && kind == other.kind && devices == other.devices && keyring.contentEquals(other.keyring)

    override fun hashCode(): Int = kind.hashCode()

    override fun toString(): String = "KeyringIssue($kind)"
}

/** The keyring held here, next to that of the storage. */
internal sealed interface Following {
    /** Both are the same one. */
    data object InForce : Following

    /** This device took one or more in the place of its own: the vault is to be opened again. */
    data object Moved : Following

    /** Nothing is to be read or written with either. */
    class Apart(val issue: KeyringIssue) : Following
}

/**
 * What parts the keyring held here from that of the storage: the last one they have in [common], and what came after it on each side. [theirs] is null when
 * it is not a keyring that anybody could write.
 */
internal class KeyringFork(val common: Keyring, val ours: KeyringBranch?, val theirs: KeyringBranch?, val theirChain: List<ByteArray>) : AutoCloseable {
    override fun close() {
        common.close()
        ours?.close()
        theirs?.close()
    }
}

/** Has the vault of this device go from its keyring to that of [storage], one version after the other, each checked against the one before. */
internal class KeyringFollower(private val household: HouseholdVault, private val storage: JournalStorage, private val journal: ChangeJournal) {
    /** The keyring whose returning devices the user agreed to. */
    var allowed: ByteArray? = null

    suspend fun follow(vault: OpenedVault): Following {
        val held = vault.keyring
        val last = storage.keyring()
        if (last.bytes.contentEquals(held.bytes)) return Following.InForce
        var version = held.version
        while (version < last.version) {
            val next = last.at(version + 1) ?: return apart(KeyringIssue.Kind.UNREADABLE)
            if (!household.follow(next)) break
            version++
        }
        // Those taken so far stay: each of them is in the chain, whatever comes after.
        if (version > held.version) return Following.Moved
        return forkOf(vault, last).use { fork ->
            val theirs = fork.theirs
            when {
                fork.theirChain.isEmpty() -> apart(KeyringIssue.Kind.EARLIER)
                theirs == null -> apart(KeyringIssue.Kind.UNREADABLE)
                fork.ours == null -> if (theirs.last == null) leftOutBy(theirs) else Following.Moved
                else -> when (endOfFork(fork.ours, theirs)) {
                    ForkEnd.THEIRS -> if (theirs.last == null) leftOutBy(theirs) else adopt(vault, fork, theirs.last)
                    // The storage takes another branch than its own from the words alone.
                    ForkEnd.OURS, ForkEnd.WORDS_NEEDED -> apart(KeyringIssue.Kind.WORDS_NEEDED)
                }
            }
        }
    }

    private fun apart(kind: KeyringIssue.Kind) = Following.Apart(KeyringIssue(kind))

    private fun leftOutBy(branch: KeyringBranch) =
        Following.Apart(KeyringIssue(KeyringIssue.Kind.LEFT_OUT, if (branch.author == Identifier.RECOVERY) emptySet() else setOf("${branch.author}")))

    private suspend fun adopt(vault: OpenedVault, fork: KeyringFork, next: Keyring): Following {
        val gone = vault.keyring.body.devices.filterNot { it.isActive }.mapTo(HashSet()) { it.identifier }
        val returned = next.body.devices.filter { it.isActive && it.identifier in gone }.mapTo(LinkedHashSet()) { "${it.identifier}" }
        if (returned.isNotEmpty() && !allowed.contentEquals(next.hash)) return Following.Apart(KeyringIssue(KeyringIssue.Kind.RETURNED, returned, next.hash))
        take(vault, fork, fork.theirChain)
        return Following.Moved
    }

    /** Puts [chain] in the place of what this device held after the common keyring; false when that one changed meanwhile. */
    suspend fun take(vault: OpenedVault, fork: KeyringFork, chain: List<ByteArray>): Boolean {
        val sent = if (vault.keyring.epoch > fork.common.epoch) sentUnderLostKeys(vault, fork.common.epoch) else emptyList()
        return household.adopt(vault.keyring, fork.common, chain) { next -> journal.sealElsewhere(vault.keyring, next, fork.common.epoch, sent) }
    }

    /** The entries of this device that nobody opens once the keys later than [epoch] are given up. */
    private suspend fun sentUnderLostKeys(vault: OpenedVault, epoch: Long): List<ByteArray> = buildList {
        var position: String? = null
        while (true) {
            val page = storage.readSince(position, SyncEngine.ENTRIES_AT_ONCE)
            addAll(page.entries.filter { journal.isOwnAfter(epoch, it, vault) })
            // It would be asked the same thing again and again.
            if (page.hasMore && page.position == position) throw StorageException()
            if (!page.hasMore) return@buildList
            position = page.position
        }
    }

    /** The caller closes it. The first keyring at the latest is common to all, unless the storage changed it. */
    suspend fun forkOf(vault: OpenedVault, last: StoredKeyring): KeyringFork {
        val held = vault.keyring
        var version = minOf(held.version, last.version)
        while (version > 1 && !last.at(version).contentEquals(household.keyringOf(version))) version--
        val reader = KeyringReader(vault.author, vault.pairs.sealing.privateKey)
        val bytes = household.keyringOf(version)
        val isCommon = bytes != null && last.at(version).contentEquals(bytes)
        val common = if (isCommon) Keyring.reopen(bytes!!, sha256(bytes), held.vault, reader) else Keyring.reopen(held.bytes, held.hash, held.vault, reader)
        if (!isCommon) return KeyringFork(common, ours = null, theirs = null, theirChain = listOf(last.bytes))
        val ours = (version + 1..held.version).mapNotNull { household.keyringOf(it) }
        val theirs = (version + 1..last.version).map { last.at(it) }
        val chain = theirs.takeWhile { it != null }.filterNotNull()
        val branch = if (chain.size < theirs.size) null else KeyringBranch.read(common, chain, reader)
        return KeyringFork(common, KeyringBranch.read(common, ours, reader), branch, chain.ifEmpty { if (theirs.isEmpty()) emptyList() else listOf(last.bytes) })
    }

    private suspend fun StoredKeyring.at(version: Long): ByteArray? = if (version == this.version) bytes else storage.keyringsOf(version).singleOrNull()

    /** Whether [held] is in force still, for the storage and here: to be asked right before anything is sent under its key. This device may change it too, here last. */
    suspend fun isInForce(held: Keyring): Boolean = storage.keyring().bytes.contentEquals(held.bytes) && household.holds(held)
}
