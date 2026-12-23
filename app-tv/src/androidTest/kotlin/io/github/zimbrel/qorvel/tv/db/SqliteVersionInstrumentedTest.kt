package io.github.zimbrel.qorvel.tv.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.sqldelight.db.QueryResult
import io.github.zimbrel.qorvel.core.db.DriverFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Guards what the app relies on in the SQLite of the system: Android 7 (API 24) ships SQLite 3.9, the oldest the app meets;
 * a later Android has a later one, never an earlier. The version read is logged under [TAG]; the CI job copies that line into its summary.
 */
@RunWith(AndroidJUnit4::class)
class SqliteVersionInstrumentedTest {

    @Test
    fun systemSqliteIsNoOlderThanVersion39() {
        val version = SQLiteDatabase.create(null).use { db ->
            db.compileStatement("select sqlite_version()").use { it.simpleQueryForString() }
        }
        Log.i(TAG, "sqlite_version=$version")
        if (Build.VERSION.SDK_INT == API_24) {
            assertTrue("expected SQLite 3.9.x on API 24, got $version", version.startsWith("3.9."))
        } else {
            val (major, minor) = version.split('.').map { it.toInt() }
            assertTrue("expected SQLite 3.9 or later, got $version", major > 3 || (major == 3 && minor >= 9))
        }
    }

    /** Each guide imported replaces another: without it, the file would keep the room of both. */
    @Test
    fun aNewDatabaseGivesBackTheRoomOfWhatIsDeleted() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase(DB_NAME)
        val driver = DriverFactory(context, DB_NAME).createDriver()
        try {
            val mode = driver.executeQuery(null, "PRAGMA auto_vacuum", { QueryResult.Value(if (it.next().value) it.getLong(0) else null) }, 0).value
            assertEquals("1 is FULL", 1L, mode)
        } finally {
            driver.close()
            context.deleteDatabase(DB_NAME)
        }
    }

    private companion object {
        const val DB_NAME = "auto-vacuum-instrumented.db"

        const val TAG = "QorvelSqlite"
        const val API_24 = 24
    }
}
