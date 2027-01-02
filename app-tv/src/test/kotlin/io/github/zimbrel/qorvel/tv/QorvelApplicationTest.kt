package io.github.zimbrel.qorvel.tv

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.classify.AdultDetector
import io.github.zimbrel.qorvel.core.classify.AdultDictionary
import io.github.zimbrel.qorvel.core.db.EffectiveListStore
import io.github.zimbrel.qorvel.tv.entry.TouchQorvelApplication
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.movies.MovieShelf
import io.github.zimbrel.qorvel.tv.movies.itemToPlay
import io.github.zimbrel.qorvel.tv.player.KeptName
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okio.Buffer
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import io.github.zimbrel.qorvel.core.profile.DEFAULT_PROFILE_NAME
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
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

    /** Android asking for room takes the posters out of memory, which the disk gives back; the logos stay. */
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun theMemoryOfThePostersGoesWhenAndroidAsksForRoom() = runBlocking {
        val picture = ByteArrayOutputStream().also {
            Bitmap.createBitmap(200, 300, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.DKGRAY) }.compress(Bitmap.CompressFormat.JPEG, 80, it)
        }.toByteArray()
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse.Builder().addHeader("Content-Type", "image/jpeg").body(Buffer().write(picture)).build())
            val poster = checkNotNull(Logo.of(server.url("/poster.jpg").toString()))
            val posters = app.graph.posters()
            assertNotNull("loaded", posters.load(poster, 100))
            assertNotNull("in memory once read", posters.cached(poster, 100))
            server.enqueue(MockResponse.Builder().addHeader("Content-Type", "image/jpeg").body(Buffer().write(picture)).build())
            val logo = checkNotNull(Logo.of(server.url("/logo.jpg").toString()))
            val logos = app.graph.logos()
            assertNotNull(logos.load(logo, 44))

            app.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)

            assertNull("given back", posters.cached(poster, 100))
            assertNotNull("the logos stay", logos.cached(logo, 44))
            assertNotNull("the disk has it", posters.load(poster, 100))
            assertEquals("and asks nothing more", 2, server.requestCount)
        }
    }

    /** Android asking for room takes from memory the lists that no screen shows, those of the interface of a finger too. */
    @Test
    @Config(application = TouchQorvelApplication::class)
    fun theListsNoScreenShowsGoOnAPhoneWhenAndroidAsksForRoom() = checkGivenBack { checkNotNull(app.mobileGraph).data.effectiveLists }

    /** What [opened] keeps beside the list a screen shows goes when Android asks for room. */
    private fun checkGivenBack(opened: () -> Opening<EffectiveListStore>) = runBlocking {
        val lists = opened().await()
        // Nothing keeps any as long as the sources have one list together.
        @Suppress("UNCHECKED_CAST")
        val kept = EffectiveListStore::class.java.getDeclaredField("beside").apply { isAccessible = true }.get(lists) as MutableStateFlow<Map<Any, Any>>
        kept.value = mapOf("list" to "lines")

        app.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)

        withTimeout(10.seconds) { kept.first { it.isEmpty() } }
        Unit
    }

    /** Android asking for room takes from memory the lists that no screen shows, which are read again. */
    @Test
    fun theListsNoScreenShowsGoWhenAndroidAsksForRoom() = checkGivenBack { app.graph.effectiveLists }

    /** The movie that is to play has the memory: the posters go before its address is asked for, and come again from the disk. */
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun theMemoryOfThePostersGoesToTheMovieThatIsToPlay() = runBlocking {
        val picture = ByteArrayOutputStream().also {
            Bitmap.createBitmap(200, 300, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.DKGRAY) }.compress(Bitmap.CompressFormat.JPEG, 80, it)
        }.toByteArray()
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse.Builder().addHeader("Content-Type", "image/jpeg").body(Buffer().write(picture)).build())
            val poster = checkNotNull(Logo.of(server.url("/poster.jpg").toString()))
            val posters = app.graph.posters()
            assertNotNull(posters.load(poster, 100))
            assertNotNull(posters.cached(poster, 100))

            val shelf = MovieShelf(isRestricted = false, showsAdults = false, detector = AdultDetector(AdultDictionary(version = 1, words = emptyList(), stems = emptyList())))
            runCatching { itemToPlay(app.graph, shelf, 0, KeptName("source", "movie 1")) { error("no address asked for here") } }

            assertNull("given back", posters.cached(poster, 100))
            assertNotNull("the disk has it", posters.load(poster, 100))
            assertEquals(1, server.requestCount)
        }
    }
}
