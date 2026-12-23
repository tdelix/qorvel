package io.github.zimbrel.qorvel.core.db

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import java.io.File
import java.sql.DriverManager
import java.sql.SQLException
import java.util.Properties
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A transaction that fails to begin, here because another connection holds the file, must leave nothing on its thread: the driver of
 * SQLDelight notes it before it begins it and nothing ends it.
 */
class ForgetsFailedBeginTest {

    private val folder = File.createTempFile("begin", "").let { it.delete(); it.mkdirs(); it }
    private val url = "jdbc:sqlite:${File(folder, "begin.db").path}"
    private val properties = Properties().apply {
        setProperty("transaction_mode", "IMMEDIATE")
        setProperty("busy_timeout", "50")
    }

    private class Stop : RuntimeException()

    @AfterTest
    fun deleteFiles() {
        folder.deleteRecursively()
    }

    private fun jdbcDriver() = JdbcSqliteDriver(url, properties, QorvelDatabase.Schema)

    /** The file is held for the first transaction, which cannot begin, then let go of. */
    private fun afterAFailedBegin(driver: SqlDriver): DeviceSettingQueries {
        val queries = createDatabase(driver).deviceSettingQueries
        DriverManager.getConnection(url).use { holder ->
            holder.createStatement().execute("BEGIN EXCLUSIVE")
            assertFailsWith<SQLException> { queries.transaction { } }
            holder.createStatement().execute("ROLLBACK")
        }
        return queries
    }

    private fun assertAtomicAndTold(queries: DeviceSettingQueries) {
        assertFailsWith<Stop> {
            queries.transaction {
                queries.replace("kept", "no", 5)
                throw Stop()
            }
        }
        assertNull(queries.selectByKey("kept").executeAsOneOrNull(), "rolled back with its transaction")
        var told = false
        queries.transaction {
            queries.replace("kept", "yes", 5)
            afterCommit { told = true }
        }
        assertTrue(told, "told once it is committed")
        assertEquals("yes", queries.selectByKey("kept").executeAsOne().value_)
    }

    @Test
    fun theNextTransactionOfTheThreadIsAtomicAndTellsWhenItEnds() {
        ForgetsFailedBegin(jdbcDriver()).use { assertAtomicAndTold(afterAFailedBegin(it)) }
    }

    /** What the wrapper is for: the day the driver ends it by itself, this one fails and the wrapper goes. */
    @Test
    fun theDriverAloneKeepsTheTransactionThatFailedToBegin() {
        jdbcDriver().use { driver ->
            val queries = afterAFailedBegin(driver)
            assertFailsWith<Stop> {
                queries.transaction {
                    queries.replace("kept", "no", 5)
                    throw Stop()
                }
            }
            assertEquals("no", queries.selectByKey("kept").executeAsOne().value_, "written outside any transaction")
        }
    }
}
