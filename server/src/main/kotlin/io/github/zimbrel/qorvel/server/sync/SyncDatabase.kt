package io.github.zimbrel.qorvel.server.sync

import app.cash.sqldelight.Query
import app.cash.sqldelight.TransactionWithReturn
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.ConnectionManager
import app.cash.sqldelight.driver.jdbc.JdbcDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.zimbrel.qorvel.server.db.ServerDatabase
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.sql.Connection
import java.sql.DriverManager
import java.util.Properties

/** The SQLite file of the sync module: one file, write-ahead log, foreign keys on, schema created or migrated on opening. */
class SyncDatabase private constructor(val driver: SqlDriver, val database: ServerDatabase) : AutoCloseable {
    override fun close() = driver.close()

    companion object {
        const val FILE_NAME = "qorvel.db"

        /** The copy from before a migration, as long as it has not ended. */
        internal const val COPY_IN_USE = "qorvel-migrating.db"

        /** What a migration takes at the most, in times the database: all of it written once more, and that twice in the log before. */
        private const val MIGRATION_ROOM = 3
        private const val KEPT_VERSIONS = 2
        private val FORMER = Regex("^qorvel-version-([0-9]+)\\.db$")

        /**
         * Opens the database of [directory]. One that a later version of the server wrote is refused, and left as it is: this one would write in it without knowing what
         * it holds. One of an earlier version is copied first, beside it, then migrated; the copies of the last two migrations are kept.
         */
        fun open(directory: Path, freeBytes: (Path) -> Long = Backup::freeBytesOf): SyncDatabase {
            Files.createDirectories(directory)
            val found = checkedVersionOf(directory.resolve(FILE_NAME))
            val isEarlier = found in 1 until ServerDatabase.Schema.version
            val copy = directory.resolve(COPY_IN_USE)
            // One that is there is of a migration that was cut off: it is the good one. Under its lasting name it is of one that ended, before the storage went back
            // to that version perhaps, and went on: it is not what is there now.
            if (isEarlier) {
                val isCopied = Files.exists(copy)
                Backup.forgetPart(copy)
                val room = Backup.bytesOf(directory.resolve(FILE_NAME)) * if (isCopied) MIGRATION_ROOM else MIGRATION_ROOM + 1
                Backup.checkRoom(directory, room, "update the database", freeBytes)
                if (!isCopied) Backup.write(directory, copy, freeBytes)
            }
            val properties = Properties().apply {
                setProperty("journal_mode", "WAL")
                setProperty("foreign_keys", "true")
                setProperty("busy_timeout", "5000")
                // What a client was told is stored it does not send again: a power cut is not to take it back.
                setProperty("synchronous", "FULL")
            }
            // SQLite would let everyone read it, and gives its log the same rights. It takes an empty file for a new database.
            if (!Files.exists(directory.resolve(FILE_NAME))) Files.createFile(directory.resolve(FILE_NAME), *ownerOnly(directory))
            // The driver keeps the version of the schema in `PRAGMA user_version`: it creates an empty file, migrates an older one.
            val driver = WaitingDriver(JdbcSqliteDriver("jdbc:sqlite:${directory.resolve(FILE_NAME)}", properties, ServerDatabase.Schema))
            if (isEarlier) {
                Files.move(copy, directory.resolve("qorvel-version-$found.db"), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                forgetOldCopies(directory)
            }
            return SyncDatabase(driver, ServerDatabase(driver))
        }

        private fun forgetOldCopies(directory: Path) {
            val copies = Files.newDirectoryStream(directory, "qorvel-version-*.db").use { files ->
                files.mapNotNull { file -> FORMER.matchEntire(file.fileName.toString())?.let { file to it.groupValues[1].toLong() } }
            }
            copies.sortedByDescending { it.second }.drop(KEPT_VERSIONS).forEach { Files.delete(it.first) }
        }

        /** [versionOf] [file], refused when only a later version of the server knows what is in it. */
        internal fun checkedVersionOf(file: Path): Long = versionOf(file).also {
            check(it <= ServerDatabase.Schema.version) {
                "The database $file is of a later version of the server ($it, and ${ServerDatabase.Schema.version} here), and was left as it is: run the later image again, " +
                    "or put back a copy from before with the command `restore <file>`, such as qorvel-version-${ServerDatabase.Schema.version}.db"
            }
        }

        /** The version of the schema of [file], 0 when there is none yet. */
        private fun versionOf(file: Path): Long {
            if (!Files.exists(file)) return 0
            return DriverManager.getConnection("jdbc:sqlite:$file").use { connection ->
                connection.createStatement().use { statement -> statement.executeQuery("PRAGMA user_version").use { it.next(); it.getLong(1) } }
            }
        }
    }
}

private val isReading = ThreadLocal<Boolean>()

/** Several reads of one state of the database. They wait for no write and hold none back: [body] is to write nothing. */
internal fun <T> ServerDatabase.reading(body: TransactionWithReturn<T>.() -> T): T {
    val former = isReading.get()
    isReading.set(true)
    try {
        return transactionWithResult(bodyWithReturn = body)
    } finally {
        isReading.set(former)
    }
}

/**
 * [driver], whose transactions take the write lock as they begin. SQLite waits (`busy_timeout`) for a lock asked for at the start of a
 * transaction, never for one a transaction that has read asks for: it fails at once, even when the lock is only held by a connection that
 * opens the write-ahead log, which any read may do since each statement has a connection of its own. Those that only read ([reading]) take none.
 */
private class WaitingDriver(private val driver: JdbcSqliteDriver) : JdbcDriver(), ConnectionManager by driver {
    override fun Connection.beginTransaction() {
        try {
            prepareStatement(if (isReading.get() == true) "BEGIN" else "BEGIN IMMEDIATE").use { it.execute() }
        } catch (e: Throwable) {
            // JdbcDriver has this thread in a transaction already: the next ones would pass for a part of it, and nothing would be begun, kept or undone together.
            transaction = null
            throw e
        }
    }

    override fun addListener(vararg queryKeys: String, listener: Query.Listener) = driver.addListener(*queryKeys, listener = listener)

    override fun removeListener(vararg queryKeys: String, listener: Query.Listener) = driver.removeListener(*queryKeys, listener = listener)

    override fun notifyListeners(vararg queryKeys: String) = driver.notifyListeners(*queryKeys)

    override fun close() = driver.close()
}
