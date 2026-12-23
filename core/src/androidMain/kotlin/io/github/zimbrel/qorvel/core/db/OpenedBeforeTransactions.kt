package io.github.zimbrel.qorvel.core.db

import app.cash.sqldelight.Transacter
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver

/**
 * The driver of SQLDelight (2.4.1) notes a transaction on the thread, then opens the database and begins it, and the caller ends the
 * transaction only if it was given: one that fails to open leaves a transaction that nothing ends, and those that follow on that thread
 * take it for the one they are in, write outside any transaction and never tell that they committed. The database is opened here first
 * by a statement, which leaves nothing on the thread; once it has opened, it does not need to be again.
 *
 * It does not cover the begin that fails once the database is open (a lock not given, a full storage): the thread of the driver is private
 * to it and nothing here gives it back. Neither is known to happen on Android, where one connection writes.
 */
internal class OpenedBeforeTransactions(private val driver: SqlDriver) : SqlDriver by driver {
    @Volatile
    private var isOpen = false

    override fun newTransaction(): QueryResult<Transacter.Transaction> {
        if (!isOpen) {
            driver.executeQuery(null, "SELECT 1", { cursor -> cursor.next(); QueryResult.Unit }, 0).value
            isOpen = true
        }
        return driver.newTransaction()
    }
}
