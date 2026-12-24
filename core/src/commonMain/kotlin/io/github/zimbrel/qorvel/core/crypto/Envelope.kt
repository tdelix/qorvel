package io.github.zimbrel.qorvel.core.crypto

import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException.Check

private const val VERSION: Byte = 1
private const val EPHEMERAL_KEY_AT = 1
private const val NONCE_AT = EPHEMERAL_KEY_AT + KEY_BYTES
private const val SEALED_KEY_AT = NONCE_AT + NONCE_BYTES
private const val LABEL = "qorvel/v1/seal"

/** Size of an envelope: version, ephemeral public key, nonce, then the sealed key and its tag. */
internal const val ENVELOPE_BYTES = SEALED_KEY_AT + KEY_BYTES + TAG_BYTES

/** What an envelope is made for. It opens for that alone: not in another vault or epoch, nor for another recipient or use. */
internal class EnvelopePurpose private constructor(vault: Identifier, epoch: Long, recipient: Identifier, usage: Byte) {
    val associatedData: ByteArray = byteArrayOf(VERSION) + vault.toByteArray() + u32(epoch) + recipient.toByteArray() + usage

    companion object {
        fun vaultKeyToDevice(vault: Identifier, epoch: Long, device: Identifier): EnvelopePurpose {
            require(device != Identifier.RECOVERY) { "this identifier is not that of a device" }
            return EnvelopePurpose(vault, epoch, device, 1)
        }

        fun vaultKeyToRecovery(vault: Identifier, epoch: Long) = EnvelopePurpose(vault, epoch, Identifier.RECOVERY, 2)

        fun backupKeyToRecovery(vault: Identifier, epoch: Long) = EnvelopePurpose(vault, epoch, Identifier.RECOVERY, 3)
    }
}

/**
 * Seals [key] to the holder of the private part of [recipientKey]. The envelope does not tell who made it: only a signature over what
 * carries it does.
 */
internal fun sealEnvelope(key: SecretBytes, recipientKey: ByteArray, purpose: EnvelopePurpose): ByteArray =
    SecretBytes(randomBytes(KEY_BYTES)).use { sealEnvelope(key, recipientKey, purpose, it, randomBytes(NONCE_BYTES)) }

/** [ephemeralKey] and [nonce] serve for this one envelope: only a test gives known ones. */
internal fun sealEnvelope(
    key: SecretBytes,
    recipientKey: ByteArray,
    purpose: EnvelopePurpose,
    ephemeralKey: SecretBytes,
    nonce: ByteArray,
): ByteArray {
    require(key.size == KEY_BYTES) { "an envelope holds a key of $KEY_BYTES bytes, not ${key.size}" }
    val ephemeralPublicKey = x25519PublicKey(ephemeralKey)
    val sealedKey = x25519(ephemeralKey, recipientKey).use { shared ->
        envelopeKey(shared, ephemeralPublicKey, recipientKey).use { sealing ->
            key.read { aeadSeal(sealing, nonce, purpose.associatedData, it) }
        }
    }
    return byteArrayOf(VERSION) + ephemeralPublicKey + nonce + sealedKey
}

/** The key inside [envelope], which the caller closes. Refused unless it was sealed to [privateKey] and for [purpose]. */
internal fun openEnvelope(envelope: ByteArray, privateKey: SecretBytes, purpose: EnvelopePurpose): SecretBytes {
    if (envelope.isEmpty()) throw RefusedBytesException(Check.LENGTH)
    if (envelope[0] != VERSION) throw RefusedBytesException(Check.VERSION)
    if (envelope.size != ENVELOPE_BYTES) throw RefusedBytesException(Check.LENGTH)
    val ephemeralPublicKey = envelope.copyOfRange(EPHEMERAL_KEY_AT, NONCE_AT)
    val nonce = envelope.copyOfRange(NONCE_AT, SEALED_KEY_AT)
    val sealedKey = envelope.copyOfRange(SEALED_KEY_AT, ENVELOPE_BYTES)
    return x25519(privateKey, ephemeralPublicKey).use { shared ->
        envelopeKey(shared, ephemeralPublicKey, x25519PublicKey(privateKey)).use { sealing ->
            SecretBytes(aeadOpen(sealing, nonce, purpose.associatedData, sealedKey))
        }
    }
}

private fun envelopeKey(shared: SecretBytes, ephemeralPublicKey: ByteArray, recipientKey: ByteArray): SecretBytes =
    hkdfSha256(shared, LABEL.encodeToByteArray(), KEY_BYTES, salt = sha256(ephemeralPublicKey, recipientKey))
