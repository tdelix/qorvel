package io.github.zimbrel.qorvel.core.catchup

import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/** Given to a replay whose provider does not tell its depth: as many days as the guide keeps past programmes for it. */
private const val UNKNOWN_DEPTH_DAYS = 7

/** The deepest replay the guide keeps past programmes for. */
internal const val DEEPEST_KEPT_DAYS = 7

/** For how many days the guide keeps past programmes for a replay of [replayDays], null when its provider does not tell; none without replay. */
fun keptReplayDays(hasReplay: Boolean, replayDays: Int?): Int = if (hasReplay) (replayDays ?: UNKNOWN_DEPTH_DAYS).coerceIn(0, DEEPEST_KEPT_DAYS) else 0

/**
 * How many days of the calendar before the one of [now] have something that is replayed, [kept] being the days of replay. The first of them is
 * most often one whose end alone is. [dayStart] gives the start of the day so many days from now: a day has not always 24 hours.
 */
fun replayedDaysBefore(now: Instant, kept: Int, dayStart: (days: Int) -> Instant): Int {
    val from = now - kept.days
    return generateSequence(0) { it + 1 }.first { dayStart(-it) <= from }
}

/**
 * The earliest a programme can start and still be replayed at [now], null on a channel without replay. To be asked again
 * as time goes by. [replayDays] is what the provider announces, null when it tells nothing.
 */
fun replayFrom(hasReplay: Boolean, replayDays: Int?, now: Instant): Instant? =
    if (hasReplay) now - (replayDays ?: UNKNOWN_DEPTH_DAYS).coerceAtLeast(0).days else null

/**
 * Whether the programme shown from [start] to [stop] has aired and is still within [replayFrom]. Without a [stop], it is
 * not: nothing tells that it is over, nor how much of the recording to ask for.
 */
fun canReplay(start: Instant, stop: Instant?, replayFrom: Instant?, now: Instant): Boolean =
    replayFrom != null && stop != null && start >= replayFrom && stop > start && stop <= now
