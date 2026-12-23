package io.github.zimbrel.qorvel.core.refresh

import io.github.zimbrel.qorvel.core.db.Source
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * When [id] is to be downloaded again; two equal plans ask for the same. Times are UTC milliseconds, as stored.
 *
 * @param refreshedAt when its content was last put in place; null when it has none, or lacks something.
 * @param createdAt when it was added, for what a screen then imports; null when none does.
 * @param checkedAt when it was last asked for, well or not.
 * @param failures how many times in a row it gave nothing.
 */
data class RefreshPlan(
    val id: String,
    private val intervalMs: Long,
    private val refreshedAt: Long?,
    private val createdAt: Long?,
    private val checkedAt: Long? = null,
    private val failures: Long = 0,
) {

    val interval: Duration get() = intervalMs.milliseconds.coerceAtLeast(MIN_INTERVAL)

    /** Something is missing until it is downloaded, which no screen does for sure. */
    val isAwaited: Boolean get() = refreshedAt == null && createdAt == null

    /**
     * One [interval] after the last refresh; before any, after it was added, as the screens import what they add, or at
     * once if none does, though not just after another download. After a failure, a wait that doubles each time. [now]
     * when the last event is dated later: the clock of the device was ahead.
     */
    fun dueAt(now: Instant): Instant {
        val failed = checkedAt != null && failures > 0
        val last = (if (failed) checkedAt else refreshedAt ?: createdAt ?: checkedAt) ?: return now
        if (last > now.toEpochMilliseconds()) return now
        val wait = if (failed) waitAfter(failures) else if (isAwaited) AGAIN_WAIT else interval
        return Instant.fromEpochMilliseconds(last) + wait
    }

    private fun waitAfter(failures: Long): Duration =
        // The first doublings alone count: the others would overflow, the interval being reached long before.
        (FIRST_WAIT * (1 shl (failures - 1).coerceAtMost(LAST_DOUBLING).toInt())).coerceAtMost(interval)

    fun isDue(now: Instant): Boolean = dueAt(now) <= now

    /** It gave nothing twice in a row: what depends on its content does not wait for it any more. */
    val hasFailedTwice: Boolean get() = failures >= 2

    companion object {
        /** A shorter interval would weigh on the providers, and on the box. */
        val MIN_INTERVAL = 6.hours

        private val FIRST_WAIT = 15.minutes

        /** Two guides that take channels from each other at each download would otherwise follow one another without end. */
        private val AGAIN_WAIT = 1.hours

        private const val LAST_DOUBLING = 20L

        /** Failures enough for the wait to be the whole interval, whatever it is: what another try soon would not change. */
        internal const val HOPELESS = LAST_DOUBLING + 1
    }
}

/** A list found unchanged counts as refreshed. */
fun Source.refreshPlan() = RefreshPlan(id, refresh_interval_ms, last_checked_at ?: last_refreshed_at, created_at)
