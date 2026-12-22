package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.Keyring
import io.github.zimbrel.qorvel.core.vault.HouseholdVault

/** The keyring held here, next to that of the storage. */
internal enum class Following {
    /** Both are the same one. */
    IN_FORCE,

    /** This device took one or more that came after its own: the vault is to be opened again. */
    MOVED,

    /** That of the storage does not follow from the one held here, or is not there: nothing is to be read or written with either. */
    APART,
}

/** Has the vault of this device go from its keyring to that of [storage], one version after the other, each checked against the one before. */
internal class KeyringFollower(private val household: HouseholdVault, private val storage: JournalStorage) {
    suspend fun follow(held: Keyring): Following {
        val last = storage.keyring()
        if (last.version <= held.version) return if (last.bytes.contentEquals(held.bytes)) Following.IN_FORCE else Following.APART
        for (version in held.version + 1..last.version) {
            val next = if (version == last.version) last.bytes else storage.keyringsOf(version).singleOrNull()
            // Those taken so far stay: each of them is in the chain, whatever comes after.
            if (next == null || !household.follow(next)) return Following.APART
        }
        return Following.MOVED
    }

    /** Whether [held] is in force still, for the storage and here: to be asked right before anything is sent under its key. This device may change it too, here last. */
    suspend fun isInForce(held: Keyring): Boolean = storage.keyring().bytes.contentEquals(held.bytes) && household.holds(held)
}
