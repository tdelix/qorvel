package io.github.zimbrel.qorvel.tv.work

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.tv.AppGraph
import io.github.zimbrel.qorvel.tv.HANG_GUARD_MS
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * The app's graph with the tasks of the process, over a local provider: what the tests of the tasks of each [kind] share. The tasks
 * wait for the test: each run is one it asks for, at the time it sets ([ForegroundRefreshTasksTest] has them run by themselves).
 */
abstract class RefreshWorkTest(private val kind: Refreshed) {

    @get:Rule
    val app = SourceTestApp()

    protected val context: Context = ApplicationProvider.getApplicationContext()
    internal val clock = TestClock(Instant.fromEpochMilliseconds(Clock.System.now().toEpochMilliseconds()))
    protected lateinit var graph: AppGraph

    private val tasksScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Never in front for the tasks: they run when a test says so. */
    private val behind = MutableStateFlow(false)
    private val sourceTasks = ForegroundRefreshTasks(tasksScope, behind, clock) { graph.refresh(Refreshed.SOURCE, it) }
    private val guideTasks = ForegroundRefreshTasks(tasksScope, behind, clock) { graph.refresh(Refreshed.GUIDE, it) }

    /** Lets the answers held back go. */
    protected val release = CountDownLatch(1)

    @Before
    fun setUp() {
        app.clock = clock
        app.refreshTasks = sourceTasks
        app.guideTasks = guideTasks
        graph = app.start()
    }

    @After
    fun tearDown() {
        release.countDown()
        screen.cancel()
        tasksScope.cancel()
    }

    protected fun await(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(HANG_GUARD_MS)
        while (!condition()) {
            assertTrue("still waiting for $what", System.nanoTime() < end)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private fun tasks(kind: Refreshed) = if (kind == Refreshed.SOURCE) sourceTasks else guideTasks

    protected fun task(id: String, kind: Refreshed = this.kind): RefreshTask? = runBlocking { tasks(kind).all()[id] }

    protected fun next(id: String) = task(id)?.next

    /** Its time has come: it runs, once the run before ended. */
    protected fun launch(id: String) {
        await("the run before to end") { task(id)?.running == false }
        // Marked running before it returns.
        tasksScope.launch(start = CoroutineStart.UNDISPATCHED) { tasks(kind).runNow(id) }
    }

    /** One refresh on its own, as a task runs it. */
    protected fun run(id: String): RefreshEnd = runBlocking { graph.refresh(kind, id) }

    /** A single thread, which [holdPlaybacks] keeps busy. */
    private val screen = CoroutineScope(Executors.newSingleThreadExecutor { Thread(it).apply { isDaemon = true } }.asCoroutineDispatcher())

    /** A playback cancelled now ends [HELD_MS] later: its thread is busy until then. */
    protected fun holdPlaybacks() {
        val isBusy = CountDownLatch(1)
        screen.launch { isBusy.countDown(); Thread.sleep(HELD_MS) }
        isBusy.await()
    }

    private companion object {
        const val HELD_MS = 100L
    }

    /** A screen that plays. */
    protected fun watch(): Job = screen.launch(start = CoroutineStart.UNDISPATCHED) { graph.whilePlaying() }
}
