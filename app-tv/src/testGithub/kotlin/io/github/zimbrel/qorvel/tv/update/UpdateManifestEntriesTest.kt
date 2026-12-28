package io.github.zimbrel.qorvel.tv.update

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What the in-app update needs of the merged manifest of the GitHub build; the store builds leave it out (StoreBuildTest). */
@RunWith(RobolectricTestRunner::class)
class UpdateManifestEntriesTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun theAppAsksForThePermissionToInstall() {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        assertTrue(android.Manifest.permission.REQUEST_INSTALL_PACKAGES in info.requestedPermissions.orEmpty())
    }

    /** The same application as the store builds. */
    @Test
    fun theApplicationIdIsThatOfEveryFlavour() {
        assertEquals("io.github.zimbrel.qorvel", context.packageName)
    }

    @Test
    fun theStatusReceiverIsClosedToOtherApps() {
        val receiver = ComponentName(context, InstallStatusReceiver::class.java)
        assertFalse(context.packageManager.getReceiverInfo(receiver, 0).exported)
    }
}
