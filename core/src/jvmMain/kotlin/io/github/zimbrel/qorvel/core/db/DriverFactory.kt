package io.github.zimbrel.qorvel.core.db

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import java.sql.SQLException
import java.util.Properties

actual class DriverFactory(private val path: String) {
    /**
     * The file at [path], created and migrated. A write waits [BUSY_TIMEOUT_MS] for a lock instead of failing, a read does not block
     * a write (write-ahead log), and a row may not point at one that is gone.
     */
    actual fun createDriver(): SqlDriver {
        val settings = Properties().apply {
            setProperty("journal_mode", "WAL")
            setProperty("busy_timeout", BUSY_TIMEOUT_MS.toString())
            setProperty("foreign_keys", "true")
            // A transaction takes the write lock as it begins and waits for it: two imports at once never fail on a read that turned into a write.
            setProperty("transaction_mode", "IMMEDIATE")
        }
        return JdbcSqliteDriver("jdbc:sqlite:$path", settings, QorvelDatabase.Schema)
    }

    private companion object {
        const val BUSY_TIMEOUT_MS = 5_000
    }
}

/**
 * Whether a failure of the desktop database may pass on a new try, as a locked or busy one: not a damaged file, a full disk or a
 * file that is not a database.
 */
fun desktopStorageMayPass(failure: Throwable): Boolean {
    val storage = generateSequence(failure) { it.cause }.filterIsInstance<SQLException>().toList()
    // The driver puts the code of SQLite first in its message: "[SQLITE_BUSY] The database file is locked".
    val codes = storage.mapNotNull { CODE.find(it.message.orEmpty())?.value }
    return codes.isNotEmpty() && codes.none { code -> STAYS.any { code.startsWith(it) } }
}

private val CODE = Regex("""SQLITE_[A-Z_]+""")

/** Damaged, full, or not a database at all: asking again does the same. */
private val STAYS = listOf("SQLITE_CORRUPT", "SQLITE_FULL", "SQLITE_NOTADB", "SQLITE_IOERR", "SQLITE_CANTOPEN", "SQLITE_READONLY")
