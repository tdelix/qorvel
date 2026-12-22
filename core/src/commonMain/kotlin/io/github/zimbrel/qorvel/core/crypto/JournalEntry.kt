package io.github.zimbrel.qorvel.core.crypto

import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException.Check
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val VERSION: Byte = 1
private const val EPOCH_AT = 1
private const val IDENTIFIER_AT = EPOCH_AT + Int.SIZE_BYTES
private const val NONCE_AT = IDENTIFIER_AT + Identifier.SIZE
private const val SEALED_AT = NONCE_AT + NONCE_BYTES
private const val LABEL = "qorvel/v1/rec"

/** An entry of the journal, read and proved to come from [author], who numbers its entries from 1 without a gap. */
internal class JournalEntry(
    val identifier: Identifier,
    val epoch: Long,
    val author: Identifier,
    val counter: Long,
    val records: JsonArray,
    /** The bytes that were signed. They tell an entry sent twice from another one under the same counter. */
    val body: ByteArray,
) {
    override fun toString(): String = "JournalEntry($identifier)"
}

/** Writes what [author] signs and [sealEntry] encrypts. */
internal fun entryBody(author: Identifier, counter: Long, records: JsonArray): ByteArray {
    require(author != Identifier.RECOVERY) { "this identifier is not that of a device" }
    require(counter in 1..MAX_INTEGER) { "no entry has the number $counter" }
    return buildJsonObject {
        put("author", author.toString())
        put("counter", counter)
        put("records", records)
    }.toString().encodeToByteArray()
}

/** Where an entry stands. Its author and its storage bind it there: it is read nowhere else. */
internal class EntryPlace(vault: Identifier, val identifier: Identifier, val epoch: Long) {
    val associatedData: ByteArray = LABEL.encodeToByteArray() + vault.toByteArray() + identifier.toByteArray() + u32(epoch)
}

/** Signs [body] with [authorKey], pads it and encrypts it under [vaultKey], the key of the epoch of [place]. */
internal fun sealEntry(
    body: ByteArray,
    place: EntryPlace,
    vaultKey: SecretBytes,
    authorKey: SecretBytes,
    nonce: ByteArray = randomBytes(NONCE_BYTES),
): ByteArray {
    val padded = pad(ed25519Sign(authorKey, place.associatedData + body) + body, PaddingTiers.ENTRY)
    val sealed = aeadSeal(vaultKey, nonce, place.associatedData, padded)
    return byteArrayOf(VERSION) + u32(place.epoch) + place.identifier.toByteArray() + nonce + sealed
}

/** The epoch that [entry] says it is of, to find its vault key. Nothing vouches for it before [openEntry]. */
internal fun entryEpoch(entry: ByteArray): Long {
    checkLayout(entry)
    return readU32(entry, EPOCH_AT)
}

/**
 * Decrypts [entry] with [vaultKey], then checks its signature with the public key that [publicKeyOf] gives for its author, null for an
 * unknown one. Nothing of its content comes out before both hold.
 */
internal fun openEntry(
    entry: ByteArray,
    vault: Identifier,
    vaultKey: SecretBytes,
    publicKeyOf: (Identifier) -> ByteArray?,
): JournalEntry {
    checkLayout(entry)
    val place = EntryPlace(vault, Identifier(entry.copyOfRange(IDENTIFIER_AT, NONCE_AT)), readU32(entry, EPOCH_AT))
    val nonce = entry.copyOfRange(NONCE_AT, SEALED_AT)
    val signed = unpad(
        aeadOpen(vaultKey, nonce, place.associatedData, entry.copyOfRange(SEALED_AT, entry.size)),
        PaddingTiers.ENTRY,
    )
    if (signed.size < SIGNATURE_BYTES) throw RefusedBytesException(Check.CONTENT)
    val signature = signed.copyOf(SIGNATURE_BYTES)
    val body = signed.copyOfRange(SIGNATURE_BYTES, signed.size)

    val content = signedJson(body) ?: throw RefusedBytesException(Check.CONTENT)
    val author = content["author"].asIdentifier() ?: throw RefusedBytesException(Check.CONTENT)
    val counter = content["counter"].asInteger()?.takeIf { it > 0 } ?: throw RefusedBytesException(Check.CONTENT)
    val records = content["records"] as? JsonArray ?: throw RefusedBytesException(Check.CONTENT)
    val publicKey = publicKeyOf(author) ?: throw RefusedBytesException(Check.AUTHOR)
    if (!ed25519Verify(publicKey, place.associatedData + body, signature)) throw RefusedBytesException(Check.SIGNATURE)
    return JournalEntry(place.identifier, place.epoch, author, counter, records, body)
}

private fun checkLayout(entry: ByteArray) {
    if (entry.isEmpty()) throw RefusedBytesException(Check.LENGTH)
    if (entry[0] != VERSION) throw RefusedBytesException(Check.VERSION)
    if (entry.size - SEALED_AT - TAG_BYTES !in PaddingTiers.ENTRY) throw RefusedBytesException(Check.LENGTH)
}
