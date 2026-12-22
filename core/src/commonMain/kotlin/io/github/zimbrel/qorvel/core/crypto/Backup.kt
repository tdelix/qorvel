package io.github.zimbrel.qorvel.core.crypto

import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException.Check
import kotlinx.io.Buffer
import kotlinx.io.Sink
import kotlinx.io.Source
import kotlinx.io.readByteArray
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private val START = "QORVEL".encodeToByteArray() + 1
private val VAULT_AT = START.size
private val EPOCH_AT = VAULT_AT + Identifier.SIZE
private val ATTACHMENT_AT = EPOCH_AT + Int.SIZE_BYTES
private val ENVELOPE_AT = ATTACHMENT_AT + Identifier.SIZE
private val HEAD_BYTES = ENVELOPE_AT + ENVELOPE_BYTES
private const val LABEL = "qorvel/v1/backup"

/** What a backup holds at most, once decompressed: a TV has to read it whole. */
internal const val MOST_BACKUP_BYTES = 32L * 1024 * 1024

/** A backup, read and proved to come from [author], an active device of the vault. [state] is a list of records, with their credentials in clear. */
internal class Backup(val author: Identifier, val covered: Map<Identifier, SeenCounters>, val state: JsonArray, val keyring: Keyring) : AutoCloseable {
    override fun close() = keyring.close()

    override fun toString(): String = "Backup(hidden)"
}

/**
 * Writes to [to] a backup of [state] that the 24 words alone open, signed by [author] with [authorKey]. [keyring], the one in force, goes with it.
 * [covered] is what [author] had seen of the journal of each device. Refused when no reader would take it for its size: what [to] received by then is
 * worth nothing.
 */
internal fun sealBackup(
    to: Sink,
    keyring: Keyring,
    author: Identifier,
    authorKey: SecretBytes,
    covered: Map<Identifier, SeenCounters>,
    state: JsonArray,
) {
    val attachment = Identifier(randomBytes(Identifier.SIZE))
    val place = START + keyring.vault.toByteArray() + u32(keyring.epoch) + attachment.toByteArray()
    val body = buildJsonObject {
        put("author", author.toString())
        put("covered", JsonObject(covered.entries.associate { (device, seen) -> device.toString() to seen.toJson() }))
        put("keyring", keyring.bytes.toJson())
        put("state", state)
    }.toString().encodeToByteArray()
    if (body.size + SIGNATURE_BYTES > MOST_BACKUP_BYTES) throw RefusedBytesException(Check.TOO_LARGE)
    val content = Buffer().apply {
        write(ed25519Sign(authorKey, signed(place, body)))
        write(body)
    }
    SecretBytes(randomBytes(KEY_BYTES)).use { fileKey ->
        to.write(place)
        to.write(sealEnvelope(fileKey, keyring.body.recovery.sealingKey, EnvelopePurpose.backupKeyToRecovery(keyring.vault, keyring.epoch)))
        sealAttachment(content, to, AttachmentKind.SNAPSHOT, AttachmentPlace(keyring.vault, attachment), fileKey)
    }
}

/**
 * Reads the backup [file] with the 24 [words]. On a device that has the vault, [held] is its keyring in force: the author is to be active there. On one
 * that has none, null, only the keyring of the file tells who the author is. Nothing comes out before every check passed. The caller closes it.
 */
internal fun openBackup(file: Source, words: RecoveryKeys, held: Keyring?): Backup {
    if (!file.request(START.size.toLong())) throw RefusedBytesException(Check.LENGTH)
    if (!file.peek().readByteArray(START.size).contentEquals(START)) throw RefusedBytesException(Check.VERSION)
    if (!file.request(HEAD_BYTES.toLong())) throw RefusedBytesException(Check.LENGTH)
    val head = file.readByteArray(HEAD_BYTES)
    val vault = Identifier(head.copyOfRange(VAULT_AT, EPOCH_AT))
    if (held != null && held.vault != vault) throw RefusedBytesException(Check.VAULT)
    val epoch = readU32(head, EPOCH_AT)
    if (epoch == 0L) throw RefusedBytesException(Check.CONTENT)
    val attachment = AttachmentPlace(vault, Identifier(head.copyOfRange(ATTACHMENT_AT, ENVELOPE_AT)))

    val content = Buffer()
    val envelope = head.copyOfRange(ENVELOPE_AT, HEAD_BYTES)
    val fileKey = words.sealingPair().use { openEnvelope(envelope, it.privateKey, EnvelopePurpose.backupKeyToRecovery(vault, epoch)) }
    fileKey.use { openUncitedAttachment(file, content, attachment, it, MOST_BACKUP_BYTES) }
    if (content.size < SIGNATURE_BYTES) throw RefusedBytesException(Check.CONTENT)
    val signature = content.readByteArray(SIGNATURE_BYTES)
    val body = content.readByteArray()

    val said = signedJson(body) ?: throw RefusedBytesException(Check.CONTENT)
    val author = said["author"].asDevice() ?: throw RefusedBytesException(Check.CONTENT)
    val covered = (said["covered"] as? JsonObject)?.toCovered() ?: throw RefusedBytesException(Check.CONTENT)
    val state = said["state"] as? JsonArray ?: throw RefusedBytesException(Check.CONTENT)
    val keyring = Keyring.openFromBackup(said["keyring"].asBytes() ?: throw RefusedBytesException(Check.CONTENT), vault, words)
    try {
        if (keyring.epoch != epoch) throw RefusedBytesException(Check.EPOCH)
        val authorKey = (held ?: keyring).signingKeyOf(author) ?: throw RefusedBytesException(Check.AUTHOR)
        if (!ed25519Verify(authorKey, signed(head.copyOf(ENVELOPE_AT), body), signature)) throw RefusedBytesException(Check.SIGNATURE)
        return Backup(author, covered, state, keyring)
    } catch (e: Throwable) {
        keyring.close()
        throw e
    }
}

/** [place] is all that comes before the envelope. */
private fun signed(place: ByteArray, body: ByteArray): ByteArray = LABEL.encodeToByteArray() + place.copyOfRange(VAULT_AT, ENVELOPE_AT) + body

private fun JsonElement?.asDevice(): Identifier? = asIdentifier()?.takeIf { it != Identifier.RECOVERY }

private fun JsonObject.toCovered(): Map<Identifier, SeenCounters>? = entries.associate { (device, seen) ->
    val identifier = Identifier.parse(device)?.takeIf { it != Identifier.RECOVERY } ?: return null
    identifier to ((seen as? JsonObject)?.toCounters() ?: return null)
}
