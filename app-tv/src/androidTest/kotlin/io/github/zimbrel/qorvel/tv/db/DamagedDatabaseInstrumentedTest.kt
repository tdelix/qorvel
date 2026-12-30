package io.github.zimbrel.qorvel.tv.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import androidx.test.platform.app.InstrumentationRegistry
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import java.io.RandomAccessFile
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.db.createDatabase
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.time.Clock

/** The system of Android 7 must not delete a damaged database either: it decides what comes after the app's callback. */
@RunWith(AndroidJUnit4::class)
class DamagedDatabaseInstrumentedTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val file = context.getDatabasePath(DB_NAME)

    @Before
    @After
    fun deleteFiles() {
        file.parentFile!!.listFiles().orEmpty().filter { it.name.startsWith(DB_NAME) }.forEach { it.deleteRecursively() }
    }

    private fun read(): String? {
        val driver = DriverFactory(context, DB_NAME).createDriver()
        return try {
            DeviceSettingStore(createDatabase(driver), Clock.System).get("key")
        } finally {
            driver.close()
        }
    }

    @Test
    fun aDamagedDatabaseFailsToOpenUntilItIsSetAside() {
        file.parentFile!!.mkdirs()
        val damaged = ByteArray(8192) { 0x5A }
        file.writeBytes(damaged)

        repeat(2) {
            assertThrows(SQLiteDatabaseCorruptException::class.java) { read() }
            assertArrayEquals(damaged, file.readBytes())
        }

        DriverFactory(context, DB_NAME).setAside()
        assertNull(read())
        assertArrayEquals(damaged, File("${file.path}.aside", DB_NAME).readBytes())
    }

    private val note = File("${file.path}.damaged")

    /** What a statement does first: it is the one that opens the file, and migrates it. */
    private fun SqlDriver.touch() {
        executeQuery(null, "PRAGMA user_version", { QueryResult.Value(it.next().value) }, 0).value
    }

    private fun userVersion(): Long = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { it.version.toLong() }

    /** A database of the filler alone, user_version [version], that is [damaged] from its eighth page on: its first page tells the schema. */
    private fun fillerDatabase(version: Int, damaged: Boolean) {
        file.parentFile!!.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TABLE filler (id INTEGER PRIMARY KEY, v TEXT)")
            db.beginTransaction()
            try {
                repeat(3_000) { db.execSQL("INSERT INTO filler (v) VALUES ('${"x".repeat(100)}')") }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            db.version = version
        }
        if (damaged) RandomAccessFile(file, "rw").use { it.seek(8 * 4096L); while (it.filePointer < it.length()) it.write(ByteArray(4096) { 0x5A }) }
    }

    /** 1. Whole, noted, after a killed process: its last write is in the log alone, and the index of the log is gone. */
    @Test
    fun aWholeDatabaseNotedAsDamagedKeepsItsLastWritesAfterAKill() {
        val kept = File(file.parentFile, "$DB_NAME.kept").apply { mkdirs() }
        val driver = DriverFactory(context, DB_NAME).createDriver()
        DeviceSettingStore(createDatabase(driver), Clock.System).put("key", "last")
        listOf("", "-wal").forEach { File(file.path + it).copyTo(File(kept, DB_NAME + it)) }
        assertTrue("the write is in the log alone", File(kept, "$DB_NAME-wal").length() > 0)
        driver.close()
        listOf("", "-wal", "-shm").forEach { File(file.path + it).delete() }
        listOf("", "-wal").forEach { File(kept, DB_NAME + it).copyTo(File(file.path + it)) }
        assertFalse("no index of the log", File("${file.path}-shm").exists())
        note.createNewFile()

        assertEquals("last", read())
        assertFalse("known whole again", note.exists())
    }

    /** 2. Damaged, noted, with a migration to make: it fails as damaged and the file is not touched. */
    @Test
    fun aDamagedDatabaseNotedWithAMigrationToDoIsNotMigrated() {
        assertTrue(QorvelDatabase.Schema.version > 1)
        fillerDatabase(version = 1, damaged = true)
        note.createNewFile()
        val before = file.readBytes()

        assertThrows(SQLiteDatabaseCorruptException::class.java) { DriverFactory(context, DB_NAME).createDriver().use { it.touch() } }

        assertArrayEquals("nothing written", before, file.readBytes())
        assertTrue("still noted", note.exists())
        assertFalse(File("${file.path}-wal").exists())
    }

    /** 3. Whole and not noted: it migrates as before and nothing reads it through first, a damage no one saw included. */
    @Test
    fun aDatabaseNotNotedMigratesAtOnceAndIsNotReadThrough() {
        val testContext = InstrumentationRegistry.getInstrumentation().context
        file.parentFile!!.mkdirs()
        testContext.assets.open("1.db").use { input -> file.outputStream().use { input.copyTo(it) } }
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { it.version = 1 }
        DriverFactory(context, DB_NAME).createDriver().use { it.touch() }
        assertEquals(QorvelDatabase.Schema.version, userVersion())
        assertFalse(note.exists())
        deleteFiles()

        // Damaged where nothing looks, not noted: it opens, as no check is made.
        fillerDatabase(version = QorvelDatabase.Schema.version.toInt(), damaged = true)
        DriverFactory(context, DB_NAME).createDriver().use { it.touch() }
        assertFalse(note.exists())
    }

    /** A journal that was not rolled back: the file as a transaction cut short left it, 3,000 rows of 'new' on the pages of those of 'old'. */
    private fun hotJournal() {
        file.parentFile!!.mkdirs()
        val kept = File(file.parentFile, "$DB_NAME.kept").apply { mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TABLE filler (id INTEGER PRIMARY KEY, v TEXT)")
            db.beginTransaction()
            try {
                repeat(3_000) { db.execSQL("INSERT INTO filler (v) VALUES ('old')") }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            db.version = QorvelDatabase.Schema.version.toInt()
            db.execSQL("PRAGMA cache_size = 5")
            db.beginTransaction()
            try {
                db.execSQL("UPDATE filler SET v = '${"n".repeat(200)}'")
                listOf("", "-journal").forEach { File(file.path + it).copyTo(File(kept, DB_NAME + it)) }
            } finally {
                db.endTransaction()
            }
        }
        listOf("", "-journal", "-wal", "-shm").forEach { File(file.path + it).delete() }
        listOf("", "-journal").forEach { File(kept, DB_NAME + it).copyTo(File(file.path + it)) }
        assertTrue("a journal to replay", File("${file.path}-journal").length() > 0)
    }

    private fun oldRows(): Long = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use {
        it.rawQuery("SELECT count(*) FROM filler WHERE v = 'old'", null).use { cursor -> cursor.moveToFirst(); cursor.getLong(0) }
    }

    /** 4a. Not noted: opened for writing, the journal is rolled back. */
    @Test
    fun anOldJournalIsRolledBackByTheOpening() {
        hotJournal()
        DriverFactory(context, DB_NAME).createDriver().use { it.touch() }
        assertEquals(3_000L, oldRows())
    }

    /** 4b. Noted: the read-only check meets the journal first, which it cannot roll back; the database is whole all the same. */
    @Test
    fun anOldJournalDoesNotMakeANotedWholeDatabaseDamaged() {
        hotJournal()
        note.createNewFile()
        DriverFactory(context, DB_NAME).createDriver().use { it.touch() }
        assertEquals(3_000L, oldRows())
        assertFalse(note.exists())
    }

    private companion object {
        const val DB_NAME = "damaged-instrumented-test.db"
    }
}
