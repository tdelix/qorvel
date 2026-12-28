package io.github.zimbrel.qorvel.tv.entry

import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.device.AppInterface
import io.github.zimbrel.qorvel.core.device.InterfaceState
import io.github.zimbrel.qorvel.tv.QorvelApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The emulators are phones, on which the TV is tried and measured too. */
@RunWith(RobolectricTestRunner::class)
@Config(application = ForcedInterfaceTest.Forced::class)
class ForcedInterfaceTest {
    class Forced : PlainQorvelApplication() {
        override fun onCreate() {
            Settings.Global.putString(contentResolver, "qorvel_interface", "touch")
            super.onCreate()
        }
    }

    private val app: QorvelApplication = ApplicationProvider.getApplicationContext()

    @Test
    fun aBuildThatIsNotPublishedOpensWhatItIsToldTo() {
        assertTrue(runCatching { app.graph }.isFailure)
        assertEquals("nothing is kept of it", InterfaceState(), InterfacePrefs(app).load())
    }

    @Test
    fun anythingElseForcesNothing() {
        assertEquals(AppInterface.TOUCH, forcedInterface(app))
        Settings.Global.putString(app.contentResolver, "qorvel_interface", "tv")
        assertEquals(AppInterface.TV, forcedInterface(app))
        Settings.Global.putString(app.contentResolver, "qorvel_interface", "phone")
        assertNull(forcedInterface(app))
    }
}
