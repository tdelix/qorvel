package io.github.zimbrel.qorvel.tv.entry

import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.device.AppInterface.TOUCH
import io.github.zimbrel.qorvel.core.device.AppInterface.TV
import io.github.zimbrel.qorvel.core.device.InterfaceState
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What is kept of the interface from one start to the next, and what the first one makes of the device. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class InterfacePrefsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val file = File(context.dataDir, "shared_prefs/interface.xml")
    private val database = context.getDatabasePath(DriverFactory.DATABASE_NAME)

    @Before
    fun aPhoneWithoutTheApp() {
        listOf(PackageManager.FEATURE_TELEPHONY, PackageManager.FEATURE_TOUCHSCREEN).forEach { shadowOf(context.packageManager).setSystemFeature(it, true) }
        assertFalse(database.exists())
    }

    @Test
    fun whatIsSavedIsOnTheDiskAtOnceAndReadBack() {
        val state = InterfaceState(detected = TV).choose(TOUCH).atStart()
        assertTrue(InterfacePrefs(context).save(state))
        assertTrue("written before anything goes on", "touch" in file.readText())
        assertEquals(state, InterfacePrefs(context).load())

        InterfacePrefs(context).save(state.giveUp())
        assertEquals("nothing is left of the trial", InterfaceState(detected = TV), InterfacePrefs(context).load())
    }

    @Test
    fun aNewDeviceIsRecognisedOnceAndNeverAgain() {
        assertEquals(TOUCH, InterfacePrefs(context).startRecognised().opened)
        assertEquals(InterfaceState(detected = TOUCH), InterfacePrefs(context).load())

        shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)

        assertEquals(TOUCH, InterfacePrefs(context).startRecognised { error("asked again") }.opened)
    }

    /** The database is seen by its file: this one could not be opened. */
    @Test
    fun theAppThatWasAlreadyThereStaysThatOfTheTv() {
        checkNotNull(database.parentFile).mkdirs()
        database.writeText("no database")

        assertEquals(TV, InterfacePrefs(context).startRecognised { error("not to be asked") }.opened)

        assertEquals(InterfaceState(detected = TV), InterfacePrefs(context).load())
        assertEquals("no database", database.readText())
    }

    @Test
    fun aChoiceAlreadyMadeGoesBeforeTheDatabase() {
        checkNotNull(database.parentFile).mkdirs()
        database.writeText("")
        InterfacePrefs(context).save(InterfaceState(choice = TOUCH))
        assertEquals(TOUCH, InterfacePrefs(context).startRecognised().opened)
    }

    @Test
    fun aDeviceThatOnlyTheUserCanTellKeepsNothingAndIsAskedAgain() {
        assertNull(InterfacePrefs(context).startRecognised { null }.opened)
        assertEquals(InterfaceState(), InterfacePrefs(context).load())
        assertEquals(TOUCH, InterfacePrefs(context).startRecognised { TOUCH }.opened)
    }

    @Test
    fun aTrialIsHadOnceFromOneStartToTheNext() {
        InterfacePrefs(context).save(InterfaceState(detected = TV).choose(TOUCH))
        assertEquals(listOf(TOUCH, TV), List(2) { InterfacePrefs(context).startRecognised().opened })
    }
}
