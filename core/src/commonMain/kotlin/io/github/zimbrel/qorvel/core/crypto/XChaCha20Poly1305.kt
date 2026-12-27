@file:OptIn(ExperimentalUnsignedTypes::class)

package io.github.zimbrel.qorvel.core.crypto

import com.ionspin.kotlin.crypto.aead.AeadCorrupedOrTamperedDataException
import com.ionspin.kotlin.crypto.aead.AuthenticatedEncryptionWithAssociatedData
import com.ionspin.kotlin.crypto.util.LibsodiumRandom

internal const val KEY_BYTES = 32
internal const val NONCE_BYTES = 24
internal const val TAG_BYTES = 16

/** [size] unpredictable bytes, for a key, a nonce or an identifier. */
internal fun randomBytes(size: Int): ByteArray = LibsodiumRandom.buf(size).asByteArray()

/** Encrypts [plain] and binds it to [ad]; the tag follows the ciphertext. A [nonce] never serves twice under one key. */
internal fun aeadSeal(key: SecretBytes, nonce: ByteArray, ad: ByteArray, plain: ByteArray): ByteArray {
    requireSizes(key, nonce)
    return key.read {
        AuthenticatedEncryptionWithAssociatedData.xChaCha20Poly1305IetfEncrypt(
            plain.asUByteArray(), ad.asUByteArray(), nonce.asUByteArray(), it.asUByteArray(),
        ).asByteArray()
    }
}

/** What [aeadSeal] was given, or a refusal when a bit of [sealed], of [ad] or of the key is another. */
internal fun aeadOpen(key: SecretBytes, nonce: ByteArray, ad: ByteArray, sealed: ByteArray): ByteArray {
    requireSizes(key, nonce)
    if (sealed.size < TAG_BYTES) throw RefusedBytesException(RefusedBytesException.Check.LENGTH)
    return key.read {
        try {
            AuthenticatedEncryptionWithAssociatedData.xChaCha20Poly1305IetfDecrypt(
                sealed.asUByteArray(), ad.asUByteArray(), nonce.asUByteArray(), it.asUByteArray(),
            ).asByteArray()
        } catch (_: AeadCorrupedOrTamperedDataException) {
            throw RefusedBytesException(RefusedBytesException.Check.DECRYPTION)
        }
    }
}

/** The native code reads the full size of both, whatever it is given. */
private fun requireSizes(key: SecretBytes, nonce: ByteArray) {
    require(key.size == KEY_BYTES) { "a key holds $KEY_BYTES bytes, not ${key.size}" }
    require(nonce.size == NONCE_BYTES) { "a nonce holds $NONCE_BYTES bytes, not ${nonce.size}" }
}
