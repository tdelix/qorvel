package io.github.zimbrel.qorvel.core.vault

/**
 * What a device that holds the 24 words and nothing else asks of a storage, to join the vault: the storage of the Docker server, as `spec/api/sync-v1.yaml`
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

    /** Puts [next] in force of [vault] if [expected] is the version in force still; false when it is not. */
    suspend fun swapKeyring(vault: String, expected: Long, next: ByteArray, recoveryToken: ByteArray): Boolean
}

class KeyringVersion(val version: Long, val bytes: ByteArray)
