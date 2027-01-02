package io.github.zimbrel.qorvel.tv.work

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * The refreshes of the sources, or of the guides, run in this process while the app is in front, and nowhere else: nothing asks
 * a provider behind another app, which may use the same account. One that runs stops when the app goes behind; what is due is run
 * once it is back. A failure that may pass is tried again, the waits growing, [MAX_RETRIES] times at most: then it waits for its
 * next period. Nothing is kept: the app plans its tasks again when it opens.
 *
 * @param refresh refreshes the source, or the guide, of an identifier.
 */
class ForegroundRefreshTasks(
    private val scope: CoroutineScope,
    private val inFront: StateFlow<Boolean>,
    private val clock: Clock,
    private val refresh: suspend (id: String) -> RefreshEnd,
) : RefreshTasks {

    private class Task(var interval: Duration, var next: Instant) {
        var running = false

        /** Whether it was planned again since its run began: that stands, whatever the run gives. */
        var isPlannedAgain = false
        var tries = 0
        var job: Job? = null
    }

    private val tasks = HashMap<String, Task>()

    /** Changed to have the tasks look at the clock again. */
    private val wakeUps = MutableStateFlow(0L)

    override suspend fun all(): Map<String, RefreshTask> = synchronized(tasks) {
        tasks.mapValues { (_, task) -> RefreshTask(task.interval, task.next.takeUnless { task.running }, task.running, task.tries, task.running && task.isPlannedAgain) }
    }

    override suspend fun plan(id: String, interval: Duration, at: Instant) {
        synchronized(tasks) {
            val task = tasks[id]
            if (task == null) {
                Task(interval, at).also { tasks[id] = it }.job = scope.launch { follow(id) }
            } else {
                task.interval = interval
                task.next = at
                task.tries = 0
                task.isPlannedAgain = task.running
            }
        }
        wakeUp()
    }

    override suspend fun cancel(id: String) {
        synchronized(tasks) { tasks.remove(id) }?.job?.cancel()
    }

    /** Has the tasks look at the clock again: what is due runs, the app in front. */
    fun wakeUp() {
        wakeUps.value++
    }

    private suspend fun follow(id: String) {
        inFront.collectLatest { isInFront -> if (isInFront) runInFront(id) }
    }

    private suspend fun runInFront(id: String) {
        while (true) {
            // A run its requests stopped ends before this is cancelled: it waits here for the app to be back.
            inFront.first { it }
            val seen = wakeUps.value
            val task = synchronized(tasks) { tasks[id] } ?: return
            val wait = task.next - clock.now()
            if (wait.isPositive()) {
                withTimeoutOrNull(wait) { wakeUps.first { it != seen } }
                continue
            }
            if (synchronized(tasks) { task.start() }) {
                run(id, task)
            } else {
                // Run by hand meanwhile: its end plans the next one.
                wakeUps.first { it != seen }
            }
        }
    }

    /** Runs the task of [id] at once, whatever its time, as it would at its time; false when there is none, or it runs already. */
    suspend fun runNow(id: String): Boolean {
        val task = synchronized(tasks) { tasks[id]?.takeIf { it.start() } } ?: return false
        run(id, task)
        return true
    }

    /** Marks it running; false when it was already. */
    private fun Task.start(): Boolean {
        if (running) return false
        running = true
        isPlannedAgain = false
        return true
    }

    private suspend fun run(id: String, task: Task) {
        var end: RefreshEnd? = null
        try {
            end = refresh(id)
        } finally {
            synchronized(tasks) {
                task.running = false
                // Stopped halfway, it is due still.
                if (end != null && end != RefreshEnd.STOPPED && !task.isPlannedAgain) task.next = after(task, end)
            }
            wakeUp()
        }
    }

    private fun after(task: Task, end: RefreshEnd): Instant {
        val now = clock.now()
        if (end == RefreshEnd.TRY_AGAIN && task.tries < MAX_RETRIES) {
            task.tries++
            return now + FIRST_RETRY * (1 shl (task.tries - 1))
        }
        task.tries = 0
        return now + task.interval
    }

    companion object {
        const val MAX_RETRIES = 5

        /** The wait doubles at each new try. */
        val FIRST_RETRY = 10.minutes
    }
}
