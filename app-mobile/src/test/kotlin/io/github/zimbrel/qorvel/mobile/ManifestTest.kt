package io.github.zimbrel.qorvel.mobile

import android.content.ComponentName
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the manifest promises: one activity that survives a turn, and nothing that reaches beyond the app. */
@RunWith(RobolectricTestRunner::class)
@Config(application = ManifestTest.PlainApplication::class)
class ManifestTest {
    /** The application without the TLS provider, whose native library the JVM does not have. */
    class PlainApplication : MobileApplication() {
        override fun installTlsProvider() = Unit
    }

    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test
    fun theApplicationHasItsOwnIdentifier() {
        assertEquals("io.github.zimbrel.qorvel.mobile", context.packageName)
    }

    @Test
    fun theActivityIsNotMadeAnewByATurnOrAResize() {
        val info = context.packageManager.getActivityInfo(ComponentName(context, MainActivity::class.java), PackageManager.GET_META_DATA)
        listOf(ActivityInfo.CONFIG_ORIENTATION, ActivityInfo.CONFIG_SCREEN_SIZE, ActivityInfo.CONFIG_SMALLEST_SCREEN_SIZE, ActivityInfo.CONFIG_SCREEN_LAYOUT)
            .forEach { assertTrue("the activity handles $it itself", info.configChanges and it != 0) }
    }

    @Test
    fun theOnlyPermissionIsTheNetworkAndTheOnlyServiceIsNone() {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS or PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS)
        // The one AndroidX adds for its own receivers is no reach beyond the app.
        val asked = info.requestedPermissions.orEmpty().filterNot { it.endsWith("DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION") }
        // The network, and what the players bring to read it and to keep the device awake while a channel plays.
        val allowed = setOf("android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE", "android.permission.WAKE_LOCK")
        assertTrue("asked: $asked", asked.toSet() == allowed || allowed.containsAll(asked))
        assertTrue(asked.contains("android.permission.INTERNET"))
        val components = info.services.orEmpty().map { it.name } + info.receivers.orEmpty().map { it.name } + info.providers.orEmpty().map { it.name }
        // Nothing of the app runs in the background: what is there comes with a library, and none is exported.
        assertTrue("components: $components", components.all { it.startsWith("androidx.") })
        assertTrue(info.services.orEmpty().none { it.exported } && info.receivers.orEmpty().none { it.exported } && info.providers.orEmpty().none { it.exported })
    }
}
