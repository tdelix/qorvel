package io.github.zimbrel.qorvel.core.crypto

import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.secret.SecretKey
import io.github.zimbrel.qorvel.core.secret.VaultStorage
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * What makes this device one of those of a vault: [sealing], the X25519 pair to which its keys are sealed, and [signing], the Ed25519 pair
 * that signs what it writes.
 *
 * [kept] is false when this device could not keep them: they go with the process, and the next launch may find those of before. The user is
 * told, and nothing that has to outlive the session is built on them.
 */
internal class DevicePairs(val sealing: KeyPair, val signing: KeyPair, val kept: Boolean) : AutoCloseable {
    override fun close() {
        sealing.close()
        signing.close()
    }

    override fun toString(): String = "DevicePairs(hidden)"
}

/**
 * Keeps the private keys of this device in its [vault], whose rows are encrypted under a key of the Android Keystore: the Keystore itself holds
 * neither X25519 nor Ed25519 before API 33. The public keys are computed again. What the vault holds, no journal shows.
 */
internal class DevicePairStore(private val vault: CipherSecretVault, private val ioContext: CoroutineContext) {
    private val lock = Mutex()

    /** The pairs of this device, drawn the first time. They are the caller's to close. */
    suspend fun loadOrCreate(): DevicePairs = lock.withLock {
        withContext(ioContext) {
            Libsodium.load()
            val sealing = stored(SEALING)
            val signing = stored(SIGNING)
            // One alone: the app was killed before it kept the other, and nobody has seen either.
            if (sealing != null && signing != null) pairs(sealing, signing) else pairs(draw(SEALING), draw(SIGNING))
        }
    }

    /** Other pairs, in the place of those there may be. They are the caller's to close. */
    suspend fun replace(): DevicePairs = lock.withLock {
        withContext(ioContext) {
            Libsodium.load()
            pairs(draw(SEALING), draw(SIGNING))
        }
    }

    /**
     * Whether this device keeps its two pairs, drawn by this launch or a former one: [loadOrCreate] then gives those very ones. None is drawn to tell,
     * and those that go with the process are not kept.
     */
    suspend fun areKept(): Boolean = lock.withLock {
        vault.storage == VaultStorage.ENCRYPTED_ROWS && listOf(SEALING, SIGNING).all { vault.get(it) != null }
    }

    private suspend fun stored(key: String): SecretBytes? = vault.get(key)?.let { SecretBytes(it.hexToByteArray()) }

    private suspend fun draw(key: String): SecretBytes =
        SecretBytes(randomBytes(KEY_BYTES)).also { drawn -> vault.put(key, drawn.read { it.toHexString() }) }

    private fun pairs(sealing: SecretBytes, signing: SecretBytes) = DevicePairs(
        KeyPair(x25519PublicKey(sealing), sealing),
        KeyPair(ed25519PublicKey(signing), signing),
        kept = vault.storage == VaultStorage.ENCRYPTED_ROWS,
    )

    internal companion object {
        /** In the place of a source, whose identifiers are UUIDs. */
        const val OWNER = "device"
        val SEALING = SecretKey.of(OWNER, "x25519")
        val SIGNING = SecretKey.of(OWNER, "ed25519")
    }
}
