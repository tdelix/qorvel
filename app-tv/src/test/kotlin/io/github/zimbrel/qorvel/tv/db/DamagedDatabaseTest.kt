package io.github.zimbrel.qorvel.tv.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import androidx.test.core.app.ApplicationProvider
import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.DriverFactory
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

    private companion object {
        const val DB_NAME = "damaged-test.db"
    }
}
