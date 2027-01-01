package io.github.zimbrel.qorvel.tv.update

import android.content.Context
import android.content.IntentFilter
import android.content.ComponentName
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** "Unknown sources": one switch for the device up to API 25, one per app from API 26. */
@RunWith(RobolectricTestRunner::class)
// A bare application: the paths under test need no graph.
@Config(application = android.app.Application::class)
class InstallPermissionTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val permission = AndroidInstallPermission(context)

    private fun declareScreen(action: String, scheme: String? = null) {
        val screen = ComponentName("com.android.settings", "com.android.settings.Screen")
        val manager = shadowOf(context.packageManager)
        manager.addActivityIfNotPresent(screen)
        manager.addIntentFilterForActivity(
            screen,
            IntentFilter(action).apply {
                addCategory("android.intent.category.DEFAULT")
                scheme?.let(::addDataScheme)
            },
        )
    }

    @Test
    @Config(sdk = [24])
    @Suppress("DEPRECATION")
    fun api24ReadsTheSwitchOfTheDevice() {
        assertFalse(permission.granted())
        Settings.Secure.putInt(context.contentResolver, Settings.Secure.INSTALL_NON_MARKET_APPS, 1)
        assertTrue(permission.granted())
        Settings.Secure.putInt(context.contentResolver, Settings.Secure.INSTALL_NON_MARKET_APPS, 0)
        assertFalse(permission.granted())
    }

    @Test
    @Config(sdk = [24])
    fun api24OpensTheSecuritySettings() {
        declareScreen(Settings.ACTION_SECURITY_SETTINGS)
        assertEquals(Settings.ACTION_SECURITY_SETTINGS, permission.settingsIntent()?.action)
    }

    @Test
    @Config(sdk = [26, 34])
    fun fromApi26TheSystemAnswersForThisApp() {
        shadowOf(context.packageManager).setCanRequestPackageInstalls(false)
        assertFalse(permission.granted())
        shadowOf(context.packageManager).setCanRequestPackageInstalls(true)
        assertTrue(permission.granted())
    }

    @Test
    @Config(sdk = [26, 34])
    fun fromApi26TheScreenIsTheOneOfThisApp() {
        declareScreen(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, scheme = "package")
        val intent = checkNotNull(permission.settingsIntent())
        assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, intent.action)
        assertEquals("package:${context.packageName}", intent.dataString)
    }

    @Test
    @Config(sdk = [24, 26, 34])
    fun aDeviceWithoutTheScreenHasNoIntent() {
        assertNull(permission.settingsIntent())
    }
}
