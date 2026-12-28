package io.github.zimbrel.qorvel.tv.store

import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.tv.BuildInfo
import io.github.zimbrel.qorvel.tv.Distribution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.Properties

/** A build its store updates (amazon, fdroid): nothing of the in-app update, neither in its manifest nor in its code. */
@RunWith(RobolectricTestRunner::class)
class StoreBuildTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun theAppDoesNotAskForThePermissionToInstall() {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS or PackageManager.GET_RECEIVERS)
        assertFalse(android.Manifest.permission.REQUEST_INSTALL_PACKAGES in info.requestedPermissions.orEmpty())
        assertFalse(info.receivers.orEmpty().any { it.name.endsWith(".InstallStatusReceiver") })
    }

    /** The manifest Gradle merged for this variant, as the store receives it: no permission, no query of its screen, no receiver. */
    @Test
    fun theMergedManifestHasNothingOfTheUpdate() {
        val manifest = mergedManifest().readText()
        listOf("REQUEST_INSTALL_PACKAGES", "MANAGE_UNKNOWN_APP_SOURCES", "InstallStatusReceiver").forEach {
            assertFalse("$it in the merged manifest", it in manifest)
        }
    }

    /** F-Droid does not take an app able to fetch code outside its repository: the classes are absent, not only unused. */
    @Test
    fun noClassDownloadsNorInstallsAnApk() {
        listOf("UpdateDownloader", "AndroidApkInspector", "SessionInstaller", "InstallStatusReceiver", "AndroidInstallPermission", "GitHubSelfUpdate")
            .forEach { name ->
                val found = runCatching { Class.forName("io.github.zimbrel.qorvel.tv.update.$name") }.isSuccess
                assertFalse("$name is in the build", found)
            }
    }

    /** The same application as the GitHub build: going from one to the other is an uninstallation, never a second app. */
    @Test
    fun theApplicationIdIsThatOfEveryFlavour() {
        assertEquals("io.github.zimbrel.qorvel", context.packageName)
    }

    /** Neither GitHub nor the test channel: the build knows no address to ask for an update. */
    @Test
    fun theBuildKnowsNoUpdateAddress() {
        assertNull(Distribution.updateApiUrl)
        val constants = BuildInfo::class.java.declaredFields.map { it.name }
        assertTrue("BUILD_TIME_EPOCH_SECONDS" in constants)
        assertFalse("UPDATE_API_URL" in constants)
    }

    private fun mergedManifest(): File {
        val config = checkNotNull(javaClass.classLoader?.getResourceAsStream(TEST_CONFIG)) { "$TEST_CONFIG missing" }
        val path = Properties().apply { config.use { load(it) } }.getProperty("android_merged_manifest")
        return File(checkNotNull(path) { "no merged manifest in $TEST_CONFIG" })
    }

    private companion object {
        /** Written by the Android Gradle plugin for the unit tests that include the Android resources. */
        const val TEST_CONFIG = "com/android/tools/test_config.properties"
    }
}
