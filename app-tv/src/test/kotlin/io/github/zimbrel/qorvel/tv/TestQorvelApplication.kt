package io.github.zimbrel.qorvel.tv

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.view.WindowManager
import io.github.zimbrel.qorvel.core.device.AppInterface
import io.github.zimbrel.qorvel.tv.sources.CountingDispatcher
import io.github.zimbrel.qorvel.tv.work.RefreshTasks
import io.github.zimbrel.qorvel.tv.work.Refreshed
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * The app under Robolectric: Conscrypt ships Android native libraries only, so the JVM keeps its own TLS.
 * The first-launch bench is off: the screen tests would see the witness list (FrameBenchTest covers it).
 */
class TestQorvelApplication : QorvelApplication() {
    private val activities = mutableListOf<Activity>()
    private val io = CountingDispatcher(Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                activities += activity
            }

            override fun onActivityDestroyed(activity: Activity) {
                activities -= activity
            }

            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        })
    }

    /**
     * Robolectric ends each test with it, but leaves the windows on the screen, and Compose keeps every view on it in a static list:
     * each test would leave its whole screen, its graph and its players to the next ones, gigabytes in the end.
     */
    override fun onTerminate() {
        activities.map { it.window.decorView }.filter { it.isAttachedToWindow }.forEach { it.context.getSystemService(WindowManager::class.java).removeViewImmediate(it) }
        activities.clear()
        graph.close()
        try {
            // Its files go next: a read under way would open the database again.
            io.awaitClosed()
        } finally {
            super.onTerminate()
        }
    }

    override val ioDispatcher: CoroutineDispatcher get() = io

    override fun installTlsProvider() = Unit

    /** Whatever the device of the test is. */
    override val toldInterface: AppInterface = AppInterface.TV

    override val runsRenderBench: Boolean = false

    /** The process outlives the test: the tests of the tasks alone run them. */
    override fun refreshTasks(context: Context, kind: Refreshed): RefreshTasks = NoRefreshTasks

    /** In front from the start: the tests that read the graph without a screen ask the providers too. */
    override val startsInFront: Boolean = true

    /** Never GitHub: nothing answers on this port unless a test serves a release (UpdateAtStartupTest). */
    public override var updateApiUrl: String? = "http://127.0.0.1:1"
}
