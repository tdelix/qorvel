@file:OptIn(ExperimentalUnsignedTypes::class)

package io.github.zimbrel.qorvel.core.crypto

import com.ionspin.kotlin.crypto.signature.InvalidSignatureException
import com.ionspin.kotlin.crypto.signature.Signature

internal const val SIGNATURE_BYTES = 64

/** The public key of the pair that [seed], the private key of RFC 8032, gives. */
internal fun ed25519PublicKey(seed: SecretBytes): ByteArray = withKeyPair(seed) { publicKey, _ -> publicKey }

internal fun ed25519Sign(seed: SecretBytes, message: ByteArray): ByteArray = withKeyPair(seed) { _, secretKey ->
    Signature.detached(message.asUByteArray(), secretKey.asUByteArray()).asByteArray()
}

/**
 * Whether the holder of [publicKey] signed [message]. Every device has to give the same verdict: one that is not reduced, not canonical or
 * of small order is refused, and the equation is checked without the cofactor.
 */
internal fun ed25519Verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
    // The native code reads the full size of both, whatever it is given.
    if (publicKey.size != KEY_BYTES || signature.size != SIGNATURE_BYTES) return false
    return try {
        Signature.verifyDetached(signature.asUByteArray(), message.asUByteArray(), publicKey.asUByteArray())
        true
    } catch (_: InvalidSignatureException) {
        false
    }
}

/** libsodium signs with the seed followed by the public key; that array lives for the time of [block]. */
private fun <T> withKeyPair(seed: SecretBytes, block: (publicKey: ByteArray, secretKey: ByteArray) -> T): T {
    require(seed.size == KEY_BYTES) { "a private key holds $KEY_BYTES bytes, not ${seed.size}" }
    val pair = seed.read { Signature.seedKeypair(it.asUByteArray()) }
    try {
        return block(pair.publicKey.asByteArray(), pair.secretKey.asByteArray())
    } finally {
        pair.secretKey.fill(0u)
    }
}
