package io.github.zimbrel.qorvel.core.profile

import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** The wait that wrong tries cost, of a PIN as of the words of the vault: counted in the time since the device started, never by its clock, which anyone can set. */
internal object GrowingWait {
    /** The wrong try that costs the first one. */
    private const val FIRST_AT = 5L
    private val LONGEST = 1.hours

    /** The wait after [failures] wrong tries in a row: one minute, then twice the one before. */
    fun after(failures: Long): Duration {
        if (failures < FIRST_AT) return Duration.ZERO
        return (1.minutes * (1 shl (failures - FIRST_AT).coerceAtMost(10).toInt())).coerceAtMost(LONGEST)
    }

    /**
     * When the wait after [failures] wrong tries ends, [now] being the time since the device started, and [until] when it was to end. More than its whole length means that the
     * device restarted since: the wait starts again, with the device, on for less time than what has gone by.
     */
    fun endOf(failures: Long, until: Duration, now: Duration): Duration = after(failures).let { whole -> if (until - now > whole) whole else until }
}
