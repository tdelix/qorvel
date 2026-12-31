package io.github.zimbrel.qorvel.tv.work

import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant

/** A clock a test sets. */
internal class TestClock(@Volatile var instant: Instant) : Clock {
    override fun now(): Instant = instant
}

/** The tasks in memory; [changed] says what was asked since it was last emptied. */
internal class FakeRefreshTasks : RefreshTasks {
    val tasks = mutableMapOf<String, RefreshTask>()
    val changed = mutableListOf<String>()

    /** The next calls fail, as on a storage without room. */
    var failures = 0

    @Synchronized
    override fun toString() = "$tasks"

    @Synchronized
    fun next(sourceId: String): Instant? = tasks[sourceId]?.next

    override suspend fun all(): Map<String, RefreshTask> = synchronized(this) {
        if (failures-- > 0) error("fictive")
        tasks.toMap()
    }

    override suspend fun plan(sourceId: String, interval: Duration, at: Instant): Unit = synchronized(this) {
        tasks[sourceId] = RefreshTask(interval, at)
        changed += sourceId
    }

    override suspend fun cancel(sourceId: String): Unit = synchronized(this) {
        tasks -= sourceId
        changed += sourceId
    }
}
