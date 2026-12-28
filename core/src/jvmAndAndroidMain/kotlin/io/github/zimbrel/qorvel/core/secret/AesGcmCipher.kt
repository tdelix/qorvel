package io.github.zimbrel.qorvel.core.secret

import java.security.GeneralSecurityException
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-GCM under [key]: `iv (12 bytes) + cipher text + tag (16 bytes)`. The IV is drawn by the
 * provider at each [seal], never passed in: an Android Keystore key demands it. No provider is named,
 * so that the one able to use [key] is chosen at init (Conscrypt comes first in the app).
 *
 * Random 96-bit IVs allow 2^32 encryptions under one key (NIST SP 800-38D, 8.3). The data key is not
 * rotated for that: the largest lists, refreshed as often as allowed, take years to get there.
 */
class AesGcmCipher(private val key: SecretKey) : VaultCipher {

    override fun seal(plain: ByteArray): ByteArray = seal(plain, Cipher.getInstance(TRANSFORMATION))

    /** [cipher] may have served before: it is initialised anew, which draws another IV. */
    internal fun seal(plain: ByteArray, cipher: Cipher): ByteArray {
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        if (iv == null || iv.size != IV_SIZE) throw GeneralSecurityException("unexpected IV size")
        return iv + cipher.doFinal(plain)
    }

    override fun open(sealed: ByteArray): ByteArray {
        if (sealed.size < IV_SIZE + TAG_BITS / 8) throw UnreadableCipherTextException()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, sealed, 0, IV_SIZE))
        return try {
            cipher.doFinal(sealed, IV_SIZE, sealed.size - IV_SIZE)
        } catch (_: AEADBadTagException) {
            throw UnreadableCipherTextException()
        }
    }

    companion object : DataKeys {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
        const val TAG_BITS = 128

        override fun draw(): ByteArray =
            KeyGenerator.getInstance("AES").apply { init(DataKeys.KEY_SIZE * 8) }.generateKey().encoded

        override fun cipher(key: ByteArray): DataCipher = KeyedCipher(key)
    }
}

/**
 * Encrypts under [key], and digests by HMAC-SHA-256 under another key drawn from it: one key never serves two algorithms. An import does
 * both for each channel: the engines are kept from one call to the next, as finding one costs more than what it does.
 */
private class KeyedCipher(key: ByteArray) : DataCipher {
    private val aes = AesGcmCipher(SecretKeySpec(key, "AES"))
    private val digestKey = SecretKeySpec(mac(SecretKeySpec(key, HMAC)).doFinal(DIGEST_LABEL), HMAC)
    private val ciphers = Spare { Cipher.getInstance(AesGcmCipher.TRANSFORMATION) }
    private val macs = Spare { mac(digestKey) }

    override fun seal(plain: ByteArray): ByteArray = ciphers.use { aes.seal(plain, it) }

    override fun open(sealed: ByteArray): ByteArray = aes.open(sealed)

    // Finished, it is ready for another text under the same key.
    override fun digest(plain: ByteArray): ByteArray = macs.use { it.doFinal(plain) }

    private companion object {
        const val HMAC = "HmacSHA256"
        val DIGEST_LABEL = "qorvel-digest-1".encodeToByteArray()

        fun mac(key: SecretKey): Mac = Mac.getInstance(HMAC).apply { init(key) }
    }
}

/** One engine kept for the next call; a call made meanwhile on another thread makes its own, and one that fails is dropped. */
private class Spare<T : Any>(private val make: () -> T) {
    private val kept = AtomicReference<T?>(null)

    inline fun <R> use(block: (T) -> R): R {
        val engine = kept.getAndSet(null) ?: make()
        return block(engine).also { kept.set(engine) }
    }
}
