package io.github.zimbrel.qorvel.core.db

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import java.io.File
import java.sql.SQLException
import java.util.Properties

actual class DriverFactory(private val path: String) {
    private val files = DatabaseFiles(File(path))

    /**
     * The file at [path], created and migrated. A write waits [BUSY_TIMEOUT_MS] for a lock instead of failing, a read does not block
     * a write (write-ahead log). Foreign keys are not enforced, as on the phones and the TV: the content of a guide is staged under an
     * identifier that is no guide until it is swapped in.
     *
     * As on Android, a damaged one fails, here or at its first use, and stays as it is: [setAside] is the user's choice. One where a damage was
     * found since the last opening is read through first, as it may open and fail later only.
     */
    actual fun createDriver(): SqlDriver {
        files.recover()
        val settings = Properties().apply {
            setProperty("journal_mode", "WAL")
            setProperty("busy_timeout", BUSY_TIMEOUT_MS.toString())
            setProperty("foreign_keys", "false")
            // A transaction takes the write lock as it begins and waits for it: two imports at once never fail on a read that turned into a write.
            setProperty("transaction_mode", "IMMEDIATE")
        }
        val driver = WaitingDriver(JdbcSqliteDriver("jdbc:sqlite:$path", settings, QorvelDatabase.Schema), onDamage = files::noteDamage)
        if (files.isDamageNoted) {
            try {
                driver.checkIntegrity()
            } catch (e: Exception) {
                driver.close()
                throw e
            }
            files.clearDamage()
        }
        return driver
    }

    /**
     * Keeps the files of the database apart, in place of those kept before, so that the next opening makes an empty one. No driver may have
     * it open. Fails with [SetAsideException], the database still in place.
     */
    fun setAside() = files.setAside()

    private fun SqlDriver.checkIntegrity() {
        val answer = executeQuery(null, "PRAGMA integrity_check(1)", { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getString(0) else null) }, 0).value
        if (answer != "ok") throw SQLException("[SQLITE_CORRUPT] The integrity check failed")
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

/**
 * Waits for a statement a lock refused outside any transaction: SQLite answers "busy" at once, without waiting, to a connection whose
 * earlier read is out of date by another connection's write, whatever the busy timeout. Such a statement changes nothing before it
 * fails, so it is made again. A transaction is not: it takes the write lock as it begins, and waits for it. [onDamage] is told of a damaged file.
 */
private class WaitingDriver(private val delegate: SqlDriver, private val onDamage: () -> Unit) : SqlDriver by delegate {
    override fun execute(identifier: Int?, sql: String, parameters: Int, binders: (SqlPreparedStatement.() -> Unit)?): QueryResult<Long> =
        waiting { delegate.execute(identifier, sql, parameters, binders) }

    override fun <R> executeQuery(
        identifier: Int?,
        sql: String,
        mapper: (SqlCursor) -> QueryResult<R>,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<R> = waiting { delegate.executeQuery(identifier, sql, mapper, parameters, binders) }

    private fun <T> waiting(run: () -> T): T {
        var tries = 0
        while (true) {
            try {
                return run()
            } catch (e: SQLException) {
                if (e.message.orEmpty().contains("SQLITE_CORRUPT")) onDamage()
                val busy = e.message.orEmpty().contains("SQLITE_BUSY")
                if (!busy || delegate.currentTransaction() != null || ++tries > MAX_TRIES) throw e
                Thread.sleep(PAUSE_MS)
            }
        }
    }

    private companion object {
        const val MAX_TRIES = 100
        const val PAUSE_MS = 50L
    }
}
