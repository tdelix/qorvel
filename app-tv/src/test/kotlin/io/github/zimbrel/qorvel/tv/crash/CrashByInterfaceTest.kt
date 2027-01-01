package io.github.zimbrel.qorvel.tv.crash

import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.mobile.MobileGraph
import io.github.zimbrel.qorvel.tv.QorvelApplication
import io.github.zimbrel.qorvel.tv.entry.TouchQorvelApplication
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The one app keeps the reports of whichever interface it has. */
@RunWith(RobolectricTestRunner::class)
@Config(application = TouchQorvelApplication::class)
class CrashByInterfaceTest {
    private val app: QorvelApplication = ApplicationProvider.getApplicationContext()
    private val reports = crashReportsOf(app)

    @Before
    fun noneYet() = reports.files().forEach { it.delete() }

    private var graph: MobileGraph? = null

    @After
    fun stop() {
        graph?.data?.close()
    }

    private fun fail() = Thread { error("at http://fictive.invalid/live/someone/1.ts") }.run { start(); join() }

    @Test
    fun aCrashUnderAFingerIsKeptWithWhatTheAppSaid() {
        val made = checkNotNull(app.mobileGraph).also { graph = it }
        made.journal.warn("a guide could not be read: IOException")
        fail()
        val text = reports.files().single().readText()
        assertTrue(text, "a guide could not be read: IOException" in text && "failure: java.lang.IllegalStateException" in text)
        assertFalse(text, "someone" in text)
    }

    /** What ends the app before its first screen is kept too, and opens nothing of it. */
    @Test
    fun aCrashBeforeTheFirstScreenIsKeptAllTheSame() {
        fail()
        val text = reports.files().single().readText()
        assertTrue(text, "journal (0 of 0 lines)" in text)
        assertFalse("no database is opened for it", app.getDatabasePath(DriverFactory.DATABASE_NAME).exists())
    }
}
