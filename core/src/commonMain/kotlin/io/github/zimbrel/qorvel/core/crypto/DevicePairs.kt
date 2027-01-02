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

/** The storage of the vault: its [origin], and the [deviceToken] by which it knows this device, unless it [isRefused] there: it was known, and is not any more. */
internal class KeptStorage(val origin: String, val deviceToken: String, val isRefused: Boolean = false) {
    override fun toString(): String = "KeptStorage(hidden)"
}

/**
 * Keeps the private keys of this device in its [vault], whose rows are encrypted under a key of the Android Keystore: the Keystore itself holds
 * neither X25519 nor Ed25519 before API 33. The public keys are computed again. What the vault holds, no journal shows.
 * The token that the storage gives this device once is kept with them.
 *
 * Those of an attempt to join a vault are kept aside: the pairs that open the vault there is stay in force until the other one is written down.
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
            if (sealing != null && signing != null) pairs(sealing, signing) else draw(SEALING, SIGNING)
        }
    }

    /** Other pairs, aside, in the place of those of a former attempt. They are the caller's to close. */
    suspend fun drawAside(): DevicePairs = lock.withLock {
        withContext(ioContext) {
            Libsodium.load()
            draw(ASIDE_SEALING, ASIDE_SIGNING)
        }
    }

    /** Those of the last attempt, null when none is aside. They are the caller's to close. */
    suspend fun aside(): DevicePairs? = lock.withLock {
        withContext(ioContext) {
            Libsodium.load()
            val sealing = stored(ASIDE_SEALING)
            val signing = stored(ASIDE_SIGNING)
            if (sealing != null && signing != null) pairs(sealing, signing) else null
        }
    }

    /** Has the pairs aside take the place of those in force, if [signingKey] is theirs still: the vault that they open is written down. */
    suspend fun settle(signingKey: ByteArray): Unit = lock.withLock {
        val sealing = vault.get(ASIDE_SEALING)
        val signing = vault.get(ASIDE_SIGNING)
        if (sealing == null || signing == null) return@withLock
        if (isAside(signingKey)) vault.change(OWNER, mapOf(SEALING to sealing, SIGNING to signing, ASIDE_SEALING to null, ASIDE_SIGNING to null))
    }

    private suspend fun isAside(signingKey: ByteArray): Boolean = stored(ASIDE_SIGNING)?.use { ed25519PublicKey(it) }?.contentEquals(signingKey) == true

    suspend fun dropAside(): Unit = lock.withLock {
        if (vault.get(ASIDE_SEALING) != null || vault.get(ASIDE_SIGNING) != null) vault.change(OWNER, mapOf(ASIDE_SEALING to null, ASIDE_SIGNING to null))
    }

    /** As [dropAside], if [signingKey] is theirs still: another attempt may have drawn its own since. */
    suspend fun dropAside(signingKey: ByteArray): Unit = lock.withLock {
        if (isAside(signingKey)) vault.change(OWNER, mapOf(ASIDE_SEALING to null, ASIDE_SIGNING to null))
    }

    /**
     * Whether this device keeps its two pairs, drawn by this launch or a former one: [loadOrCreate] then gives those very ones. None is drawn to tell,
     * and those that go with the process are not kept.
     */
    suspend fun areKept(): Boolean = lock.withLock {
        vault.storage == VaultStorage.ENCRYPTED_ROWS && listOf(SEALING, SIGNING).all { vault.get(it) != null }
    }

    /** What [storage] knows the device [id] by, once [write] put the row that holds it, with the pairs, in its own transaction. Nothing is kept when it says false. */
    suspend fun keep(storage: KeptStorage, id: String, write: (row: ByteArray) -> Boolean): Boolean = lock.withLock {
        val pairs = listOf(SEALING, SIGNING, ASIDE_SEALING, ASIDE_SIGNING).mapNotNull { key -> vault.get(key)?.let { key to it } }.toMap()
        val kept = pairs + mapOf(STORAGE_ORIGIN to storage.origin, STORAGE_TOKEN to storage.deviceToken, STORAGE_DEVICE to id)
        vault.replacing(mapOf(OWNER to kept.mapKeys { SecretKey.fieldOf(it.key) })) { rows -> write(checkNotNull(rows[OWNER])) }
    }

    /** The storage that knows the device [id], null when there is none: that of another identifier is no use to this one. */
    suspend fun storageOf(id: String): KeptStorage? = lock.withLock {
        val origin = vault.get(STORAGE_ORIGIN)
        val token = vault.get(STORAGE_TOKEN)
        if (origin == null || token == null || vault.get(STORAGE_DEVICE) != id) null else KeptStorage(origin, token, isRefused = vault.get(STORAGE_REFUSED) == token)
    }

    /** Whether the storage refuses [token], from now on and for the next launches: nothing is noted of one that has made way for another. */
    suspend fun noteRefused(token: String, isRefused: Boolean): Unit = lock.withLock {
        if (vault.get(STORAGE_TOKEN) != token || (vault.get(STORAGE_REFUSED) == token) == isRefused) return@withLock
        // The token stands for itself: what the vault holds is looked for in the journals, and hidden there.
        if (isRefused) vault.put(STORAGE_REFUSED, token) else vault.remove(STORAGE_REFUSED)
    }

    suspend fun forgetStorage() = lock.withLock { vault.remove(STORAGE_TOKEN) }

    private suspend fun stored(key: String): SecretBytes? = vault.get(key)?.let { SecretBytes(it.hexToByteArray()) }

    private suspend fun draw(sealingAt: String, signingAt: String): DevicePairs {
        val (sealing, signing) = List(2) { SecretBytes(randomBytes(KEY_BYTES)) }
        vault.change(OWNER, mapOf(sealingAt to sealing.read { it.toHexString() }, signingAt to signing.read { it.toHexString() }))
        return pairs(sealing, signing)
    }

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
        val ASIDE_SEALING = SecretKey.of(OWNER, "aside_x25519")
        val ASIDE_SIGNING = SecretKey.of(OWNER, "aside_ed25519")
        val STORAGE_ORIGIN = SecretKey.of(OWNER, "storage_origin")
        val STORAGE_TOKEN = SecretKey.of(OWNER, "storage_token")
        val STORAGE_REFUSED = SecretKey.of(OWNER, "storage_refused")
        val STORAGE_DEVICE = SecretKey.of(OWNER, "storage_device")
    }
}
