package io.github.zimbrel.qorvel.tv.update

import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.update.UpdateOffer
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.coroutines.CoroutineContext

/**
 * Downloads the APK of an [UpdateOffer] into [dir] (inside the app's cache: no storage permission),
 * then checks its size, its SHA-256 against the manifest and the asset digest, and that the archive is
 * this app, at the offered version, signed by the installed app's certificate.
 *
 * The file is written as `partial-<versionCode>.apk`, renamed `qorvel-<versionCode>.apk` only once
 * verified; any refusal, failure or cancellation deletes it. Never throws but a cancellation.
 *
 * One instance per [dir]: downloads run one after the other, so that no other one writes the file between
 * its check and its rename. Each download empties the folder, the verified APK of the one before included.
 *
 * @param ioContext where the folder and the archive are read; the download itself runs on the [NetClient]'s.
 * @param freeSpace usable bytes of the folder it is given.
 */
class UpdateDownloader(
    private val net: NetClient,
    private val dir: File,
    private val inspector: ApkInspector,
    private val ioContext: CoroutineContext,
    private val freeSpace: (File) -> Long = { it.usableSpace },
) : UpdateFiles {
    private val oneAtATime = Mutex()

    override suspend fun download(offer: UpdateOffer): UpdateDownload {
        if (!isValid(offer)) return refused(DownloadRefusal.INVALID_OFFER)
        return oneAtATime.withLock { downloadAlone(offer) }
    }

    override suspend fun clear(): Unit = oneAtATime.withLock { withContext(ioContext) { clearFolder() } }

    private suspend fun downloadAlone(offer: UpdateOffer): UpdateDownload {
        val partial = File(dir, "partial-${offer.versionCode}.apk")
        val target = File(dir, "qorvel-${offer.versionCode}.apk")
        var verified = false
        try {
            // Cleared before measuring: an older APK must not make room look short.
            val free = withContext(ioContext) {
                clearFolder()
                freeSpace(dir)
            }
            if (free < offer.size + SPACE_MARGIN) return refused(DownloadRefusal.NO_SPACE)
            fetch(offer, partial)?.let { return refused(it) }
            withContext(ioContext) { checkArchive(partial, offer) }?.let { return refused(it) }
            // A rename within one folder only fails on a storage fault.
            if (!withContext(ioContext) { partial.renameTo(target) }) return refused(DownloadRefusal.NO_SPACE)
            verified = true
            return UpdateDownload.Verified(target, offer)
        } finally {
            if (!verified) {
                withContext(NonCancellable) {
                    withContext(ioContext) {
                        partial.delete()
                        // A cancellation during the rename leaves the file under its final name.
                        target.delete()
                    }
                }
            }
        }
    }

    // Removes what an earlier download left: a partial file of a killed process, an older verified APK.
    private fun clearFolder() {
        dir.mkdirs()
        dir.listFiles()?.forEach { it.delete() }
    }

    // Size, then digests, while writing: a body past the announced size is never written beyond it.
    private suspend fun fetch(offer: UpdateOffer, partial: File): DownloadRefusal? {
        val written = try {
            net.get(offer.apkUrl, allowCrossHostRedirects = true) { body -> copy(body, partial, offer.size) }
        } catch (_: NetException) {
            return DownloadRefusal.NETWORK
        } catch (_: IOException) {
            // Thrown by the file, not the body (NetClient translates those): the cache is full or read-only.
            return DownloadRefusal.NO_SPACE
        }
        val digest = written ?: return DownloadRefusal.SIZE_MISMATCH
        val expected = listOfNotNull(offer.sha256, assetSha256(offer.assetDigest))
        return if (expected.all { it.equals(digest, ignoreCase = true) }) null else DownloadRefusal.DIGEST_MISMATCH
    }

    // The hexadecimal SHA-256 of a body of exactly [size] bytes, or null for any other length.
    private suspend fun copy(body: ByteReadChannel, file: File, size: Long): String? {
        val sha256 = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_BYTES)
        var total = 0L
        file.outputStream().use { out ->
            while (true) {
                val read = body.readAvailable(buffer)
                if (read < 0) break
                if (total + read > size) return null
                out.write(buffer, 0, read)
                sha256.update(buffer, 0, read)
                total += read
            }
        }
        return if (total == size) sha256.digest().toHex() else null
    }

    // The certificate first: it is what protects from a malicious release, the digests only from transport.
    private fun checkArchive(file: File, offer: UpdateOffer): DownloadRefusal? {
        val archive = inspector.archive(file) ?: return DownloadRefusal.UNREADABLE_ARCHIVE
        val installed = inspector.installed()
        val archiveCertificate = archive.certificateSha256
        val installedCertificate = installed?.certificateSha256
        return when {
            archiveCertificate == null || installedCertificate == null -> DownloadRefusal.UNREADABLE_CERTIFICATE
            archiveCertificate != installedCertificate -> DownloadRefusal.OTHER_CERTIFICATE
            archive.packageName != installed.packageName -> DownloadRefusal.OTHER_PACKAGE
            archive.versionCode != offer.versionCode.toLong() -> DownloadRefusal.OTHER_VERSION
            else -> null
        }
    }

    private fun refused(reason: DownloadRefusal) = UpdateDownload.Refused(reason)

    private companion object {
        const val SHA256_PREFIX = "sha256:"
        const val BUFFER_BYTES = 64 * 1024

        /** Three times the 80 MB an APK may weigh per ABI: a bound against a bogus manifest. */
        const val MAX_APK_BYTES = 256L * 1024 * 1024

        /** Room left for the system once the APK is written. */
        const val SPACE_MARGIN = 16L * 1024 * 1024

        val SHA256_HEX = Regex("[0-9a-f]{64}")
        val ASSET_SHA256_HEX = Regex("[0-9a-fA-F]{64}")

        // The manifest's SHA-256 is lowercase hexadecimal (ManifestApk); an asset digest of another
        // algorithm is only a cross-check GitHub may change: ignored.
        fun isValid(offer: UpdateOffer): Boolean =
            offer.size in 1..MAX_APK_BYTES &&
                SHA256_HEX.matches(offer.sha256) &&
                assetSha256(offer.assetDigest).let { it == null || ASSET_SHA256_HEX.matches(it) }

        /** The hexadecimal part of a `sha256:<hex>` asset digest; null for no digest or another algorithm. */
        fun assetSha256(digest: String?): String? = digest?.takeIf { it.startsWith(SHA256_PREFIX) }?.removePrefix(SHA256_PREFIX)

        fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
    }
}
