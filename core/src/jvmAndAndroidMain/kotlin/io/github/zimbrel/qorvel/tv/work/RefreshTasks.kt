package io.github.zimbrel.qorvel.tv.work

import kotlin.time.Duration
import kotlin.time.Instant

/** What is downloaded again by itself, while the app is in front. */
enum class Refreshed(val key: String) {
    SOURCE("source"),
    GUIDE("guide"),
}

/**
 * The task of a source or of a guide: its [interval] and its [next] run, null while it is [running]; [tries] failed in a row. One that runs [isPlannedAgain]
 * when it was given another time since that run began.
 */
data class RefreshTask(val interval: Duration, val next: Instant?, val running: Boolean = false, val tries: Int = 0, val isPlannedAgain: Boolean = false)

/** The periodic tasks that refresh the sources, or the guides, one at most by each. Only its identifier, a random one, is told of it. */
interface RefreshTasks {
    /** The tasks, by identifier. */
    suspend fun all(): Map<String, RefreshTask>

    /** Plans the task of [id] or changes it, its next run [at] that time, the others [interval] apart. A run under way goes on. */
    suspend fun plan(id: String, interval: Duration, at: Instant)

    /** Forgets the task of [id] and stops its run. */
    suspend fun cancel(id: String)
}
