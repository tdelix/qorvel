package io.github.zimbrel.qorvel.core.crypto

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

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

/** Writes what [author] signs and [sealSigned] encrypts. */
internal fun entryBody(author: Identifier, counter: Long, records: JsonArray): ByteArray {
    require(author != Identifier.RECOVERY) { "this identifier is not that of a device" }
    require(counter in 1..MAX_INTEGER) { "no entry has the number $counter" }
    return buildJsonObject {
        put("author", author.toString())
        put("counter", counter)
        put("records", records)
    }.toString().encodeToByteArray()
}

/** Where the entry [identifier] stands. */
internal fun entryPlace(vault: Identifier, identifier: Identifier, epoch: Long) = SignedPlace(LABEL, vault, identifier, epoch)

/** As [openSigned]. */
internal fun openEntry(entry: ByteArray, vault: Identifier, vaultKey: SecretBytes, publicKeyOf: (Identifier) -> ByteArray?): JournalEntry {
    val signed = openSigned(entry, LABEL, vault, vaultKey, publicKeyOf) { _, said ->
        val counter = said["counter"].asInteger()?.takeIf { it > 0 }
        val records = said["records"] as? JsonArray
        if (counter == null || records == null) null else counter to records
    }
    val (counter, records) = signed.content
    return JournalEntry(signed.place.identifier, signed.place.epoch, signed.author, counter, records, signed.body)
}
