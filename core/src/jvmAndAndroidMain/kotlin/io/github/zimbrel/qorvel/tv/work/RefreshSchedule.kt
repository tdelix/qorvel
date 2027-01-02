package io.github.zimbrel.qorvel.tv.work

import io.github.zimbrel.qorvel.core.refresh.RefreshPlan
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

/**
 * Keeps one task by source, or by guide: [plans] tells them at each change, [tasks] holds what the app runs. Only
 * their list counts, however one left it: deleted, taken back, gone with its source or with a database set aside.
 */
class RefreshSchedule(private val plans: Flow<List<RefreshPlan>>, private val tasks: RefreshTasks, private val clock: Clock,
    /** Where a failure is told; the class of the failure only, never a message. */
    private val warn: (String) -> Unit = {},
) {
    /** One listed by [catchUp] may be deleted meanwhile: its task must go last. */
    private val changes = Mutex()

    /** Those late that [catchUp] found running: one that gives way after all does not wait for [YIELD], as what it gave way to may be over. */
    private val askedWhileRunning = mutableSetOf<String>()

    /** Follows the plans until cancelled. */
    suspend fun follow() = plans.distinctUntilChanged().onEach { changes.withLock { align(it) } }.retryWhen { e, _ ->
        // The class alone: no message is trusted in a log.
        warn("refreshes not planned: ${e::class.simpleName}")
        delay(RETRY)
        true
    }.collect()

    /** The plans last aligned, by identifier; null before the first time. */
    private var known: Map<String, RefreshPlan>? = null

    /** Whether [this] is another plan than the one last aligned; false at first, as the app opens. */
    private fun RefreshPlan.isNews() = known?.let { it[id] != this } == true

    private suspend fun align(plans: List<RefreshPlan>) {
        val kept = tasks.all()
        (kept.keys - plans.map { it.id }.toSet()).forEach { tasks.cancel(it) }
        val now = clock.now()
        askedWhileRunning.retainAll(plans.filter { it.isDue(now) }.map { it.id }.toSet())
        plans.forEach { plan ->
            val task = kept[plan.id]
            val due = plan.dueAt(now)
            when {
                task?.interval != plan.interval -> tasks.plan(plan.id, plan.interval, due)
                // Late, it keeps its wait: it may be one tried again.
                !plan.isDue(now) && task.next != due -> tasks.plan(plan.id, plan.interval, due)
                // Missing something since it was last aligned, and no screen will download it: its task may be half a day away.
                plan.isAwaited && plan.isNews() && !task.running -> tasks.plan(plan.id, plan.interval, due)
            }
        }
        known = plans.associateBy { it.id }
    }

    /** Runs the tasks that are late as soon as may be, without the wait of a new try: the app was opened. */
    suspend fun catchUp() = changes.withLock {
        val kept = tasks.all()
        val now = clock.now()
        plans.first().filter { it.isDue(now) }.forEach { plan ->
            val task = kept[plan.id]
            // One put off already, whose run is about to end, runs again after it.
            if (task?.running == true && !task.isPlannedAgain) askedWhileRunning += plan.id else tasks.plan(plan.id, plan.interval, now)
        }
    }

    /**
     * Runs the task of [id] again in [YIELD], if it is still late: it gave way to a playback. At once, one time, when [catchUp] asked for it meanwhile, unless
     * it [hadItsTurn]: it is then to wait, whoever asked.
     */
    suspend fun postpone(id: String, hadItsTurn: Boolean = false) = changes.withLock {
        val now = clock.now()
        val isAsked = askedWhileRunning.remove(id) && !hadItsTurn
        plans.first().filter { it.id == id && it.isDue(now) }.forEach { tasks.plan(it.id, it.interval, if (isAsked) now else now + YIELD) }
    }

    companion object {
        private val RETRY = 10.minutes

        /** The end of the playback does not wait for it; a task stopped before it asked anything costs little. */
        val YIELD = 30.minutes
    }
}
