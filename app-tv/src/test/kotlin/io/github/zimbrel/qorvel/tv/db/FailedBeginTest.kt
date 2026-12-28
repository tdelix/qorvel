package io.github.zimbrel.qorvel.tv.db

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.db.createDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * The driver of SQLDelight notes a transaction on the thread before it opens the database and begins it: one that fails to begin is never
 * ended, and the transactions that follow on that thread take it for the one they are in.
 */
@RunWith(RobolectricTestRunner::class)
class FailedBeginTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val file = context.getDatabasePath(DB_NAME)

    private class Stop : RuntimeException()

    /** The first transaction cannot open the file; the file is then as it should be, and the thread goes on. */
    @Test
    fun aTransactionAfterOneThatFailedToBeginIsAtomicAndTellsWhenItEnds() {
        file.damage()
        val driver = DriverFactory(context, DB_NAME).createDriver()
        val queries = createDatabase(driver).deviceSettingQueries
        assertThrows(Exception::class.java) { queries.transaction { } }
        file.parentFile!!.listFiles().orEmpty().filter { it.name.startsWith(DB_NAME) }.forEach(File::delete)

        assertThrows(Stop::class.java) {
            queries.transaction {
                queries.replace("kept", "no", 5)
                throw Stop()
            }
        }
        assertNull("rolled back with its transaction", queries.selectByKey("kept").executeAsOneOrNull())

        var told = false
        queries.transaction {
            queries.replace("kept", "yes", 5)
            afterCommit { told = true }
        }
        assertTrue("told once it is committed", told)
        assertEquals("yes", queries.selectByKey("kept").executeAsOne().value_)
        assertFalse(File("${file.path}.damaged").exists())
        driver.close()
    }

    private companion object {
        const val DB_NAME = "failed-begin-test.db"
    }
}
