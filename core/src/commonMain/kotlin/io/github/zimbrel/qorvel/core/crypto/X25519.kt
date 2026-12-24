@file:OptIn(ExperimentalUnsignedTypes::class)

package io.github.zimbrel.qorvel.core.crypto

import com.ionspin.kotlin.crypto.GeneralLibsodiumException
import com.ionspin.kotlin.crypto.scalarmult.ScalarMultiplication

/** The public key of [privateKey], any 32 bytes: X25519 itself sets the bits that have to be. */
internal fun x25519PublicKey(privateKey: SecretBytes): ByteArray {
    require(privateKey.size == KEY_BYTES) { "a private key holds $KEY_BYTES bytes, not ${privateKey.size}" }
    return privateKey.read { ScalarMultiplication.scalarMultiplicationBase(it.asUByteArray()).asByteArray() }
}

/** The secret both sides share. Refused when it is zero, which a [publicKey] of low order gives with every private key. */
internal fun x25519(privateKey: SecretBytes, publicKey: ByteArray): SecretBytes {
    require(privateKey.size == KEY_BYTES) { "a private key holds $KEY_BYTES bytes, not ${privateKey.size}" }
    require(publicKey.size == KEY_BYTES) { "a public key holds $KEY_BYTES bytes, not ${publicKey.size}" }
    return privateKey.read {
        try {
            SecretBytes(ScalarMultiplication.scalarMultiplication(it.asUByteArray(), publicKey.asUByteArray()).asByteArray())
        } catch (_: GeneralLibsodiumException) {
            throw RefusedBytesException(RefusedBytesException.Check.PUBLIC_KEY)
        }
    }
}

/** Whether nothing can be sealed to [publicKey]: every private key gives zero with it, so any one tells. */
internal fun isLowOrder(publicKey: ByteArray): Boolean = try {
    SecretBytes(ByteArray(KEY_BYTES)).use { x25519(it, publicKey) }.close()
    false
} catch (_: RefusedBytesException) {
    true
}
