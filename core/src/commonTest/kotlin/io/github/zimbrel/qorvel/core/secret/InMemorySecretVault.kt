package io.github.zimbrel.qorvel.core.secret

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile
import kotlin.random.Random

/**
 * Test double of [SecretVault], kept in memory. Its "encryption" (random nonce, then XOR with a
 * per-instance key) only keeps the plain value out of the cipher text: it protects nothing.
 */
class InMemorySecretVault(private val random: Random = Random.Default) : SecretVault {

    private val writeLock = Mutex()
    private val key = random.nextBytes(KEY_SIZE)

    // Replaced whole on each write, so that knownValues() reads it without a lock.
    @Volatile
    private var values: Map<String, String> = emptyMap()

    override suspend fun put(key: String, value: String) {
        SecretKey.sourceIdOf(key)
        writeLock.withLock { values = values + (key to value) }
    }

    override suspend fun get(key: String): String? {
        SecretKey.sourceIdOf(key)
        return values[key]
    }

    override suspend fun remove(key: String) {
        SecretKey.sourceIdOf(key)
        writeLock.withLock { values = values - key }
    }

    override suspend fun encrypt(plain: String): ByteArray {
        val nonce = random.nextBytes(NONCE_SIZE)
        return nonce + xor(nonce, plain.encodeToByteArray())
    }

    override suspend fun decrypt(cipher: ByteArray): String {
        val nonce = cipher.copyOfRange(0, NONCE_SIZE)
        return xor(nonce, cipher.copyOfRange(NONCE_SIZE, cipher.size)).decodeToString()
    }

    override suspend fun digest(plain: String): String =
        xor(ByteArray(NONCE_SIZE), plain.encodeToByteArray()).contentHashCode().toUInt().toString(16).padStart(DIGEST_LENGTH, '0')

    override fun knownValues(): Set<String> = values.values.toSet()

    private fun xor(nonce: ByteArray, data: ByteArray): ByteArray =
        ByteArray(data.size) { i -> (data[i].toInt() xor key[i % KEY_SIZE].toInt() xor nonce[i % NONCE_SIZE].toInt()).toByte() }

    private companion object {
        const val KEY_SIZE = 32
        const val NONCE_SIZE = 12
        const val DIGEST_LENGTH = 16
    }
}
