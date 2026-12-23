package io.github.zimbrel.qorvel.core.db

import app.cash.sqldelight.Transacter
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver

/**
 * The driver of SQLDelight (2.4.1) notes a transaction on the thread before it begins it, and the caller ends the transaction only if it
 * was given: one that fails to begin (the database is locked, the disk is full) leaves a transaction that nothing ends, and those that
 * follow on that thread take it for the one they are in, write outside any transaction and never tell that they committed. The thread
 * is given back what it had, and the error goes on.
 */
internal class ForgetsFailedBegin(private val driver: JdbcSqliteDriver) : app.cash.sqldelight.db.SqlDriver by driver {
    override fun newTransaction(): QueryResult<Transacter.Transaction> {
        val enclosing = driver.transaction
        try {
            return driver.newTransaction()
        } catch (e: Throwable) {
            driver.transaction = enclosing
            throw e
        }
    }
}
