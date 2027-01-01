package io.github.zimbrel.qorvel.tv

import android.app.Activity
import android.app.Application
import android.app.job.JobScheduler
import android.content.ComponentCallbacks2
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.annotation.VisibleForTesting
import androidx.lifecycle.Lifecycle
import io.github.zimbrel.qorvel.core.device.AppInterface
import io.github.zimbrel.qorvel.core.device.InterfaceChoices
import io.github.zimbrel.qorvel.core.device.InterfaceSetting
import io.github.zimbrel.qorvel.core.device.InterfaceState
import io.github.zimbrel.qorvel.mobile.InterfaceScreen
import io.github.zimbrel.qorvel.mobile.MobileApp
import io.github.zimbrel.qorvel.mobile.MobileGraph
import io.github.zimbrel.qorvel.mobile.UpdateParts
import io.github.zimbrel.qorvel.tv.crash.CrashHandler
import io.github.zimbrel.qorvel.tv.crash.crashReportsOf
import io.github.zimbrel.qorvel.tv.device.JankWatch
import io.github.zimbrel.qorvel.tv.entry.InterfacePrefs
import io.github.zimbrel.qorvel.tv.entry.RestartActivity
import io.github.zimbrel.qorvel.tv.entry.entryOf
import io.github.zimbrel.qorvel.tv.entry.followForcedInterface
import io.github.zimbrel.qorvel.tv.entry.forcedInterface
import io.github.zimbrel.qorvel.tv.entry.interfaceOf
import io.github.zimbrel.qorvel.tv.entry.nameOfThisProcess
import io.github.zimbrel.qorvel.tv.entry.signsOf
import io.github.zimbrel.qorvel.tv.update.SelfUpdate
import io.github.zimbrel.qorvel.tv.update.versionCodeOf
import io.github.zimbrel.qorvel.tv.vault.SinceBoot
import io.github.zimbrel.qorvel.tv.vault.mayUseLocalNetwork
import io.github.zimbrel.qorvel.tv.vault.networkChanges
import io.github.zimbrel.qorvel.tv.vault.touchBackupFolders
import io.github.zimbrel.qorvel.tv.work.RefreshTasks
import io.github.zimbrel.qorvel.tv.work.Refreshed
import io.github.zimbrel.qorvel.ui.InterfaceQuestion
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.conscrypt.Conscrypt
import java.io.File
import java.security.Security
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

open class QorvelApplication : Application(), MobileApp {

    /**
     * The interface this process opens, for as long as it lives; null in the one that only opens the app anew ([RestartActivity]), and as long as
     * no screen came for a trial, or the user did not tell what the device is.
     */
    var opened: AppInterface? = null
        private set

    /** The dependencies of the interface of the TV, assembled here alone. There is none in the other interface: see [tvGraph]. */
    lateinit var graph: AppGraph
        private set

    /** [graph], null where the app is open on the other interface: both have the same database, of which one graph alone is made in a process. */
    val tvGraph: AppGraph? get() = if (::graph.isInitialized) graph else null

    private val buildTime = Instant.fromEpochSeconds(BuildInfo.BUILD_TIME_EPOCH_SECONDS)

    /** Made when the first screen asks for it. */
    private val touch = lazy {
        MobileGraph(
            this, buildTime, interfaces = interfaceChoices,
            updates = UpdateParts(apiUrl = { updateApiUrl }) { scope, net, check -> Distribution.selfUpdate(this, scope, net, Dispatchers.IO, check) },
            backupFolders = { settings, io -> touchBackupFolders(this, settings, io, Dispatchers.IO) },
            networkChanges = networkChanges(this),
            mayUseLocalNetwork = { mayUseLocalNetwork(this) },
            storageTime = SinceBoot,
        )
    }

    /** That of the touch interface, never made by asking for it: null as long as no screen did. */
    private val madeTouch: MobileGraph? get() = if (touch.isInitialized()) touch.value else null

    /** The in-app update of the graph that is made, if any: asking for it makes none. */
    val selfUpdate: SelfUpdate? get() = tvGraph?.selfUpdate ?: madeTouch?.selfUpdate

    override val mobileGraph: MobileGraph? get() = if (opened == AppInterface.TOUCH) touch.value else null

    private val interfaces by lazy { InterfacePrefs(this) }

    private val interfaceChoices = object : InterfaceChoices {
        /** Recognised anew as the settings are looked at: what keeps the interface does not follow it, « automatic » chosen again does. */
        private val recognised by lazy { interfaceOf(signsOf(this@QorvelApplication)) }
        private val shown by lazy { MutableStateFlow(interfaces.load().setting(recognised)) }
        override val setting: StateFlow<InterfaceSetting> get() = shown

        override suspend fun choose(wanted: AppInterface?): Boolean {
            val next = interfaces.load().choose(wanted, recognised)
            if (!withContext(Dispatchers.IO) { interfaces.save(next) }) return false
            if (next.trial == null) shown.value = next.setting(recognised) else withContext(Dispatchers.Main) { screens.last?.restart() }
            return true
        }
    }

    /** The time since the device started, sleep included. */
    protected open val elapsed: () -> Duration = { SystemClock.elapsedRealtime().milliseconds }

    final override var interfaceQuestion: InterfaceQuestion? = null
        private set

    /**
     * The screen of the interface that is open, on the screen of the device or behind another app; null once it is gone. The entry may come over
     * the screen of a finger, for no longer than it takes to lead back to it: the one that starts or comes back is the one there.
     */
    private val screens = object : ActivityLifecycleCallbacks {
        var last: InterfaceScreen? = null
            private set

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
            shows(activity)
        }

        private fun shows(activity: Activity) {
            if (activity is InterfaceScreen) last = activity
        }

        override fun onActivityDestroyed(activity: Activity) {
            if (last === activity) last = null
        }

        override fun onActivityStarted(activity: Activity) = shows(activity)
        override fun onActivityResumed(activity: Activity) = shows(activity)
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    }

    override fun onCreate() {
        super.onCreate()
        // The former process may still have the database, and this one shows nothing of the app.
        if (nameOfProcess == packageName + RestartActivity.PROCESS) return
        keepCrashReports()
        forgetFormerTasks()
        installTlsProvider()
        // Something else than a screen may start the process, a broadcast as well: a trial has one start, which is not taken by that.
        if (toldInterface != null || interfaces.load().trial == null) openInterface()
        registerActivityLifecycleCallbacks(screens)
        followForcedInterface(this)
    }

    /** Whether the user has the TV on a device that is held in the hand: its screens are made for the width. */
    val wantsLandscape: Boolean by lazy { opened == AppInterface.TV && interfaces.load().let { it.isTried || it.choice != null } && interfaceOf(signsOf(this)) == AppInterface.TOUCH }

    /** What the first screen of the process opens, a trial included: its one start is taken here. [opened] stays null where the user is to be asked. */
    fun openForScreen() {
        if (opened == null) openInterface()
    }

    /** The user told what this device is, which nothing else does: it is not asked again, and the app goes on in this process. */
    fun openAsTold(answer: AppInterface) {
        if (opened != null) return
        interfaces.save(InterfaceState(detected = answer))
        open(answer)
    }

    /**
     * Before the database is opened: that it is there tells of an app already installed. On a device that only the user can tell nothing is
     * opened, nor kept.
     */
    private fun openInterface() {
        val state = if (toldInterface == null) interfaces.startRecognised() else InterfaceState()
        if (state.isTried) interfaceQuestion = InterfaceQuestion(state.settled ?: AppInterface.TV, elapsed, MainScope(), ::answered)
        open(toldInterface ?: state.opened ?: return)
    }

    private fun open(its: AppInterface) {
        opened = its
        if (its == AppInterface.TV) openTv()
    }

    /** The answer is on the disk before anything else is done of it. Without a screen, the app has only to end: nothing opens over another app. */
    private fun answered(isKept: Boolean) {
        val state = interfaces.load()
        interfaces.save(if (isKept) state.keep() else state.giveUp())
        val screen = screens.last
        when {
            isKept -> screen?.interfaceKept()
            screen != null -> screen.restart()
            else -> closeThen(isShown = { false }, reopen = {})
        }
    }

    private fun openTv() {
        graph = AppGraph(
            context = this,
            ioDispatcher = ioDispatcher,
            clock = Clock.System,
            buildTime = buildTime,
            updateApiUrl = { updateApiUrl },
            refreshTasks = ::refreshTasks,
            startsInFront = startsInFront,
            interfaces = interfaceChoices,
        )
        graph.start()
        if (!runsRenderBench) graph.preparation.finish() else watchFrames()
    }

    override fun restart(from: ComponentActivity) = closeThen(isShown = { from.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }, reopen = { reopen(from) })

    private fun closeThen(isShown: () -> Boolean, reopen: () -> Unit) {
        val tv = tvGraph
        val gate = tv?.streamGate ?: checkNotNull(mobileGraph).data.streamGate
        MainScope().launch {
            restartOnceClosed(
                gate,
                isShown = isShown,
                end = { Process.killProcess(Process.myPid()) },
                reopen = reopen,
                writesDone = { if (tv != null) tv.settleWrites() else mobileGraph?.settleWrites() },
            )
        }
    }

    /** Hands over to the process that ends this one, then opens the app; the instrumented tests, which run in this one, only note it down. */
    protected open fun reopen(from: Activity) = from.startActivity(RestartActivity.after(Process.myPid(), from))

    protected open val nameOfProcess: String get() = nameOfThisProcess()

    override fun openEntry(from: Activity) = from.startActivity(entryOf(from))

    /** Android asks for room: the posters give back their memory, the disk has them again, and so do the lists that no screen shows; the logos stay. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level < ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) return
        tvGraph?.clearPosters()
        tvGraph?.clearLists()
        // Not [mobileGraph], which would make it.
        if (touch.isInitialized()) touch.value.data.clearLists()
    }

    /**
     * A failure that ends a thread leaves a report in a file of the app, before the system's own handler ends the process. It is read by
     * hand and never sent.
     */
    private fun keepCrashReports() {
        CrashHandler.install(
            reports = crashReportsOf(this),
            journal = { tvGraph?.journal ?: madeTouch?.journal?.lines },
            clock = Clock.System,
            app = {
                val info = packageManager.getPackageInfo(packageName, 0)
                "${info.versionName} (${versionCodeOf(info, Build.VERSION.SDK_INT)})"
            },
            level = { (tvGraph?.lastRenderLevel ?: madeTouch?.lastRenderLevel?.value)?.code },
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

    /** The interface to open whatever the device is, null for its own: what the build is told, or the TV for the instrumented tests. */
    protected open val toldInterface: AppInterface? get() = forcedInterface(this)

    /** Where [graph] blocks on the storage and the network; the Robolectric tests count what runs there. */
    protected open val ioDispatcher: CoroutineDispatcher = Dispatchers.IO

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
