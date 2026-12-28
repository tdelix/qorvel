package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.AttachmentKind
import io.github.zimbrel.qorvel.core.crypto.AttachmentPlace
import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.KEY_BYTES
import io.github.zimbrel.qorvel.core.crypto.Keyring
import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException
import io.github.zimbrel.qorvel.core.crypto.SecretBytes
import io.github.zimbrel.qorvel.core.crypto.asBytes
import io.github.zimbrel.qorvel.core.crypto.randomBytes
import io.github.zimbrel.qorvel.core.crypto.sealAttachment
import io.github.zimbrel.qorvel.core.crypto.toJson
import io.github.zimbrel.qorvel.core.crypto.unwrapFileKey
import io.github.zimbrel.qorvel.core.crypto.wrapFileKey
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.overlay.Attachment
import io.github.zimbrel.qorvel.core.overlay.AuthorClockGuard
import io.github.zimbrel.qorvel.core.overlay.AuthoredStamp
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayRows
import io.github.zimbrel.qorvel.core.overlay.OverlaySecrets
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.SourceIndexContent
import io.github.zimbrel.qorvel.core.overlay.stampAsAuthor
import io.github.zimbrel.qorvel.core.overlay.toField
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.vault.HouseholdVault
import io.github.zimbrel.qorvel.core.vault.OpenedVault
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.Buffer
import kotlinx.io.readByteArray
import kotlinx.serialization.json.JsonPrimitive
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock

/** What became of a list to publish. */
enum class IndexOutcome {
    /** The storage has it, and the record that cites it waits to be told. */
    PUBLISHED,

    /** The last one published, by this device or another, is the same; or this device has the list it had when it last looked. */
    UNCHANGED,

    /** The source is gone, was never imported, or its channels are to be classified again. */
    NOT_READY,

    /** There is no vault, or this device cannot open it. */
    NO_VAULT,

    /** The clock of the device is wrong. */
    CLOCK_REFUSED,

    /** The devices or the key of the vault changed, or one of them is to be removed: it would leave under a key that is given up. */
    KEYRING_CHANGES,
}

/**
 * Publishes the channels of a source as this device read and classified them, for the devices of the household that do not ask its provider: an encrypted
 * attachment, then the record that cites it. Neither its addresses nor what opens it are in there, nor the logos, which may carry the account.
 *
 * It asks nothing of the provider, and nothing starts it but its caller: whoever refreshed a source, or a guide of it, calls [publish] once its channels are
 * classified, in the coroutine of that refresh; even one that found the list unchanged, as the storage may have failed since.
 *
 * Two devices may not classify a list alike, one of them having no guide yet: each publishes when its own list changes, or they would take turns for ever.
 *
 * One instance per database. Nothing here tells that the [storage] is another one, which lacks what was published: whoever calls does.
 *
 * @param ioContext where the list is read, compressed and encrypted, which nobody waits for: behind the screen.
 */
class SourceIndexPublisher(
    private val database: QorvelDatabase,
    private val household: HouseholdVault,
    private val storage: AttachmentStorage,
    secrets: SecretVault,
    private val clock: HybridLogicalClock,
    private val guard: AuthorClockGuard,
    private val wall: Clock,
    private val settings: DeviceSettingStore,
    private val ioContext: CoroutineContext,
) {
    private val rows = OverlayRows(database)
    private val overlaySecrets = OverlaySecrets(database, secrets, ioContext)
    private val removals = PendingRemovals(database, wall, ioContext)
    private val alone = Mutex()

    /**
     * Publishes the list of [sourceId] if it is not the one last published, one list at a time. When the storage fails, so does this call: nothing is
     * written then, and the next refresh publishes. When [mayLack], the storage may be one that this device told nothing of this source yet: it is asked whether it
     * has what was published, by this device or another.
     */
    suspend fun publish(sourceId: String, mayLack: Boolean = false): IndexOutcome = alone.withLock {
        household.open()?.use { publish(sourceId, it, mayLack) } ?: IndexOutcome.NO_VAULT
    }

    private suspend fun publish(sourceId: String, vault: OpenedVault, mayLack: Boolean): IndexOutcome {
        val index = withContext(ioContext) { SourceIndex.read(database, sourceId) } ?: return IndexOutcome.NOT_READY
        val record = SharedRecord.SourceIndex(sourceId).encode()
        val published = publishedIn(record)
        val isSame = published != null && (published.digest == index.digest || withContext(ioContext) { settings.get(SEEN + sourceId) } == index.digest)
        // Nothing of it is read: that it is there is enough.
        if (isSame && vault.keyring.opens(published.attachment) && (!mayLack || storage.read(published.attachment.id, Buffer(), most = 0))) {
            withContext(ioContext) { database.transaction { if (isThere(sourceId)) settings.put(SEEN + sourceId, index.digest) } }
            return IndexOutcome.UNCHANGED
        }
        // Before anything is sent: it would be for nothing.
        val now = (clock.stampAsAuthor(guard) as? AuthoredStamp.Stamped)?.hlc ?: return IndexOutcome.CLOCK_REFUSED
        val sealed = withContext(ioContext) { seal(index, vault.keyring) }
        if (!isInForce(vault)) return IndexOutcome.KEYRING_CHANGES
        // First of all: no device is to be told of an attachment that is not there.
        storage.put(sealed.attachment.id, sealed.bytes)
        val content = SourceIndexContent(sealed.attachment, index.digest, wall.now().toEpochMilliseconds(), vault.author.toString())
        val writes = overlaySecrets.seal(content.fields().map { (field, value) -> OverlayField(record, field, value, now) })
        return withContext(ioContext) {
            database.transactionWithResult {
                // Deleted while the storage answered.
                if (!isThere(sourceId)) return@transactionWithResult IndexOutcome.NOT_READY
                rows.keepFields(writes, isOwn = true)
                settings.put(SEEN + sourceId, index.digest)
                IndexOutcome.PUBLISHED
            }
        }
    }

    /** Asked right before anything leaves, as of what the journal sends: whoever lost its place, or is to, knows the key of [vault] it would leave under. */
    private suspend fun isInForce(vault: OpenedVault): Boolean =
        storage.keyring().contentEquals(vault.keyring.bytes) && household.holds(vault.keyring) && removals.leaving(vault).isEmpty()

    private fun isThere(sourceId: String) = database.sourceQueries.selectById(sourceId).executeAsOneOrNull() != null

    private suspend fun publishedIn(record: String): SourceIndexContent? {
        val fields = withContext(ioContext) { database.overlayFieldQueries.selectByRecord(record).executeAsList() }.map { it.toField() }
        return SourceIndexContent.of(overlaySecrets.open(fields.associateBy { it.field }))
    }

    private class Sealed(val attachment: Attachment, val bytes: ByteArray)

    private fun seal(index: SourceIndex, keyring: Keyring): Sealed {
        val identifier = Identifier(randomBytes(Identifier.SIZE))
        val place = AttachmentPlace(keyring.vault, identifier)
        val sealed = Buffer()
        return SecretBytes(randomBytes(KEY_BYTES)).use { fileKey ->
            val facts = sealAttachment(index.content, sealed, AttachmentKind.CHANNEL_INDEX, place, fileKey)
            val key = wrapFileKey(fileKey, keyring.vaultKey, place, keyring.epoch)
            Sealed(
                Attachment(identifier.toString(), key.toJson().content, facts.sha256.toJson().content, facts.size.toLong(), checkNotNull(facts.rawSize)),
                sealed.readByteArray(),
            )
        }
    }

    /**
     * Whether the key in force opens [attachment]. It does not once a device was revoked: the list is then published again under a key which that device
     * never had, and which those that joined since can use.
     */
    private fun Keyring.opens(attachment: Attachment): Boolean {
        val identifier = Identifier.parse(attachment.id) ?: return false
        val wrapped = JsonPrimitive(attachment.key).asBytes() ?: return false
        return try {
            unwrapFileKey(wrapped, vaultKey, AttachmentPlace(vault, identifier), epoch).close()
            true
        } catch (_: RefusedBytesException) {
            false
        }
    }

    internal companion object {
        /** The digest of the list of a source when it was last published or found so. */
        const val SEEN = "index_seen:"
    }
}
