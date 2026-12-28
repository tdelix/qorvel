package io.github.zimbrel.qorvel.core.db

import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import java.sql.SQLException
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopDriverTest {
    private val folder: File = Files.createTempDirectory("desktop-driver-test").toFile()
    private val path = File(folder, "qorvel.db").path

    @AfterTest
    fun clean() {
        folder.deleteRecursively()
    }

    private fun pragma(driver: app.cash.sqldelight.db.SqlDriver, name: String): String =
        driver.executeQuery(null, "PRAGMA $name", { c -> app.cash.sqldelight.db.QueryResult.Value(if (c.next().value) c.getString(0) ?: c.getLong(0).toString() else "") }, 0).value

    @Test
    fun theFileIsInWriteAheadModeWithAWaitForLocksAndNoForeignKeys() {
        val driver = DriverFactory(path).createDriver()
        try {
            assertEquals("wal", pragma(driver, "journal_mode"))
            assertEquals("5000", pragma(driver, "busy_timeout"))
            // As on the TV: the staging of a guide writes rows under an identifier that is not yet a guide.
            assertEquals("0", pragma(driver, "foreign_keys"))
        } finally {
            driver.close()
        }
    }

    @Test
    fun aWriteGoesThroughWhileAnotherConnectionReads() {
        val writer = createDatabase(DriverFactory(path).createDriver())
        writer.deviceSettingQueries.replace("k", "1", 1L)
        DriverManager.getConnection("jdbc:sqlite:$path").use { reader ->
            fun read() = reader.createStatement().use { it.executeQuery("SELECT value FROM device_setting WHERE key = 'k'").use { row -> row.next(); row.getString(1) } }
            reader.createStatement().use { it.execute("BEGIN") }
            assertEquals("1", read())
            writer.deviceSettingQueries.replace("k", "2", 2L)
            writer.transaction { writer.deviceSettingQueries.replace("k", "3", 3L) }
            assertEquals("1", read(), "as it was when the reading began")
            reader.createStatement().use { it.execute("END") }
            assertEquals("3", read())
        }
    }

    /** What it read is still so as it writes: another process waits for it, and does not make it fail. */
    @Test
    fun nothingIsWrittenBetweenWhatATransactionReadsAndWhatItWrites() {
        DriverFactory(path).createDriver().use { driver ->
            val settings = createDatabase(driver).deviceSettingQueries
            settings.replace("k", "1", 1L)
            DriverManager.getConnection("jdbc:sqlite:$path").use { other ->
                fun addFromElsewhere() = other.createStatement().use { it.execute("UPDATE device_setting SET value = value + 10 WHERE key = 'k'") }
                other.createStatement().use { it.execute("PRAGMA busy_timeout = 0") }
                settings.transaction {
                    val read = settings.selectByKey("k").executeAsOne().value_!!.toInt()
                    val refused = runCatching { addFromElsewhere() }.exceptionOrNull()
                    settings.replace("k", "${read + 1}", 2L)
                    assertTrue(refused?.message.orEmpty().contains("SQLITE_BUSY"), "$refused")
                }
                addFromElsewhere()
            }
            assertEquals("12", settings.selectByKey("k").executeAsOne().value_)
        }
    }

    /** One that reads first waits for the lock as one that writes does. */
    @Test
    fun aTransactionWaitsForTheWriteOfAnotherProcess() {
        DriverFactory(path).createDriver().use { driver ->
            val settings = createDatabase(driver).deviceSettingQueries
            settings.replace("k", "1", 1L)
            DriverManager.getConnection("jdbc:sqlite:$path").use { other ->
                fun run(statement: String) = other.createStatement().use { it.execute(statement) }
                run("BEGIN IMMEDIATE")
                run("UPDATE device_setting SET value = '5' WHERE key = 'k'")
                val end = thread { Thread.sleep(500); run("COMMIT") }
                settings.transaction { settings.replace("k", "${settings.selectByKey("k").executeAsOne().value_!!.toInt() + 1}", 2L) }
                end.join()
            }
            assertEquals("6", settings.selectByKey("k").executeAsOne().value_)
        }
    }

    /** Refused as it begins, the lock being held for longer than it waits, a transaction leaves nothing behind for the next one. */
    @Test
    fun aTransactionRefusedByALockLeavesTheNextOneWhole() {
        class Stop : RuntimeException()
        DriverFactory(path).createDriver().use { driver ->
            val settings = createDatabase(driver).deviceSettingQueries
            DriverManager.getConnection("jdbc:sqlite:$path").use { other ->
                other.createStatement().use { it.execute("BEGIN IMMEDIATE") }
                val refused = assertFailsWith<SQLException> { settings.transaction { settings.replace("k", "lost", 1L) } }
                assertTrue(desktopStorageMayPass(refused), refused.toString())
            }
            assertFailsWith<Stop> {
                settings.transaction {
                    settings.replace("k", "no", 2L)
                    throw Stop()
                }
            }
            assertNull(settings.selectByKey("k").executeAsOneOrNull(), "rolled back with its transaction")
            var isTold = false
            settings.transaction {
                settings.replace("k", "yes", 3L)
                afterCommit { isTold = true }
            }
            assertTrue(isTold)
            assertEquals("yes", settings.selectByKey("k").executeAsOne().value_)
        }
    }

    @Test
    fun aLockedDatabaseMayPassAndADamagedOneMayNot() {
        File(path).writeText("this is not a database")
        val failure = runCatching { createDatabase(DriverFactory(path).createDriver()).deviceSettingQueries.selectByKey("k").executeAsOneOrNull() }
            .exceptionOrNull()
        assertTrue(failure != null)
        assertFalse(desktopStorageMayPass(failure), failure.toString())
        assertFalse(desktopStorageMayPass(SQLException("other")))
        assertTrue(desktopStorageMayPass(SQLException("[SQLITE_BUSY] The database file is locked")))
        assertFalse(desktopStorageMayPass(RuntimeException("x", SQLException("[SQLITE_FULL] database or disk is full"))))
    }
}
