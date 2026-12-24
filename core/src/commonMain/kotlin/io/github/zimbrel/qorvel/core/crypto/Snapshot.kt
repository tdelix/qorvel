package io.github.zimbrel.qorvel.core.crypto

import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException.Check
import kotlinx.io.Buffer
import kotlinx.io.readByteArray
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val LABEL = "qorvel/v1/snapshot"
private const val HASH_BYTES = 32

/** The longest header a storage takes. */
private const val MOST_HEADER_BYTES = 65_536

/** What a snapshot or a backup holds at most, once decompressed: a TV has to read it whole. */
internal const val MOST_STATE_BYTES = 32L * 1024 * 1024

/** How something signed cites an attachment: [wrappedKey] is its key, wrapped for the epoch of what cites it. */
internal class AttachmentReference(val identifier: Identifier, val wrappedKey: ByteArray, val facts: AttachmentFacts)

/** The header of a snapshot, read and proved to come from [author]: [covered] is what it had seen of the journal of each device. */
internal class SnapshotHeader(val epoch: Long, val author: Identifier, val covered: Map<Identifier, SeenCounters>, val attachment: AttachmentReference) {
    override fun toString(): String = "SnapshotHeader(${attachment.identifier})"
}

/** A snapshot to publish: [content] is its attachment, to be stored as [identifier] first. */
internal class SealedSnapshot(val identifier: Identifier, val content: ByteArray, val header: ByteArray)

/** Where the header of the snapshot whose attachment is [attachment] stands. */
internal fun snapshotPlace(vault: Identifier, attachment: Identifier, epoch: Long) = SignedPlace(LABEL, vault, attachment, epoch)

/** Writes what [author] signs and [sealSigned] encrypts. */
internal fun snapshotBody(author: Identifier, covered: Map<Identifier, SeenCounters>, attachment: AttachmentReference): ByteArray {
    require(author != Identifier.RECOVERY) { "this identifier is not that of a device" }
    return buildJsonObject {
        put("author", author.toString())
        put("covered", covered.toJson())
        put("attachment", attachment.toJson())
    }.toString().encodeToByteArray()
}

/** Makes a snapshot of [state], a list of records with their credentials in clear. Refused when no reader would take it for its size. */
internal fun sealSnapshot(
    keyring: Keyring,
    author: Identifier,
    authorKey: SecretBytes,
    covered: Map<Identifier, SeenCounters>,
    state: JsonArray,
): SealedSnapshot {
    val content = state.toString().encodeToByteArray()
    if (content.size > MOST_STATE_BYTES) throw RefusedBytesException(Check.TOO_LARGE)
    val identifier = Identifier(randomBytes(Identifier.SIZE))
    val place = AttachmentPlace(keyring.vault, identifier)
    return SecretBytes(randomBytes(KEY_BYTES)).use { fileKey ->
        val sealed = Buffer()
        val facts = sealAttachment(Buffer().apply { write(content) }, sealed, AttachmentKind.SNAPSHOT, place, fileKey)
        val reference = AttachmentReference(identifier, wrapFileKey(fileKey, keyring.vaultKey, place, keyring.epoch), facts)
        val header = sealSigned(snapshotBody(author, covered, reference), snapshotPlace(keyring.vault, identifier, keyring.epoch), keyring.vaultKey, authorKey)
        if (header.size > MOST_HEADER_BYTES) throw RefusedBytesException(Check.TOO_LARGE)
        SealedSnapshot(identifier, sealed.readByteArray(), header)
    }
}

/** As [openSigned]. A header that cites another attachment than the one it is sealed for is refused. */
internal fun openSnapshotHeader(header: ByteArray, vault: Identifier, vaultKey: SecretBytes, publicKeyOf: (Identifier) -> ByteArray?): SnapshotHeader {
    val signed = openSigned(header, LABEL, vault, vaultKey, publicKeyOf) { place, said ->
        val covered = (said["covered"] as? JsonObject)?.toCovered()
        // A state is compressed: how long it is has to be told.
        val attachment = said["attachment"].toReference()?.takeIf { it.identifier == place.identifier && it.facts.rawSize != null }
        if (covered == null || attachment == null) null else covered to attachment
    }
    val (covered, attachment) = signed.content
    return SnapshotHeader(signed.place.epoch, signed.author, covered, attachment)
}

/** The state in [content], the attachment that [header] cites. [vaultKey] is the key of the epoch of [header]. Nothing comes out before every check passed. */
internal fun openSnapshotState(content: ByteArray, header: SnapshotHeader, vault: Identifier, vaultKey: SecretBytes): JsonArray {
    val attachment = header.attachment
    if (checkNotNull(attachment.facts.rawSize) > MOST_STATE_BYTES) throw RefusedBytesException(Check.TOO_LARGE)
    val place = AttachmentPlace(vault, attachment.identifier)
    val state = Buffer()
    unwrapFileKey(attachment.wrappedKey, vaultKey, place, header.epoch).use { openAttachment(Buffer().apply { write(content) }, state, place, it, attachment.facts) }
    return signedElement(state.readByteArray()) as? JsonArray ?: throw RefusedBytesException(Check.CONTENT)
}

private fun AttachmentReference.toJson(): JsonObject = buildJsonObject {
    put("id", identifier.toString())
    put("key", wrappedKey.toJson())
    put("sha256", facts.sha256.toJson())
    put("size", facts.size)
    facts.rawSize?.let { put("rawSize", it) }
}

private fun JsonElement?.toReference(): AttachmentReference? {
    if (this !is JsonObject) return null
    val rawSize = this["rawSize"]
    val facts = AttachmentFacts(
        sha256 = this["sha256"].asBytes(HASH_BYTES) ?: return null,
        size = this["size"].asInteger()?.takeIf { it <= Int.MAX_VALUE }?.toInt() ?: return null,
        rawSize = if (rawSize == null) null else rawSize.asInteger() ?: return null,
    )
    return AttachmentReference(this["id"].asIdentifier() ?: return null, this["key"].asBytes(WRAPPED_KEY_BYTES) ?: return null, facts)
}
