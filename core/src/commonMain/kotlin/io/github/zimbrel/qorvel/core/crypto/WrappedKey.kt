package io.github.zimbrel.qorvel.core.crypto

import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException.Check

private const val FILE_KEY_LABEL = "qorvel/v1/file-key"
private const val VAULT_KEY_LABEL = "qorvel/v1/vk-chain"

/** Size of a key wrapped under another: nonce, then the encrypted key and its tag. */
internal const val WRAPPED_KEY_BYTES = NONCE_BYTES + KEY_BYTES + TAG_BYTES

/** Encrypts [previous], the vault key of the epoch before [epoch], under [vaultKey], that of [epoch]. */
internal fun wrapVaultKey(
    previous: SecretBytes,
    vaultKey: SecretBytes,
    vault: Identifier,
    epoch: Long,
    nonce: ByteArray = randomBytes(NONCE_BYTES),
): ByteArray {
    require(previous.size == KEY_BYTES) { "a vault key holds $KEY_BYTES bytes, not ${previous.size}" }
    return nonce + previous.read { aeadSeal(vaultKey, nonce, vaultKeyData(vault, epoch), it) }
}

/** The vault key of the epoch before [epoch], which the caller closes. */
internal fun unwrapVaultKey(wrapped: ByteArray, vaultKey: SecretBytes, vault: Identifier, epoch: Long): SecretBytes =
    unwrap(wrapped, vaultKey, vaultKeyData(vault, epoch))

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
internal fun unwrapFileKey(wrapped: ByteArray, vaultKey: SecretBytes, place: AttachmentPlace, epoch: Long): SecretBytes =
    unwrap(wrapped, vaultKey, fileKeyData(place, epoch))

private fun unwrap(wrapped: ByteArray, vaultKey: SecretBytes, associatedData: ByteArray): SecretBytes {
    if (wrapped.size != WRAPPED_KEY_BYTES) throw RefusedBytesException(Check.LENGTH)
    val sealedKey = wrapped.copyOfRange(NONCE_BYTES, WRAPPED_KEY_BYTES)
    return SecretBytes(aeadOpen(vaultKey, wrapped.copyOf(NONCE_BYTES), associatedData, sealedKey))
}

private fun vaultKeyData(vault: Identifier, epoch: Long): ByteArray =
    VAULT_KEY_LABEL.encodeToByteArray() + vault.toByteArray() + u32(epoch) + u32(epoch - 1)

private fun fileKeyData(place: AttachmentPlace, epoch: Long): ByteArray =
    FILE_KEY_LABEL.encodeToByteArray() + place.vault.toByteArray() + u32(epoch) + place.identifier.toByteArray()
