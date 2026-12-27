package io.github.zimbrel.qorvel.tv.entry

import android.app.Activity
import android.content.ComponentCallbacks2
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.device.AppInterface
import io.github.zimbrel.qorvel.core.device.InterfaceState
import io.github.zimbrel.qorvel.tv.MainActivity
import io.github.zimbrel.qorvel.tv.QorvelApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import io.github.zimbrel.qorvel.mobile.MainActivity as TouchActivity

/** The app as shipped, without the TLS provider, whose native library the JVM does not have. */
open class PlainQorvelApplication : QorvelApplication() {
    override fun installTlsProvider() = Unit
    override val runsRenderBench: Boolean = false

    override fun onTerminate() {
        runCatching { graph }.getOrNull()?.close()
        super.onTerminate()
    }
}

/** The same on a device already known for a TV. */
open class TvQorvelApplication : PlainQorvelApplication() {
    override fun onCreate() {
        InterfacePrefs(this).save(InterfaceState(detected = AppInterface.TV))
        super.onCreate()
    }
}

/** The same on a device whose user chose the interface of a finger. */
open class TouchQorvelApplication : PlainQorvelApplication() {
    override fun onCreate() {
        InterfacePrefs(this).save(InterfaceState(choice = AppInterface.TOUCH))
        super.onCreate()
    }
}

/** The same, whose releases are read from the server of the test. */
class TouchReleasesApplication : TouchQorvelApplication() {
    public override var updateApiUrl: String? = null
}

/** The same on a device whose user just chose the other interface: the process may start for something else than a screen. */
class TryingQorvelApplication : PlainQorvelApplication() {
    override fun onCreate() {
        InterfacePrefs(this).save(InterfaceState(detected = AppInterface.TV).choose(AppInterface.TOUCH))
        super.onCreate()
    }
}

/** The one icon opens the interface of the device, over the one graph of that interface: two would open one database, and two streams. */
@RunWith(RobolectricTestRunner::class)
@Config(application = TvQorvelApplication::class)
class OpenedInterfaceTest {
    private val app: QorvelApplication = ApplicationProvider.getApplicationContext()
    private val database get() = app.getDatabasePath(DriverFactory.DATABASE_NAME)

    private fun asked(): Intent? = shadowOf(app).nextStartedActivity

    @Test
    @Config(application = TouchQorvelApplication::class)
    fun theInterfaceOfAFingerHasNothingOfTheTv() {
        assertTrue("no graph of the TV", runCatching { app.graph }.isFailure)
        assertFalse("nothing opened the database yet", database.exists())
        app.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)

        val entry = Robolectric.buildActivity(MainActivity::class.java).create().get()

        assertEquals(TouchActivity::class.java.name, asked()?.component?.className)
        assertTrue("it is over before it draws anything", entry.isFinishing)
        assertNull("one screen alone", asked())
        assertTrue(runCatching { app.graph }.isFailure)
    }

    @Test
    fun theInterfaceOfTheTvHasNothingOfThatOfAFinger() {
        assertTrue(runCatching { app.graph }.isSuccess)
        assertNull(app.mobileGraph)
        val entry = Robolectric.buildActivity(MainActivity::class.java).create().get()
        assertFalse(entry.isFinishing)
        assertNull("no other screen is asked for", asked())
    }

    /** A broadcast or a task may start the process: nobody sees the interface to be tried, whose one start is not taken. */
    @Test
    @Config(application = TryingQorvelApplication::class)
    fun aProcessWithoutAScreenTakesNoStartOfATrial() {
        assertFalse("the trial is not begun", InterfacePrefs(app).load().isTried)
        assertNull(app.mobileGraph)
        assertNull(app.tvGraph)
        assertFalse(database.exists())
    }

    /** The system makes again the screens of a process it ended: the interface may have changed meanwhile. */
    @Test
    fun aScreenOfAFingerFoundAgainOnTheTvLeadsToTheEntry() {
        val left: Activity = Robolectric.buildActivity(TouchActivity::class.java).create().get()
        assertTrue(left.isFinishing)
        assertEquals(MainActivity::class.java.name, asked()?.component?.className)
        assertNull(app.mobileGraph)
    }
}
