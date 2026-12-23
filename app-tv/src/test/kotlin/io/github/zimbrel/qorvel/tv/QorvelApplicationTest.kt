package io.github.zimbrel.qorvel.tv

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.profile.DEFAULT_PROFILE_NAME
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** The graph the application assembles, the app's only assembly point. */
@RunWith(RobolectricTestRunner::class)
class QorvelApplicationTest {

    private val app: QorvelApplication = ApplicationProvider.getApplicationContext()

    @Test
    fun startupOpensTheDatabaseWithTheDefaultProfile() = runBlocking {
        val profiles = app.graph.database.await().profileQueries.selectAll().executeAsList()
        assertEquals(listOf(DEFAULT_PROFILE_NAME), profiles.map { it.name })
    }

    @Test
    fun graphCarriesTheBuildTime() {
        assertEquals(BuildInfo.BUILD_TIME_EPOCH_SECONDS, app.graph.buildTime.epochSeconds)
    }

    /**
     * Nothing of the app runs without its screen: no service, no receiver but that of its updates, nothing started with the device.
     * Another app may use the same accounts meanwhile.
     */
    @Test
    fun nothingRunsTheAppBehindItsScreen() {
        val flags = PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or PackageManager.GET_PERMISSIONS
        val info = app.packageManager.getPackageInfo(app.packageName, flags)

        assertEquals("services", emptyList<String>(), info.services.orEmpty().map { it.name })
        info.receivers.orEmpty().filter { it.exported }.forEach { receiver ->
            assertTrue("${receiver.name} is open to anyone", receiver.permission != null)
        }
        assertFalse(info.requestedPermissions.orEmpty().any { it == "android.permission.RECEIVE_BOOT_COMPLETED" })
        val started = app.packageManager.queryBroadcastReceivers(Intent(Intent.ACTION_BOOT_COMPLETED).setPackage(app.packageName), 0)
        assertEquals(emptyList<Any>(), started)
        assertEquals("tasks left to the system", emptyList<JobInfo>(), app.getSystemService(JobScheduler::class.java).allPendingJobs)
    }

    /** An update must not leave the tasks of the version before: they would run behind the screen. */
    @Test
    fun theTasksAFormerVersionLeftAreCancelled() {
        val scheduler = app.getSystemService(JobScheduler::class.java)
        scheduler.schedule(JobInfo.Builder(6, ComponentName(app.packageName, "androidx.work.impl.background.systemjob.SystemJobService")).build())
        val kept = File(app.noBackupFilesDir, QorvelApplication.FORMER_TASKS_DATABASE)
        SQLiteDatabase.openOrCreateDatabase(kept, null).close()
        File(kept.path + "-wal").writeText("")
        app.openOrCreateDatabase(QorvelApplication.FORMER_TASKS_DATABASE, 0, null).close()

        app.forgetFormerTasks()

        assertEquals(emptyList<JobInfo>(), scheduler.allPendingJobs)
        assertFalse("from Android 6 on", kept.exists() || File(kept.path + "-wal").exists())
        assertFalse("before", app.getDatabasePath(QorvelApplication.FORMER_TASKS_DATABASE).exists())
    }
}
