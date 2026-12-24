package io.github.zimbrel.qorvel.server.sync

import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.sql.DriverManager
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Copies the database of a storage while it runs, and puts a copy back. A copy of its files is not one: what was written last is in the log beside them. */
object Backup {
    private const val MIB = 1L shl 20
    private val asideName = DateTimeFormatter.ofPattern("'before-restore-'yyyyMMdd-HHmmss")

    /**
     * Writes a copy of the database of [directory] to [target], readable by its owner alone, and marks it, so that the server knows it when it is put back
     * ([renewIfCopy]). [target] is not to exist. Nothing is written when [freeBytes] says that it would not fit.
     */
    fun write(directory: Path, target: Path, freeBytes: (Path) -> Long = ::freeBytesOf) {
        val source = directory.resolve(SyncDatabase.FILE_NAME)
        require(Files.isRegularFile(source)) { "No database in $directory" }
        copy(source, target, freeBytes)
    }

    /** What [restore] left: where the files that were there are now, if there were any, and whether the drawn creation code went with them. */
    class Restored(val aside: Path?, val isCodeAside: Boolean)

    /**
     * Puts [copy] in the place of the database of [directory], with the server stopped. The former one goes aside, never deleted, and so does the drawn creation code,
     * unless it is that of the copy. A plain copy of the files will do too, its log beside it.
     *
     * Cut off at any moment, a whole database is in place, the former one or the copy: the log of the former one is first written into it (left beside the copy, it
     * would be played into it), and the copy takes its place in one step. [step] is called between the steps, for the tests to stop there.
     */
    internal fun restore(
        directory: Path,
        copy: Path,
        freeBytes: (Path) -> Long = ::freeBytesOf,
        now: LocalDateTime = LocalDateTime.now(),
        step: () -> Unit = {},
    ): Restored {
        val place = directory.resolve(SyncDatabase.FILE_NAME)
        require(Files.isRegularFile(copy)) { "No such file: $copy" }
        require(!Files.exists(place) || !Files.isSameFile(copy, place)) { "$copy is the database in place, not a copy" }
        require(SyncDatabase.checkedVersionOf(copy) > 0) { "$copy is not a database of this server" }

        val incoming = directory.resolve("${SyncDatabase.FILE_NAME}.restoring")
        // Of a run that was cut off.
        Files.deleteIfExists(incoming)
        copy(copy, incoming, freeBytes)
        step()
        val code = directory.resolve(CreationCode.FILE_NAME)
        val isCodeAside = Files.exists(code) && !CreationCode.isOf(code, settingOf(incoming, CreationCode.SETTING))

        val logs = listOf("-wal", "-shm").map { directory.resolve(SyncDatabase.FILE_NAME + it) }
        val isThere = Files.exists(place) || logs.any(Files::exists)
        val aside = if (isThere || isCodeAside) Files.createDirectory(directory.resolve(now.format(asideName))) else null
        if (aside != null && isThere) {
            // One that is damaged cannot take its log: both go aside as they are.
            if (Files.exists(place)) runCatching { takeLogIn(place) }
            step()
            if (Files.exists(place)) linkOrCopy(place, aside.resolve(SyncDatabase.FILE_NAME))
            step()
            // The copy of a migration that was cut off goes with the database it is of.
            (logs + directory.resolve(SyncDatabase.COPY_IN_USE)).filter(Files::exists).filter { it != copy }.forEach { Files.move(it, aside.resolve(it.fileName)) }
            step()
        }
        Files.move(incoming, place, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        step()
        if (aside != null && isCodeAside) Files.move(code, aside.resolve(CreationCode.FILE_NAME))
        return Restored(aside, isCodeAside)
    }

    /** Writes the log of [file] into it; SQLite then deletes the log as the last connection closes. */
    private fun takeLogIn(file: Path) = DriverManager.getConnection("jdbc:sqlite:$file").use { connection ->
        connection.createStatement().use { it.executeQuery("PRAGMA wal_checkpoint(TRUNCATE)").close() }
    }

    private fun linkOrCopy(file: Path, target: Path) {
        try {
            Files.createLink(target, file)
        } catch (_: UnsupportedOperationException) {
            Files.copy(file, target)
        } catch (_: FileSystemException) {
            Files.copy(file, target)
        }
    }

    /** The bytes of the database [file], its log included. */
    internal fun bytesOf(file: Path): Long = sizeOf(file) + sizeOf(file.resolveSibling("${file.fileName}-wal"))

    /** Refuses to begin [what], which takes [needed] bytes of [folder] at the most, rather than fail half-way. */
    internal fun checkRoom(folder: Path, needed: Long, what: String, freeBytes: (Path) -> Long) {
        val free = freeBytes(folder)
        check(free >= needed) { "No room in $folder to $what: ${needed / MIB + 1} MiB needed, ${free / MIB} MiB free. Nothing was changed" }
    }

    private fun copy(source: Path, target: Path, freeBytes: (Path) -> Long) {
        val folder = target.toAbsolutePath().parent
        checkRoom(folder, bytesOf(source), "copy the database", freeBytes)
        Files.createFile(target, *ownerOnly(folder))
        try {
            DriverManager.getConnection("jdbc:sqlite:$source").use { connection ->
                connection.createStatement().use { it.execute("PRAGMA busy_timeout = 5000") }
                connection.prepareStatement("VACUUM INTO ?").use {
                    it.setString(1, target.toString())
                    it.execute()
                }
            }
            DriverManager.getConnection("jdbc:sqlite:$target").use { copy ->
                copy.prepareStatement("INSERT OR REPLACE INTO setting (name, value) VALUES (?, ?)").use {
                    it.setString(1, COPY)
                    it.setBytes(2, byteArrayOf(1))
                    it.execute()
                }
            }
        } catch (e: Throwable) {
            Files.deleteIfExists(target)
            throw e
        }
    }

    private fun settingOf(file: Path, name: String): ByteArray? = DriverManager.getConnection("jdbc:sqlite:$file").use { connection ->
        connection.prepareStatement("SELECT value FROM setting WHERE name = ?").use { statement ->
            statement.setString(1, name)
            statement.executeQuery().use { if (it.next()) it.getBytes(1) else null }
        }
    }

    private fun sizeOf(file: Path): Long = if (Files.exists(file)) Files.size(file) else 0

    internal fun freeBytesOf(folder: Path): Long = Files.getFileStore(folder).usableSpace
}
