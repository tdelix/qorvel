package io.github.zimbrel.qorvel.core.crypto

import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException.Check
import kotlinx.serialization.json.JsonObject

private const val VERSION: Byte = 1
private const val EPOCH_AT = 1
private const val IDENTIFIER_AT = EPOCH_AT + Int.SIZE_BYTES
private const val NONCE_AT = IDENTIFIER_AT + Identifier.SIZE
private const val SEALED_AT = NONCE_AT + NONCE_BYTES

/** Where something signed by a device of the vault stands. Its author and its storage bind it there: it is read nowhere else. */
internal class SignedPlace(label: String, vault: Identifier, val identifier: Identifier, val epoch: Long) {
    val associatedData: ByteArray = label.encodeToByteArray() + vault.toByteArray() + identifier.toByteArray() + u32(epoch)
}

/** Signs [body] with [authorKey], pads it and encrypts it under [vaultKey], the key of the epoch of [place]. */
internal fun sealSigned(
    body: ByteArray,
    place: SignedPlace,
    vaultKey: SecretBytes,
    authorKey: SecretBytes,
    nonce: ByteArray = randomBytes(NONCE_BYTES),
): ByteArray {
    val padded = pad(ed25519Sign(authorKey, place.associatedData + body) + body, PaddingTiers.ENTRY)
    val sealed = aeadSeal(vaultKey, nonce, place.associatedData, padded)
    return byteArrayOf(VERSION) + u32(place.epoch) + place.identifier.toByteArray() + nonce + sealed
}

/** The epoch that [sealed] says it is of, to find its vault key. Nothing vouches for it before [openSigned]. */
internal fun signedEpoch(sealed: ByteArray): Long {
    checkLayout(sealed)
    return readU32(sealed, EPOCH_AT)
}

/** What [author] signed at [place]: its [body], which says [content]. */
internal class Signed<T>(val place: SignedPlace, val author: Identifier, val content: T, val body: ByteArray)

/**
 * Decrypts [sealed] with [vaultKey], reads it with [contentOf], null for what should not be inside, then checks its signature with the public key that
 * [publicKeyOf] gives for its author, null for an unknown one. Nothing of its content comes out before all of it holds.
 */
internal fun <T : Any> openSigned(
    sealed: ByteArray,
    label: String,
    vault: Identifier,
    vaultKey: SecretBytes,
    publicKeyOf: (Identifier) -> ByteArray?,
    contentOf: (SignedPlace, JsonObject) -> T?,
): Signed<T> {
    checkLayout(sealed)
    val place = SignedPlace(label, vault, Identifier(sealed.copyOfRange(IDENTIFIER_AT, NONCE_AT)), readU32(sealed, EPOCH_AT))
    val nonce = sealed.copyOfRange(NONCE_AT, SEALED_AT)
    val signed = unpad(
        aeadOpen(vaultKey, nonce, place.associatedData, sealed.copyOfRange(SEALED_AT, sealed.size)),
        PaddingTiers.ENTRY,
    )
    if (signed.size < SIGNATURE_BYTES) throw RefusedBytesException(Check.CONTENT)
    val signature = signed.copyOf(SIGNATURE_BYTES)
    val body = signed.copyOfRange(SIGNATURE_BYTES, signed.size)

    val said = signedJson(body) ?: throw RefusedBytesException(Check.CONTENT)
    val author = said["author"].asIdentifier() ?: throw RefusedBytesException(Check.CONTENT)
    val content = contentOf(place, said) ?: throw RefusedBytesException(Check.CONTENT)
    val publicKey = publicKeyOf(author) ?: throw RefusedBytesException(Check.AUTHOR)
    if (!ed25519Verify(publicKey, place.associatedData + body, signature)) throw RefusedBytesException(Check.SIGNATURE)
    return Signed(place, author, content, body)
}

private fun checkLayout(sealed: ByteArray) {
    if (sealed.isEmpty()) throw RefusedBytesException(Check.LENGTH)
    if (sealed[0] != VERSION) throw RefusedBytesException(Check.VERSION)
    if (sealed.size - SEALED_AT - TAG_BYTES !in PaddingTiers.ENTRY) throw RefusedBytesException(Check.LENGTH)
}
