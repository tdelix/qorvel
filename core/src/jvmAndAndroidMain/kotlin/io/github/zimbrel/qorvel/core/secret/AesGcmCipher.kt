package io.github.zimbrel.qorvel.core.secret

import java.security.GeneralSecurityException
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

    override fun seal(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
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

/** Encrypts under [key], and digests by HMAC-SHA-256 under another key drawn from it: one key never serves two algorithms. */
private class KeyedCipher(key: ByteArray) : DataCipher, VaultCipher by AesGcmCipher(SecretKeySpec(key, "AES")) {
    private val digestKey = SecretKeySpec(hmac(SecretKeySpec(key, HMAC), DIGEST_LABEL), HMAC)

    override fun digest(plain: ByteArray): ByteArray = hmac(digestKey, plain)

    private companion object {
        const val HMAC = "HmacSHA256"
        val DIGEST_LABEL = "qorvel-digest-1".encodeToByteArray()

        fun hmac(key: SecretKey, plain: ByteArray): ByteArray = Mac.getInstance(HMAC).apply { init(key) }.doFinal(plain)
    }
}
