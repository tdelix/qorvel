package io.github.zimbrel.qorvel.tv

import android.app.Application
import android.app.job.JobScheduler
import android.content.ComponentCallbacks2
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import androidx.annotation.VisibleForTesting
import io.github.zimbrel.qorvel.tv.crash.CrashHandler
import io.github.zimbrel.qorvel.tv.crash.CrashReports
import io.github.zimbrel.qorvel.tv.device.JankWatch
import io.github.zimbrel.qorvel.tv.update.versionCodeOf
import io.github.zimbrel.qorvel.tv.work.RefreshTasks
import io.github.zimbrel.qorvel.tv.work.Refreshed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import org.conscrypt.Conscrypt
import java.io.File
import java.security.Security
import kotlin.time.Clock
import kotlin.time.Instant

open class QorvelApplication : Application() {

    /** The app's dependencies; the only place they are assembled. */
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        keepCrashReports()
        forgetFormerTasks()
        installTlsProvider()
        graph = AppGraph(
            context = this,
            ioDispatcher = Dispatchers.IO,
            clock = Clock.System,
            buildTime = Instant.fromEpochSeconds(BuildInfo.BUILD_TIME_EPOCH_SECONDS),
            updateApiUrl = { updateApiUrl },
            refreshTasks = ::refreshTasks,
            startsInFront = startsInFront,
        )
        graph.start()
        if (!runsRenderBench) graph.preparation.finish() else watchFrames()
    }

    /** Android asks for room: the posters give back their memory, the disk has them again; the logos stay. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && ::graph.isInitialized) graph.clearPosters()
    }

    /**
     * A failure that ends a thread leaves a report in a file of the app, before the system's own handler ends the process. It is read by
     * hand and never sent.
     */
    private fun keepCrashReports() {
        CrashHandler.install(
            reports = CrashReports.of(this),
            journal = { if (::graph.isInitialized) graph.journal else null },
            clock = Clock.System,
            app = {
                val info = packageManager.getPackageInfo(packageName, 0)
                "${info.versionName} (${versionCodeOf(info, Build.VERSION.SDK_INT)})"
            },
            level = { if (::graph.isInitialized) graph.lastRenderLevel?.code else null },
            device = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}",
        )
    }

    /** Measures the frames of the screen in front, while that is wanted, to propose a lighter level when they stutter. */
    private fun watchFrames() {
        val watch = JankWatch(graph.levelProposals)
        registerActivityLifecycleCallbacks(watch)
        MainScope().launch { graph.levelProposals.wanted.collect { watch.refresh() } }
    }

    /**
     * Nothing runs in the background: the tasks a former version left to the system, which would ask the providers behind another
     * app, are cancelled, and its database of them goes.
     */
    @VisibleForTesting
    internal fun forgetFormerTasks() {
        getSystemService(JobScheduler::class.java)?.cancelAll()
        // Kept apart from the backups from Android 6 on, with the databases before.
        SQLiteDatabase.deleteDatabase(File(noBackupFilesDir, FORMER_TASKS_DATABASE))
        deleteDatabase(FORMER_TASKS_DATABASE)
    }

    /** Where [graph] plans its refreshes: null for this process, nowhere for the Robolectric tests. */
    protected open fun refreshTasks(context: Context, kind: Refreshed): RefreshTasks? = null

    /** Whether the app counts as in front before its screen says so: not here, where the process may start without one. */
    protected open val startsInFront: Boolean = false

    /** Whether the app prepares itself at its first launch (hardware bench); off for the Robolectric tests of the screens behind it. */
    open val runsRenderBench: Boolean = true

    /**
     * Where [graph] looks for releases: GitHub, or the channel the release build was given; none in a build its store updates; a
     * local address for the Robolectric tests.
     */
    protected open val updateApiUrl: String? get() = Distribution.updateApiUrl

    /**
     * TLS 1.3 and current cipher suites on Android 7, before any network call (the OkHttp of [graph]
     * included). The default provider leaves trust to the platform: the ISRG anchors of
     * network_security_config apply.
     */
    protected open fun installTlsProvider() {
        Security.insertProviderAt(Conscrypt.newProvider(), 1)
    }

    internal companion object {
        /** Where a former version kept its scheduled tasks. */
        const val FORMER_TASKS_DATABASE = "androidx.work.workdb"
    }
}
