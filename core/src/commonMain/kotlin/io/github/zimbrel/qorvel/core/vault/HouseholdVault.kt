package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.crypto.DevicePairStore
import io.github.zimbrel.qorvel.core.crypto.DevicePairs
import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.KEY_BYTES
import io.github.zimbrel.qorvel.core.crypto.Keyring
import io.github.zimbrel.qorvel.core.crypto.KeyringDevice
import io.github.zimbrel.qorvel.core.crypto.KeyringReader
import io.github.zimbrel.qorvel.core.crypto.Libsodium
import io.github.zimbrel.qorvel.core.crypto.RecoveryKeys
import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException
import io.github.zimbrel.qorvel.core.crypto.SecretBytes
import io.github.zimbrel.qorvel.core.crypto.firstKeyring
import io.github.zimbrel.qorvel.core.crypto.randomBytes
import io.github.zimbrel.qorvel.core.crypto.sha256
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.secret.VaultStorage
import io.github.zimbrel.qorvel.core.sync.Outbox
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.uuid.Uuid

/** The vault of the household, as this device finds it. */
enum class VaultState {
    /** There is none, and one can be made. */
    NONE,

    /**
     * The Keystore does not keep the keys of this device: they would go with the process. No vault is made with such keys, and the one there may be
     * is not opened with them.
     */
    KEYS_NOT_KEPT,

    /** There is one, whose keyring this device opens. */
    OPEN,

    /** There is one, but this device lost the keys that open it. Nothing of it is erased: the 24 words take it back. */
    UNREADABLE,
}

/**
 * The vault this device made or joined. It is made on demand alone, never by itself, and nothing is written of it before the user showed that the 24
 * words are kept: until then the database is that of a device without a vault.
 *
 * What it keeps in the tables `vault` and `keyring` says nothing without the keys of the device, which the vault of its secrets, [secrets], holds.
 *
 * @param deviceId the identifier of this device, author of its records: that of [io.github.zimbrel.qorvel.core.overlay.DeviceIdStore].
 */
class HouseholdVault(
    private val database: QorvelDatabase,
    private val secrets: CipherSecretVault,
    deviceId: String,
    private val clock: Clock,
    private val ioContext: CoroutineContext,
) {
    // The very bytes of the identifier that the clock values carry: one device has one name.
    private val device = Identifier(Uuid.parse(deviceId).toByteArray())
    private val pairStore = DevicePairStore(secrets, ioContext)
    private val making = Mutex()

    suspend fun state(): VaultState {
        val exists = withContext(ioContext) { exists() }
        if (secrets.storage != VaultStorage.ENCRYPTED_ROWS) return VaultState.KEYS_NOT_KEPT
        if (!exists) return VaultState.NONE
        return open()?.use { VaultState.OPEN } ?: VaultState.UNREADABLE
    }

    /**
     * New words for a vault to be made by [NewVault.confirm], or null unless [state] is [VaultState.NONE]. Nothing is written yet, and closing them leaves
     * no trace. [device] is what the other devices will call this one.
     */
    suspend fun prepare(device: DeviceDescription): NewVault? {
        if (state() != VaultState.NONE) return null
        return withContext(ioContext) {
            Libsodium.load()
            NewVault(SecretBytes(randomBytes(KEY_BYTES))) { make(it, device) }
        }
    }

    /** Makes the vault of [entropy]: all of it is written, or nothing. False when there is one already, or when the keys of this device are not kept. */
    private suspend fun make(entropy: SecretBytes, description: DeviceDescription): Boolean = making.withLock {
        withContext(NonCancellable + ioContext) {
            if (exists()) return@withContext false
            pairStore.loadOrCreate().use { pairs ->
                if (!pairs.kept) return@withContext false
                RecoveryKeys.of(entropy).use { words ->
                    val vaultId = words.newVaultId()
                    val self = KeyringDevice(
                        device, description.name, description.platform, pairs.sealing.publicKey, pairs.signing.publicKey, addedBy = Identifier.RECOVERY,
                    )
                    val sealed = firstKeyring(vaultId, words, listOf(self))
                    // Read as the next launch will: a keyring this device cannot open is not one to keep.
                    reopen(sealed, sha256(sealed), vaultId, pairs).use { it.keepAsFirst() }
                }
            }
        }
    }

    /** All this device holds waits from then on to be told to the others. */
    private fun Keyring.keepAsFirst(): Boolean {
        val now = clock.now().toEpochMilliseconds()
        return database.transactionWithResult {
            if (exists()) return@transactionWithResult false
            database.vaultQueries.insert(vault.toByteArray(), body.recovery.sealingKey, body.recovery.signingKey, now)
            database.keyringQueries.insert(version, epoch, hash, bytes, now)
            Outbox(database).noteEverything(now)
            true
        }
    }

    /** The vault with the keys of this device, which the caller closes; null when there is none, or when this device has not the keys to open it. */
    internal suspend fun open(): OpenedVault? = withContext(ioContext) {
        val row = database.vaultQueries.selectOne().executeAsOneOrNull()
        val kept = database.keyringQueries.selectLatest().executeAsOneOrNull()
        if (row == null || kept == null || !holdsPairs()) return@withContext null
        val pairs = pairStore.loadOrCreate()
        try {
            OpenedVault(device, reopen(kept.sealed_, kept.sha256, Identifier(row.vault_id), pairs), pairs)
        } catch (_: RefusedBytesException) {
            pairs.close()
            null
        }
    }

    /** Asked before the pairs are: new ones are drawn in the place of those missing, and open nothing. */
    private suspend fun holdsPairs() =
        secrets.storage == VaultStorage.ENCRYPTED_ROWS && listOf(DevicePairStore.SEALING, DevicePairStore.SIGNING).all { secrets.get(it) != null }

    private fun reopen(sealed: ByteArray, hash: ByteArray, vaultId: Identifier, pairs: DevicePairs) =
        Keyring.reopen(sealed, hash, vaultId, KeyringReader(device, pairs.sealing.privateKey))

    private fun exists() = database.vaultQueries.selectOne().executeAsOneOrNull() != null
}

/** What the other devices of the household see of this one, in their list: its [name], and the [platform] it runs. The storage never reads them. */
data class DeviceDescription(val name: String, val platform: String)

/** The vault opened by this device, [author] of what it writes there. */
internal class OpenedVault(val author: Identifier, val keyring: Keyring, val pairs: DevicePairs) : AutoCloseable {
    override fun close() {
        keyring.close()
        pairs.close()
    }

    override fun toString(): String = "OpenedVault(hidden)"
}
