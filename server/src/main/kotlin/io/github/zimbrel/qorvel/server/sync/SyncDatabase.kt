package io.github.zimbrel.qorvel.server.sync

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.zimbrel.qorvel.server.db.ServerDatabase
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties

/** The SQLite file of the sync module: one file, write-ahead log, foreign keys on, schema created or migrated on opening. */
class SyncDatabase private constructor(val driver: SqlDriver, val database: ServerDatabase) : AutoCloseable {
    override fun close() = driver.close()

    companion object {
        const val FILE_NAME = "qorvel.db"

        fun open(directory: Path): SyncDatabase {
            Files.createDirectories(directory)
            val properties = Properties().apply {
                setProperty("journal_mode", "WAL")
                setProperty("foreign_keys", "true")
                setProperty("busy_timeout", "5000")
                setProperty("synchronous", "NORMAL")
            }
            // The driver keeps the version of the schema in `PRAGMA user_version`: it creates an empty file, migrates an older one.
            val driver = JdbcSqliteDriver("jdbc:sqlite:${directory.resolve(FILE_NAME)}", properties, ServerDatabase.Schema)
            return SyncDatabase(driver, ServerDatabase(driver))
        }
    }
}
