package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.sync.JournalPage
import io.github.zimbrel.qorvel.core.sync.StoredSnapshots

/**
 * What a device that holds the 24 words asks of a storage, to join the vault or to change them: the storage of the Docker server, as `spec/api/sync-v1.yaml`
 * has it. The tokens are the bytes of `format-v1.md` § 2, never their text. A call is one request; one that fails throws, and what it throws says neither a
 * token nor an identifier.
 */
interface RecoveryStorage {
    /** The vault whose recovery token is [recoveryToken], null when the storage knows none. */
    suspend fun findVault(recoveryToken: ByteArray): String?

    /** The token of the new [device] of [vault], null when this device has one already or had one that was revoked. */
    suspend fun addDevice(vault: String, device: String, recoveryToken: ByteArray): String?

    /** The version [version] of the keyring of [vault], the one in force when it is null, as a device of the vault reads it; null when there is none. */
    suspend fun keyring(vault: String, deviceToken: String, version: Long?): KeyringVersion?

    /** At most [limit] entries of the journal of [vault] after [position], from the beginning when it is null, as a device of the vault reads them. */
    suspend fun entries(vault: String, deviceToken: String, position: String?, limit: Int): JournalPage

    /** The snapshots of [vault] that are kept, as [io.github.zimbrel.qorvel.core.sync.JournalStorage.snapshots]. */
    suspend fun snapshots(vault: String, deviceToken: String): StoredSnapshots

    /**
     * Has the storage refuse every device of [vault] but those of [kept] from then on, all at once. [version] is that of the last keyring that holds, of hash [hash]; [noise] is the hash of the
     * one after it, that nobody takes, null when there is none. The same again does no harm, and answers the same.
     */
    suspend fun keepOnly(vault: String, kept: Set<String>, version: Long, hash: ByteArray, noise: ByteArray?, recoveryToken: ByteArray): KeptDevices

    /**
     * Puts [next] in force of [vault] after the version [expected], and sets aside those that came since. False, and nothing done, when the keyring in force is not that
     * of hash [inForce] any more.
     */
    suspend fun swapKeyring(vault: String, expected: Long, inForce: ByteArray, next: ByteArray, recoveryToken: ByteArray): Boolean

    /**
     * Puts [next], which changes the words, in force of [vault] after the version [expected], and has the vault found by the token of hash [newTokenHash] in
     * the place of [recoveryToken]: both in one go. False when the storage did neither: [expected] is not in force any more, or [recoveryToken] is not that
     * of the vault.
     */
    suspend fun changeCode(vault: String, expected: Long, next: ByteArray, recoveryToken: ByteArray, newTokenHash: ByteArray): Boolean
}

/** [wordsVersion] comes with the one in force: the last version that the 24 words signed, as the storage has it. Null when it does not know. */
class KeyringVersion(val version: Long, val bytes: ByteArray, val wordsVersion: Long? = null)

/** What came of [RecoveryStorage.keepOnly]. */
sealed interface KeptDevices {
    /** Nobody else is let in any more. [inForce] is the hash of the keyring in force. */
    class Done(val inForce: ByteArray) : KeptDevices

    /** The storage has other keyrings than those that were seen: nobody was cut off. */
    data object Changed : KeptDevices

    /** It is of a version that knows of no such thing, and would do a part of what is needed without saying so. */
    data object StorageTooOld : KeptDevices
}
