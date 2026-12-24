package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.sync.JournalPage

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

    /** Has the storage refuse the device [id] of [vault] from then on. It does nothing for one that the storage does not know. */
    suspend fun dropDevice(vault: String, deviceToken: String, id: String)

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
