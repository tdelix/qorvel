package io.github.zimbrel.qorvel.core.db

import app.cash.sqldelight.Transacter
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.ConnectionManager

/**
 * The driver of SQLDelight (2.4.1) notes a transaction on the thread before it begins it, and the caller ends the transaction only if it
 * was given: one that fails to begin leaves a transaction that nothing ends, and those that follow on that thread take it for the one they
 * are in, write outside any transaction and never tell that they committed. The thread is given back what it had, and the error goes on.
 * Its own driver begins with a plain `BEGIN`, which does not fail on a lock: one that begins with `BEGIN IMMEDIATE`, as that of the PC, does.
 */
internal class ForgetsFailedBegin(private val driver: SqlDriver, private val manager: ConnectionManager) : SqlDriver by driver {
    override fun newTransaction(): QueryResult<Transacter.Transaction> {
        val enclosing = manager.transaction
        try {
            return driver.newTransaction()
        } catch (e: Throwable) {
            manager.transaction = enclosing
            throw e
        }
    }
}

/** The driver given back, which is both what runs the statements and what holds the transaction of the thread. */
internal fun <D> forgettingFailedBegin(driver: D): SqlDriver where D : SqlDriver, D : ConnectionManager = ForgetsFailedBegin(driver, driver)
