package io.github.zimbrel.qorvel.core.db

import app.cash.sqldelight.Query
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.JdbcDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import java.io.File
import java.sql.Connection
import java.sql.SQLException
import java.util.Properties
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A transaction that fails to begin, must leave nothing on its thread: the driver of
 * SQLDelight notes it before it begins it and nothing ends it.
 */
class ForgetsFailedBeginTest {

    private val folder = File.createTempFile("begin", "").let { it.delete(); it.mkdirs(); it }
    private val url = "jdbc:sqlite:${File(folder, "begin.db").path}"

    private class Stop : RuntimeException()

    @AfterTest
    fun deleteFiles() {
        folder.deleteRecursively()
    }

    /** Begins as the driver of the server does, with a lock to wait for: the first begin it is told to fail, fails. */
    private class FlakyBegin(private val real: JdbcSqliteDriver) : JdbcDriver() {
        @Volatile var fails = false

        override fun addListener(vararg queryKeys: String, listener: Query.Listener) = real.addListener(*queryKeys, listener = listener)

        override fun removeListener(vararg queryKeys: String, listener: Query.Listener) = real.removeListener(*queryKeys, listener = listener)

        override fun notifyListeners(vararg queryKeys: String) = real.notifyListeners(*queryKeys)

        override fun getConnection(): Connection = real.getConnection()

        override fun closeConnection(connection: Connection) = real.closeConnection(connection)

        // As the driver it stands for ends them, which is not as JdbcDriver does: its own is a plain `COMMIT` and `ROLLBACK`.
        override fun Connection.endTransaction() = with(real) { this@endTransaction.endTransaction() }

        override fun Connection.rollbackTransaction() = with(real) { this@rollbackTransaction.rollbackTransaction() }

        override fun Connection.beginTransaction() {
            if (fails) {
                fails = false
                throw SQLException("[SQLITE_BUSY] fictive")
            }
            with(real) { this@beginTransaction.beginTransaction() }
        }
    }

    private fun flakyDriver() = FlakyBegin(JdbcSqliteDriver(url, Properties(), QorvelDatabase.Schema))

    /** The first transaction cannot begin; the thread goes on. */
    private fun afterAFailedBegin(driver: SqlDriver, flaky: FlakyBegin): DeviceSettingQueries {
        val queries = createDatabase(driver).deviceSettingQueries
        flaky.fails = true
        assertFailsWith<SQLException> { queries.transaction { } }
        return queries
    }

    /** The thread that failed reads what it wrote itself, committed or not: another one tells what is in the file. */
    private fun DeviceSettingQueries.fromAnotherThread(key: String): String? {
        var found: String? = null
        val reader = Thread { found = selectByKey(key).executeAsOneOrNull()?.value_ }
        reader.start()
        reader.join()
        return found
    }

    private fun assertAtomicAndTold(queries: DeviceSettingQueries) {
        assertFailsWith<Stop> {
            queries.transaction {
                queries.replace("kept", "no", 5)
                throw Stop()
            }
        }
        assertNull(queries.fromAnotherThread("kept"), "rolled back with its transaction")
        var told = false
        queries.transaction {
            queries.replace("kept", "yes", 5)
            afterCommit { told = true }
        }
        assertTrue(told, "told once it is committed")
        assertEquals("yes", queries.fromAnotherThread("kept"))
    }

    @Test
    fun theNextTransactionOfTheThreadIsAtomicAndTellsWhenItEnds() {
        val flaky = flakyDriver()
        forgettingFailedBegin(flaky).use { assertAtomicAndTold(afterAFailedBegin(it, flaky)) }
    }

    /** What the wrapper is for: the day the driver ends it by itself, this one fails and the wrapper goes. */
    @Test
    fun theDriverAloneKeepsTheTransactionThatFailedToBegin() {
        val flaky = flakyDriver()
        flaky.use { driver ->
            val queries = afterAFailedBegin(driver, flaky)
            var told = false
            queries.transaction {
                queries.replace("kept", "yes", 5)
                afterCommit { told = true }
            }
            assertFalse(told, "it takes itself for the one nested in the lost transaction: nothing is told")
        }
    }
}
