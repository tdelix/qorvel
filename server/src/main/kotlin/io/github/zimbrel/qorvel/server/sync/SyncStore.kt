package io.github.zimbrel.qorvel.server.sync

import io.github.zimbrel.qorvel.server.db.ServerDatabase
import java.time.Clock

/** The keyring in force, and the hash of its bytes (what the next one must name). */
class StoredKeyring(val version: Long, val bytes: ByteArray, val hash: ByteArray)

sealed interface CreateResult {
    data object Created : CreateResult

    /** This vault, or this recovery token, exists already: told alike. */
    data object Exists : CreateResult
}

sealed interface ChangeRecoveryResult {
    data object Changed : ChangeRecoveryResult

    /** Another keyring is in force than the one the caller saw. */
    data object KeyringChanged : ChangeRecoveryResult

    /** The new keyring is not framed as a keyring of this vault that follows the one in force. */
    data object Malformed : ChangeRecoveryResult

    /** What the vault keeps would pass its quota. */
    data object QuotaExceeded : ChangeRecoveryResult

    /** The new hash is the one of another vault. */
    data object Refused : ChangeRecoveryResult
}

/** What the sync module keeps, in one SQLite file. Every method that writes several rows does it in one transaction. */
class SyncStore(internal val database: ServerDatabase, internal val clock: Clock = Clock.systemUTC()) {
    internal val now get() = clock.millis()

    /**
     * The writers of one process queue here, in turn and for as long as it takes: SQLite alone would have them ask again and again, and fail
     * after a few seconds.
     */
    internal val writes = java.util.concurrent.locks.ReentrantLock()

    /** Creates a vault with its first device token and its first keyring, all or nothing. */
    fun createVault(
        vault: String,
        device: String,
        recoveryHash: ByteArray,
        keyring: ByteArray,
        keyringVersion: Long,
        deviceTokenHash: ByteArray,
    ): CreateResult = database.transactionWithResult {
        if (database.vaultQueries.vaultExists(vault).executeAsOne() > 0 ||
            database.vaultQueries.vaultByRecoveryHash(recoveryHash).executeAsOneOrNull() != null
        ) {
            return@transactionWithResult CreateResult.Exists
        }
        database.vaultQueries.insertVault(vault, recoveryHash, now)
        database.keyringQueries.insertKeyring(vault, keyringVersion, keyring, sha256(keyring), now)
        database.deviceQueries.insertDevice(vault, device, deviceTokenHash, now)
        CreateResult.Created
    }

    /** The vault of a recovery token hash. */
    fun findVault(recoveryHash: ByteArray): String? =
        database.vaultQueries.vaultByRecoveryHash(recoveryHash).executeAsOneOrNull()

    /** The vault and device of an active device token hash; null when unknown or revoked. */
    fun authenticateDevice(tokenHash: ByteArray): Pair<String, String>? =
        database.deviceQueries.activeDeviceByTokenHash(tokenHash).executeAsOneOrNull()?.let { it.vault to it.id }

    fun keyringInForce(vault: String): StoredKeyring? =
        database.keyringQueries.keyringInForce(vault).executeAsOneOrNull()?.let { StoredKeyring(it.version, it.bytes, it.hash) }

    /** The epoch of the keyring in force, null when none can be read. */
    fun epochInForce(vault: String): Long? = keyringInForce(vault)?.let { KeyringHeader.parse(it.bytes)?.epoch }

    fun keyringVersion(vault: String, version: Long): ByteArray? =
        database.keyringQueries.keyringVersion(vault, version).executeAsOneOrNull()

    fun keyringCount(vault: String): Long = database.keyringQueries.countKeyrings(vault).executeAsOne()

    fun recoveryHashOf(vault: String): ByteArray? = database.vaultQueries.recoveryHashOf(vault).executeAsOneOrNull()

    /**
     * Puts the next keyring in force and replaces the recovery hash, in one transaction: the vault stays, the old token becomes unknown.
     * [expectedVersion] is the version the caller saw in force; [beforeCommit] runs inside the transaction (a failure there changes nothing).
     */
    fun changeRecovery(
        vault: String,
        expectedVersion: Long,
        keyring: ByteArray,
        newRecoveryHash: ByteArray,
        maxBytes: Long = Long.MAX_VALUE,
        beforeCommit: () -> Unit = {},
    ): ChangeRecoveryResult = database.transactionWithResult {
        val current = keyringInForce(vault)
        val header = KeyringHeader.parse(keyring)
        if (current == null || current.version != expectedVersion) return@transactionWithResult ChangeRecoveryResult.KeyringChanged
        if (header == null || header.vault != vault || header.version != current.version + 1 ||
            !constantTimeEquals(header.previousHash, current.hash)
        ) {
            return@transactionWithResult ChangeRecoveryResult.Malformed
        }
        if (usageBytes(vault) + keyring.size > maxBytes) return@transactionWithResult ChangeRecoveryResult.QuotaExceeded
        val owner = database.vaultQueries.vaultByRecoveryHash(newRecoveryHash).executeAsOneOrNull()
        if (owner != null && owner != vault) return@transactionWithResult ChangeRecoveryResult.Refused
        database.keyringQueries.insertKeyring(vault, header.version, keyring, sha256(keyring), now)
        database.vaultQueries.replaceRecoveryHash(newRecoveryHash, vault)
        beforeCommit()
        ChangeRecoveryResult.Changed
    }

    /** True when [vault] exists. */
    fun vaultExists(vault: String): Boolean = database.vaultQueries.vaultExists(vault).executeAsOne() > 0

    /** Adds a device with its token hash; false when this device has, or had, a token. */
    fun addDevice(vault: String, device: String, tokenHash: ByteArray): Boolean = database.transactionWithResult {
        if (database.deviceQueries.deviceExists(vault, device).executeAsOne() > 0) return@transactionWithResult false
        database.deviceQueries.insertDevice(vault, device, tokenHash, now)
        true
    }

    /** True when the device has, or had, a token. */
    fun deviceKnown(vault: String, device: String): Boolean = database.deviceQueries.deviceExists(vault, device).executeAsOne() > 0

    /** True while the device holds an active token. */
    fun deviceActive(vault: String, device: String): Boolean = database.deviceQueries.deviceIsActive(vault, device).executeAsOne() > 0

    /** Revokes the token of a device, at once and for good. An unknown or revoked device changes nothing. */
    fun revokeDevice(vault: String, device: String) = database.deviceQueries.revokeDevice(now, vault, device)

    /** What the vault keeps, in bytes: entries, attachments, snapshot headers and every keyring version. */
    fun usageBytes(vault: String): Long = database.transactionWithResult {
        database.entryQueries.entryBytes(vault).executeAsOne() + database.attachmentQueries.vaultUsage(vault).executeAsOne() +
            database.snapshotQueries.snapshotBytes(vault).executeAsOne() + database.keyringQueries.keyringBytes(vault).executeAsOne()
    }

    /** What the storage keeps for itself, by name. */
    fun setting(name: String): ByteArray? = database.settingQueries.settingValue(name).executeAsOneOrNull()

    fun putSetting(name: String, value: ByteArray) = database.settingQueries.putSetting(name, value)
}
