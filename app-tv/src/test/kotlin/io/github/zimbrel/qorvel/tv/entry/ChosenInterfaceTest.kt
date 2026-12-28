package io.github.zimbrel.qorvel.tv.entry

import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.device.AppInterface
import io.github.zimbrel.qorvel.core.device.InterfaceSetting
import io.github.zimbrel.qorvel.core.device.InterfaceState
import io.github.zimbrel.qorvel.core.device.InterfaceTrial
import io.github.zimbrel.qorvel.tv.MainActivity
import io.github.zimbrel.qorvel.tv.QorvelApplication
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Deferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** What a choice of the settings makes of the app on a TV: written first, then the app opened anew where the interface is another one. */
@RunWith(RobolectricTestRunner::class)
@Config(application = ChosenInterfaceTest.OnATv::class)
class ChosenInterfaceTest {
    class OnATv : PlainQorvelApplication() {
        override fun onCreate() {
            shadowOf(packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
            super.onCreate()
        }
    }

    private val app: QorvelApplication = ApplicationProvider.getApplicationContext()
    private val kept get() = InterfacePrefs(app).load()

    private fun <T> Deferred<T>.end(): T {
        await { isCompleted }
        return getCompleted()
    }

    private fun await(condition: () -> Boolean) {
        repeat(1_000) {
            ShadowLooper.idleMainLooper(20, TimeUnit.MILLISECONDS)
            if (condition()) return
            Thread.sleep(10)
        }
        throw AssertionError("never")
    }

    @Test
    fun anotherInterfaceIsWrittenAsATrialThenTheAppIsOpenedAnew() {
        Robolectric.buildActivity(MainActivity::class.java).setup()
        assertEquals(SettingEnd.DONE, app.graph.chooseInterface(AppInterface.TOUCH).end())
        assertEquals(InterfaceState(AppInterface.TV, trial = InterfaceTrial(AppInterface.TOUCH)), kept)
        var asked: Intent? = null
        await { asked = asked ?: shadowOf(app).nextStartedActivity; asked != null }
        assertEquals(RestartActivity::class.java.name, asked?.component?.className)
    }

    @Test
    fun theSameInterfaceIsWrittenAndNothingStartsAgain() {
        Robolectric.buildActivity(MainActivity::class.java).setup()
        val setting = checkNotNull(app.graph.interfaces).setting
        assertEquals(InterfaceSetting(null, AppInterface.TV), setting.value)
        assertEquals(SettingEnd.DONE, app.graph.chooseInterface(AppInterface.TV).end())
        assertEquals(InterfaceState(AppInterface.TV, choice = AppInterface.TV), kept)
        assertEquals("the settings follow", InterfaceSetting(AppInterface.TV, AppInterface.TV), setting.value)

        assertEquals(SettingEnd.DONE, app.graph.chooseInterface(null).end())
        assertEquals(InterfaceState(AppInterface.TV), kept)
        assertEquals(InterfaceSetting(null, AppInterface.TV), setting.value)
        ShadowLooper.idleMainLooper(20, TimeUnit.SECONDS)
        assertNull(shadowOf(app).nextStartedActivity)
        assertTrue(app.graph.inFront.value)
    }
}
