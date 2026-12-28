package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.AttachmentFacts
import io.github.zimbrel.qorvel.core.crypto.AttachmentPlace
import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.Keyring
import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException
import io.github.zimbrel.qorvel.core.crypto.SecretBytes
import io.github.zimbrel.qorvel.core.crypto.asBytes
import io.github.zimbrel.qorvel.core.crypto.openAttachment
import io.github.zimbrel.qorvel.core.crypto.sealedSizeOf
import io.github.zimbrel.qorvel.core.crypto.unwrapFileKey
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.overlay.Attachment
import io.github.zimbrel.qorvel.core.overlay.OverlaySecrets
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.toField
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.sources.m3u.ListFiles
import io.github.zimbrel.qorvel.core.sources.m3u.M3uException
import io.github.zimbrel.qorvel.core.vault.HouseholdVault
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.serialization.json.JsonPrimitive
import kotlin.coroutines.CoroutineContext

/**
 * The lists that another device of the household left in the storage as encrypted files, each cited by the record of its source. One is taken whole, then opened: a
 * file that was cut, changed or put in the place of another is refused, and nothing of it is read as a list. No failure tells anything of its content.
 */
class DepositedLists(
    private val database: QorvelDatabase,
    private val household: HouseholdVault,
    private val storage: AttachmentStorage,
    secrets: SecretVault,
    private val ioContext: CoroutineContext,
) : ListFiles {
    private val overlaySecrets = OverlaySecrets(database, secrets, ioContext)

    override suspend fun write(sourceId: String, attachment: String, sealed: Path, clear: Path, room: Long) {
        val cited = citedBy(sourceId)?.takeIf { it.id == attachment } ?: throw M3uException.FileDamaged()
        // What the storage has to send is known before anything is asked of it.
        val sealedSize = sealedSizeOf(cited.size) ?: throw M3uException.ListTooLarge()
        if (sealedSize + cited.size > room) throw M3uException.NoSpace()
        val identifier = Identifier.parse(cited.id) ?: throw M3uException.FileDamaged()
        fetch(cited.id, sealed, sealedSize)
        val isOpened = household.open()?.use { vault ->
            withContext(ioContext) { open(cited, AttachmentPlace(vault.keyring.vault, identifier), vault.keyring, sealed, clear) }
        } ?: throw M3uException.FileUnavailable()
        if (!isOpened) throw M3uException.FileDamaged()
    }

    private suspend fun citedBy(sourceId: String): Attachment? {
        val record = SharedRecord.SourceFile(sourceId).encode()
        val fields = withContext(ioContext) { database.overlayFieldQueries.selectByRecord(record).executeAsList() }.map { it.toField() }
        return Attachment.of(overlaySecrets.open(fields.associateBy { it.field }))
    }

    private suspend fun fetch(id: String, sealed: Path, most: Long) {
        val isThere = try {
            withContext(ioContext) { SystemFileSystem.sink(sealed).buffered().use { storage.read(id, it, most) } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: NetException.Behind) {
            // It is no failure of the storage: the file is asked for again once the app is back.
            throw e
        } catch (_: Exception) {
            // Whatever the storage says: it may do better later, and its words are not to be shown.
            currentCoroutineContext().ensureActive()
            false
        }
        if (!isThere) throw M3uException.FileUnavailable()
    }

    /** False when the file is not the one that [cited] tells of. */
    private fun open(cited: Attachment, place: AttachmentPlace, keyring: Keyring, sealed: Path, clear: Path): Boolean {
        val wrapped = JsonPrimitive(cited.key).asBytes() ?: return false
        val sha256 = JsonPrimitive(cited.sha256).asBytes() ?: return false
        val key = keyring.fileKeyIn(wrapped, place) ?: return false
        return try {
            key.use {
                SystemFileSystem.source(sealed).buffered().use { from ->
                    SystemFileSystem.sink(clear).buffered().use { to -> openAttachment(from, to, place, it, AttachmentFacts(sha256, cited.size.toInt(), rawSize = null)) }
                }
            }
            true
        } catch (_: RefusedBytesException) {
            false
        }
    }

    /** The key may have been wrapped just before the one of the vault changed: nobody wraps it again. */
    private fun Keyring.fileKeyIn(wrapped: ByteArray, place: AttachmentPlace): SecretBytes? {
        for (former in epoch downTo 1) {
            try {
                vaultKeyOf(former)?.use { return unwrapFileKey(wrapped, it, place, former) }
            } catch (_: RefusedBytesException) {
                // Not of that one.
            }
        }
        return null
    }
}
