package io.github.zimbrel.qorvel.core.db

import java.io.File
import java.nio.file.Files
import java.sql.SQLException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
    fun theFileIsInWriteAheadModeWithAWaitForLocksAndForeignKeys() {
        val driver = DriverFactory(path).createDriver()
        try {
            assertEquals("wal", pragma(driver, "journal_mode"))
            assertEquals("5000", pragma(driver, "busy_timeout"))
            assertEquals("1", pragma(driver, "foreign_keys"))
        } finally {
            driver.close()
        }
    }

    @Test
    fun aWriteGoesThroughWhileAnotherConnectionReads() {
        val writer = createDatabase(DriverFactory(path).createDriver())
        val reader = createDatabase(DriverFactory(path).createDriver())
        writer.deviceSettingQueries.replace("k", "1", 1L)
        reader.transaction {
            assertEquals("1", reader.deviceSettingQueries.selectByKey("k").executeAsOne().value_)
            writer.deviceSettingQueries.replace("k", "2", 2L)
        }
        assertEquals("2", reader.deviceSettingQueries.selectByKey("k").executeAsOne().value_)
    }

    @Test
    fun aDatabaseOfAnEarlierSchemaVersionIsMigrated() {
        val first = DriverFactory(path).createDriver()
        first.execute(null, "PRAGMA user_version = ${QorvelDatabase.Schema.version - 1}", 0)
        first.close()
        // Opened again at the later version: the migration runs, or the open fails.
        createDatabase(DriverFactory(path).createDriver()).deviceSettingQueries.replace("k", "1", 1L)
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
