package io.github.zimbrel.qorvel.core.crypto

import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException.Check

private const val FILE_KEY_LABEL = "qorvel/v1/file-key"

/** Size of a key wrapped under another: nonce, then the encrypted key and its tag. */
internal const val WRAPPED_KEY_BYTES = NONCE_BYTES + KEY_BYTES + TAG_BYTES

/** Encrypts the key of an attachment under [vaultKey], the key of the [epoch] of the entry or snapshot that cites it. */
internal fun wrapFileKey(
    fileKey: SecretBytes,
    vaultKey: SecretBytes,
    place: AttachmentPlace,
    epoch: Long,
    nonce: ByteArray = randomBytes(NONCE_BYTES),
): ByteArray {
    require(fileKey.size == KEY_BYTES) { "a file key holds $KEY_BYTES bytes, not ${fileKey.size}" }
    return nonce + fileKey.read { aeadSeal(vaultKey, nonce, fileKeyData(place, epoch), it) }
}

/** The key inside [wrapped], which the caller closes. Refused for another attachment, epoch or vault. */
internal fun unwrapFileKey(wrapped: ByteArray, vaultKey: SecretBytes, place: AttachmentPlace, epoch: Long): SecretBytes {
    if (wrapped.size != WRAPPED_KEY_BYTES) throw RefusedBytesException(Check.LENGTH)
    val sealedKey = wrapped.copyOfRange(NONCE_BYTES, WRAPPED_KEY_BYTES)
    return SecretBytes(aeadOpen(vaultKey, wrapped.copyOf(NONCE_BYTES), fileKeyData(place, epoch), sealedKey))
}

private fun fileKeyData(place: AttachmentPlace, epoch: Long): ByteArray =
    FILE_KEY_LABEL.encodeToByteArray() + place.vault.toByteArray() + u32(epoch) + place.identifier.toByteArray()
