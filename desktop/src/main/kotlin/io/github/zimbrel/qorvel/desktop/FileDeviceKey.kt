package io.github.zimbrel.qorvel.desktop

import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.DataKeys
import io.github.zimbrel.qorvel.core.secret.DeviceKey
import io.github.zimbrel.qorvel.core.secret.VaultCipher
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermission
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import javax.crypto.spec.SecretKeySpec

/**
 * The key of the PC that encrypts the vault's data key, in a file that only its user can read (`0600`): what [KeyringDeviceKey] keeps to
 * where the system has no key store. Blocking, as the store of the other devices is.
 *
 * A file that cannot be read, or is not a key, is an error and not "no key": creating another one would lock what the first one sealed.
 */
class FileDeviceKey(private val file: Path) : DeviceKey {

    override fun existing(): VaultCipher? = read()?.let(::cipherOf)

    override fun create(): VaultCipher = cipherOf(draw())

    /** The key itself, or null when there is no file. */
    internal fun read(): ByteArray? {
        if (!Files.exists(file)) return null
        val key = Files.readAllBytes(file)
        if (key.size != DataKeys.KEY_SIZE) throw IOException("the key file is not a key")
        keepPrivate(file)
        return key
    }

    /** A new key, in place of the file's. */
    internal fun draw(): ByteArray = ByteArray(DataKeys.KEY_SIZE).also {
        SecureRandom().nextBytes(it)
        writeWhole(file, it)
    }

    internal fun delete() = Files.delete(file)

    internal companion object {
        val PRIVATE: Set<PosixFilePermission> = PosixFilePermissions.fromString("rw-------")

        fun cipherOf(key: ByteArray): VaultCipher = AesGcmCipher(SecretKeySpec(key, "AES"))

        /** Written whole beside [file], on the disk, then moved over it: never half there, and never readable by others on its way. */
        fun writeWhole(file: Path, content: ByteArray) {
            Files.createDirectories(file.parent)
            val temporary = Files.createTempFile(file.parent, "key", ".tmp")
            try {
                keepPrivate(temporary)
                FileChannel.open(temporary, StandardOpenOption.WRITE).use { channel ->
                    val left = ByteBuffer.wrap(content)
                    while (left.hasRemaining()) channel.write(left)
                    channel.force(true)
                }
                try {
                    Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING)
                }
            } finally {
                Files.deleteIfExists(temporary)
            }
            keepPrivate(file)
        }

        /** `0600` where the system has permissions as files; elsewhere (Windows) the folder of the user's own profile does the same. */
        private fun keepPrivate(path: Path) {
            val view = Files.getFileAttributeView(path, java.nio.file.attribute.PosixFileAttributeView::class.java)
            if (view != null) {
                view.setPermissions(PRIVATE)
            } else {
                val io = path.toFile()
                io.setReadable(false, false)
                io.setWritable(false, false)
                io.setReadable(true, true)
                io.setWritable(true, true)
            }
        }
    }
}
