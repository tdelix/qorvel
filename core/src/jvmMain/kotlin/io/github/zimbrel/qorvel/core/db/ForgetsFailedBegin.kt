package io.github.zimbrel.qorvel.core.db

import app.cash.sqldelight.Transacter
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.ConnectionManager

/**
 * The driver of SQLDelight (2.4.1) notes a transaction on the thread before it begins it, and the caller ends the transaction only if it
 * was given: one that fails to begin leaves a transaction that nothing ends, and those that follow on that thread take it for the one they
 * are in, write outside any transaction and never tell that they committed. The thread is given back what it had, and the error goes on.
 * Its own driver begins with a plain `BEGIN`, which does not fail on a lock: one that begins with `BEGIN IMMEDIATE` (the server's) does.
 */
internal class ForgetsFailedBegin<D>(private val driver: D) : SqlDriver by driver where D : SqlDriver, D : ConnectionManager {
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
