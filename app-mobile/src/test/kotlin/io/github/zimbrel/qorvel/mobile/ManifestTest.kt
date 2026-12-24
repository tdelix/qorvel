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

/** What the manifest promises of the app and its one activity; [MergedManifestTest] has what the libraries add to it. */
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
    fun theOneActivityMayGoOnInTheSmallWindowOfTheSystem() {
        val info = context.packageManager.getActivityInfo(ComponentName(context, MainActivity::class.java), 0)
        // ActivityInfo.FLAG_SUPPORTS_PICTURE_IN_PICTURE, which the SDK does not show.
        assertTrue("it may open", info.flags and 0x400000 != 0)
        assertEquals("a second activity would play beside the first", ActivityInfo.LAUNCH_SINGLE_TASK, info.launchMode)
    }
}
