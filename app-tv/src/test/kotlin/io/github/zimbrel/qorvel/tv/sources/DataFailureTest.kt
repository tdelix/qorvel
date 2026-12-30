package io.github.zimbrel.qorvel.tv.sources

import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteFullException
import io.github.zimbrel.qorvel.core.db.SetAsideException
import io.github.zimbrel.qorvel.tv.dataFailure
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class DataFailureTest {

    @Test
    fun aDamagedDatabaseIsToldFromTheOtherFailures() {
        val low = { 0L }
        val enough = { 1L shl 30 }
        val damaged = IllegalStateException(SQLiteDatabaseCorruptException("malformed"))
        assertEquals(DataFailure.DAMAGED, dataFailure(damaged, databaseOpen = false, enough))
        // A full storage damages nothing by itself: freeing some would not help.
        assertEquals(DataFailure.DAMAGED, dataFailure(damaged, databaseOpen = false, low))
        assertEquals(DataFailure.DAMAGED_IN_USE, dataFailure(damaged, databaseOpen = true, enough))
        assertEquals(DataFailure.NOT_SET_ASIDE, dataFailure(SetAsideException(), databaseOpen = false, enough))
        assertEquals(DataFailure.STORAGE_FULL, dataFailure(SQLiteFullException(), databaseOpen = false, enough))
        assertEquals(DataFailure.OTHER, dataFailure(IOException(), databaseOpen = false, enough))
    }
}
