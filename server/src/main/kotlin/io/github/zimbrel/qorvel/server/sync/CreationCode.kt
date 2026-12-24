package io.github.zimbrel.qorvel.server.sync

import org.slf4j.Logger
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.FileAttribute
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom

/** The creation code of a storage: who runs it sets it, or it is drawn at the first start. Only its hash is compared and kept; a drawn code is also in a file of the volume. */
object CreationCode {
    const val FILE_NAME = "creation-code"
    internal const val SETTING = "creation_code_hash"
    private const val MIN_LENGTH = 12
    private const val GROUPS = 5
    private const val GROUP_SIZE = 5

    // No 0, 1, i, l, o: a code is read from a log and typed on a TV.
    private const val ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789"

    /** A code of 25 characters from 31, about 124 bits, in groups of five. */
    fun draw(random: SecureRandom): String =
        (1..GROUPS).joinToString("-") { (1..GROUP_SIZE).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("") }

    /**
     * The hash of the code in force, from the first of: [configured] (QORVEL_CREATION_CODE), the file [configuredFile]
     * (QORVEL_CREATION_CODE_FILE, for a secret of the orchestrator), the hash kept from an earlier start. Neither is ever logged or kept.
     * Without any, a code is drawn at the first start: only its hash goes to the database, and the code to [drawnFile], readable by
     * its owner alone. The log gives the path and never the code: a log is copied, kept and shipped, a 0600 file of the volume is not.
     * A drawn code whose file was removed stays in force, and nobody can read it any more: QORVEL_CREATION_CODE gives another.
     */
    fun resolve(configured: String?, configuredFile: Path?, store: SyncStore, log: Logger, random: SecureRandom, drawnFile: Path): ByteArray {
        val code = configured?.trim().orEmpty()
        if (code.isNotEmpty()) return sha256(checked(code, "QORVEL_CREATION_CODE").toByteArray())
        if (configuredFile != null) {
            val fromFile = try {
                Files.readString(configuredFile).trim()
            } catch (e: java.io.IOException) {
                throw IllegalArgumentException("QORVEL_CREATION_CODE_FILE cannot be read: $configuredFile")
            }
            return sha256(checked(fromFile, "QORVEL_CREATION_CODE_FILE").toByteArray())
        }
        store.setting(SETTING)?.let {
            if (!Files.exists(drawnFile)) log.info("The creation code of this storage is not readable: {} is gone. QORVEL_CREATION_CODE sets another.", drawnFile)
            return it
        }
        val drawn = draw(random)
        write(drawnFile, drawn)
        val hash = sha256(drawn.toByteArray())
        store.putSetting(SETTING, hash)
        log.info("Creation code written to {} (readable by its owner only). Read it there, for example: docker exec <container> cat {}", drawnFile, drawnFile)
        return hash
    }

    /** Whether [file] holds the code whose hash is [hash]. */
    internal fun isOf(file: Path, hash: ByteArray?): Boolean = hash != null && sha256(Files.readString(file).trim().toByteArray()).contentEquals(hash)

    private fun checked(code: String, name: String): String {
        require(code.length >= MIN_LENGTH) { "$name is too short: $MIN_LENGTH characters at least" }
        return code
    }

    /** Written under another name, with its rights from the start, then put in place: never a moment where others could read it. */
    private fun write(file: Path, code: String) {
        val directory = file.toAbsolutePath().parent
        Files.createDirectories(directory)
        val partial = Files.createTempFile(directory, ".creation-code", ".part", *ownerOnly(directory))
        try {
            Files.writeString(partial, code + "\n")
            Files.move(partial, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(partial)
        }
    }

}

/** What has a new file of [directory] be readable by its owner alone, where files have owners. */
internal fun ownerOnly(directory: Path): Array<FileAttribute<*>> =
    if (Files.getFileStore(directory).supportsFileAttributeView("posix")) {
        arrayOf(PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
    } else {
        emptyArray()
    }
