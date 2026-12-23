package io.github.zimbrel.qorvel.tv.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import androidx.test.core.app.ApplicationProvider
import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths
import kotlin.time.Clock

/** No damage makes the app delete its database, whether it keeps it from opening or not. */
@RunWith(RobolectricTestRunner::class)
class DamagedDatabaseTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val file = context.getDatabasePath(DB_NAME)
    private val aside = File(file.parentFile, "$DB_NAME.aside")

    private fun <T> open(use: (DeviceSettingStore) -> T): T {
        val driver: SqlDriver = DriverFactory(context, DB_NAME).createDriver()
        return try {
            use(DeviceSettingStore(createDatabase(driver), Clock.System))
        } finally {
            driver.close()
        }
    }

    private fun assertDamaged(use: (DeviceSettingStore) -> Any?) {
        assertThrows(SQLiteDatabaseCorruptException::class.java) { open(use) }
    }

    /** Android deletes a file it cannot read, and makes an empty one in its place: the user would lose all without a word. */
    @Test
    fun aDamagedFileFailsToOpenAndIsLeftAsItIs() {
        file.damage()
        val damaged = file.readBytes()

        // The second time as the first: trying again is no consent.
        repeat(2) {
            assertDamaged { it.get("key") }
            assertArrayEquals(damaged, file.readBytes())
        }
    }

    /** One setting, in a damaged table, and one profile, in a sound one. */
    private fun fillThenDamage() {
        val driver = DriverFactory(context, DB_NAME).createDriver()
        ProfileStore(createDatabase(driver), Clock.System).ensureDefault()
        driver.close()
        open { it.put("key", "value") }
        file.damageTable("device_setting")
    }

    private fun profilesIn(database: File): Int =
        SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.rawQuery("SELECT count(*) FROM profile", null).use { it.moveToFirst(); it.getInt(0) }
        }

    @Test
    fun aDamageFoundInUseDeletesNothingAndIsToldAtTheNextOpening() {
        fillThenDamage()

        assertDamaged { it.get("key") }
        assertEquals(1, profilesIn(file))

        // This opening reads nothing of the damaged table.
        assertDamaged { }
        assertEquals(1, profilesIn(file))
    }

    /** A bad read is not always a bad file. */
    @Test
    fun aDatabaseFoundWholeAfterAllOpensAgain() {
        open { it.put("key", "value") }
        val whole = file.readBytes()
        file.damageTable("device_setting")
        assertDamaged { it.get("key") }

        file.writeBytes(whole)

        assertEquals("value", open { it.get("key") })
        // Checked once: its next damage is found where it is.
        file.damageTable("device_setting")
        open { }
    }

    @Test
    fun theDatabaseSetAsideIsKeptAndAnEmptyOneOpens() {
        fillThenDamage()
        assertDamaged { it.get("key") }

        DriverFactory(context, DB_NAME).setAside()

        assertEquals(1, profilesIn(File(aside, DB_NAME)))
        assertEquals(null, open { it.get("key") })
        assertEquals(0, profilesIn(file))
    }

    /** It holds encrypted secrets: in the private folder of the databases, which no backup takes. */
    @Test
    fun theCopyStaysInTheFolderOfTheDatabases() {
        file.damage()

        DriverFactory(context, DB_NAME).setAside()

        assertTrue(aside.isDirectory)
        assertEquals(File(context.applicationInfo.dataDir, "databases").canonicalFile, aside.canonicalFile.parentFile)
        assertFalse(file.exists())
    }

    private val note = File("${file.path}.damaged")

    /** The database as version 1 of the app left it, one setting in it. */
    private fun fillVersionOne() {
        file.parentFile!!.mkdirs()
        File("../core/src/commonMain/sqldelight/databases/1.db").copyTo(file, overwrite = true)
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.version = 1
            it.execSQL("INSERT INTO device_setting VALUES ('key', 'value', 5)")
        }
    }

    private fun version(): Int = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { it.version }

    @Test
    fun aDatabaseNotedAsDamagedAndFoundWholeIsMigrated() {
        fillVersionOne()
        note.createNewFile()

        assertEquals("value", open { it.get("key") })

        assertEquals(QorvelDatabase.Schema.version.toInt(), version())
        assertFalse(note.exists())
    }

    /** What a migration writes in a damaged file cannot be taken back. */
    @Test
    fun aDatabaseNotedAsDamagedIsReadThroughBeforeItIsMigrated() {
        fillVersionOne()
        file.damageTable("device_setting")
        note.createNewFile()
        val before = file.readBytes()

        repeat(2) { assertDamaged { } }

        assertArrayEquals(before, file.readBytes())
        assertEquals(1, version())
        assertTrue(note.exists())
    }

    /** Leaves the files as an app killed in the middle of a transaction does: what it wrote is in the database, what was there in the journal. */
    private fun cutShort(statement: String) {
        val kept = File(file.parentFile, "$DB_NAME.kept").apply { mkdirs() }
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.rawQuery("PRAGMA journal_mode = DELETE", null).use { it.moveToFirst() }
            // What it writes goes to the file before it ends.
            db.execSQL("PRAGMA cache_size = 5")
            db.beginTransaction()
            db.execSQL(statement)
            listOf("", "-journal").forEach { File(file.path + it).copyTo(File(kept, DB_NAME + it)) }
            db.endTransaction()
        }
        listOf("", "-journal").forEach { File(kept, DB_NAME + it).copyTo(File(file.path + it), overwrite = true) }
        kept.deleteRecursively()
        assertTrue("a journal to roll back", File("${file.path}-journal").length() > 0)
    }

    /** Nothing reads it before the journal is rolled back, which a database opened for reading alone cannot do. */
    @Test
    fun aTransactionCutShortIsNoDamage() {
        fillVersionOne()
        cutShort(WRITES_A_LOT)
        note.createNewFile()

        assertEquals("value", open { it.get("key") })

        assertEquals(QorvelDatabase.Schema.version.toInt(), version())
        assertFalse(note.exists())
    }

    @Test
    fun aDamagedDatabaseWithATransactionCutShortIsNotMigratedEither() {
        fillVersionOne()
        file.damageTable("device_setting")
        cutShort("CREATE TABLE written AS WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 3000) SELECT hex(zeroblob(50)) AS v FROM n")
        note.createNewFile()

        repeat(2) { assertDamaged { } }

        assertEquals(1, version())
        assertTrue(note.exists())
    }

    /** Reading it through at each opening would take too long: its damage is found where it is. */
    @Test
    fun aDamageThatIsNotNotedStopsNoMigration() {
        fillVersionOne()
        file.damageTable("device_setting")

        assertDamaged { it.get("key") }

        assertEquals(QorvelDatabase.Schema.version.toInt(), version())
        assertTrue(note.exists())
    }

    /** The app was killed between the two: the database is apart, its damage still noted. */
    @Test
    fun aDamageNotedOfADatabaseThatIsGoneKeepsNothingFromOpening() {
        file.parentFile!!.mkdirs()
        note.createNewFile()

        assertEquals(null, open { it.get("key") })

        assertFalse(note.exists())
    }

    @Test
    fun aDamageThatCannotBeNotedIsSaid() {
        fillThenDamage()
        // It leads nowhere: no file is made there.
        Files.createSymbolicLink(note.toPath(), Paths.get(file.parent, "nowhere", "note"))
        val said = mutableListOf<String>()
        val driver = DriverFactory(context, DB_NAME) { said += it }.createDriver()

        assertThrows(SQLiteDatabaseCorruptException::class.java) { DeviceSettingStore(createDatabase(driver), Clock.System).get("key") }

        driver.close()
        assertEquals(listOf("a damage of the database could not be noted"), said.distinct())
    }

    private companion object {
        const val DB_NAME = "damaged-test.db"
        const val WRITES_A_LOT = "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 3000) " +
            "REPLACE INTO device_setting SELECT CASE i WHEN 1 THEN 'key' ELSE 'fictive ' || i END, hex(zeroblob(50)), 6 FROM n"
    }
}
