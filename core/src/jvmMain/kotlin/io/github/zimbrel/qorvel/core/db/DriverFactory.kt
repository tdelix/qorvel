package io.github.zimbrel.qorvel.core.db

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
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
    val causes = generateSequence(failure) { it.cause }.toList()
    val codes = causes.filterIsInstance<org.sqlite.SQLiteException>().map { it.resultCode }
    return codes.isNotEmpty() && codes.none {
        it == org.sqlite.SQLiteErrorCode.SQLITE_CORRUPT || it == org.sqlite.SQLiteErrorCode.SQLITE_FULL ||
            it == org.sqlite.SQLiteErrorCode.SQLITE_NOTADB || it == org.sqlite.SQLiteErrorCode.SQLITE_IOERR
    }
}
