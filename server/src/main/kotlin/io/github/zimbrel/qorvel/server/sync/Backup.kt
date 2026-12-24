package io.github.zimbrel.qorvel.server.sync

import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager

/** Copies the database of a storage while it runs. A copy of its files is not one: what was written last is in the log beside them. */
object Backup {
    /**
     * Writes a copy of the database of [directory] to [target], readable by its owner alone, and marks it, so that the server knows it when it is put back
     * ([renewIfCopy]). [target] is not to exist.
     */
    fun write(directory: Path, target: Path) {
        val source = directory.resolve(SyncDatabase.FILE_NAME)
        require(Files.isRegularFile(source)) { "No database in $directory" }
        Files.createFile(target, *ownerOnly(target.toAbsolutePath().parent))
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
}
