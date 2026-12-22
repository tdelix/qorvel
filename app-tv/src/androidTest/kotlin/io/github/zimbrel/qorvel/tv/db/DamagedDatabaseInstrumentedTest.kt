package io.github.zimbrel.qorvel.tv.db

import android.content.Context
import android.database.sqlite.SQLiteDatabaseCorruptException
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

    private companion object {
        const val DB_NAME = "damaged-instrumented-test.db"
    }
}
