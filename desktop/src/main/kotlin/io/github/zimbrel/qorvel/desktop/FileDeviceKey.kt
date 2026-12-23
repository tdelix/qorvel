package io.github.zimbrel.qorvel.desktop

import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.DataKeys
import io.github.zimbrel.qorvel.core.secret.DeviceKey
import io.github.zimbrel.qorvel.core.secret.VaultCipher
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import javax.crypto.spec.SecretKeySpec

/**
 * The key of the PC that encrypts the vault's data key, in a file that only its user can read (`0600`): the key store of the system comes
 * later, and replaces this file without the sources being typed again. Blocking, as the store of the other devices is.
 *
 * A file that cannot be read, or is not a key, is an error and not "no key": creating another one would lock what the first one sealed.
 */
class FileDeviceKey(private val file: Path) : DeviceKey {

    override fun existing(): VaultCipher? {
        if (!Files.exists(file)) return null
        val key = Files.readAllBytes(file)
        if (key.size != DataKeys.KEY_SIZE) throw IOException("the key file is not a key")
        keepPrivate(file)
        return AesGcmCipher(SecretKeySpec(key, "AES"))
    }

    override fun create(): VaultCipher {
        val key = ByteArray(DataKeys.KEY_SIZE).also { SecureRandom().nextBytes(it) }
        Files.createDirectories(file.parent)
        // Written whole beside the file and moved over it: a key is never half there, and never readable by others on its way.
        val temporary = Files.createTempFile(file.parent, "key", ".tmp")
        try {
            keepPrivate(temporary)
            Files.write(temporary, key)
            try {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temporary)
        }
        keepPrivate(file)
        return AesGcmCipher(SecretKeySpec(key, "AES"))
    }

    /** `0600` where the system has permissions as files; elsewhere (Windows) the folder of the user's own profile does the same. */
    private fun keepPrivate(path: Path) {
        val view = Files.getFileAttributeView(path, java.nio.file.attribute.PosixFileAttributeView::class.java)
        if (view != null) {
            view.setPermissions(PosixFilePermissions.fromString("rw-------"))
        } else {
            val io = path.toFile()
            io.setReadable(false, false)
            io.setWritable(false, false)
            io.setReadable(true, true)
            io.setWritable(true, true)
        }
    }

    internal companion object {
        val PRIVATE: Set<PosixFilePermission> = PosixFilePermissions.fromString("rw-------")
    }
}
