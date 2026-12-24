package io.github.zimbrel.qorvel.core.epg

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** How much of the programme from [start] to [stop] is left at [now], from 1 to 0; null without an end, or for one that lasts nothing. */
fun remainingShare(start: Instant, stop: Instant?, now: Instant): Float? {
    if (stop == null || stop <= start) return null
    return ((stop - now) / (stop - start)).toFloat().coerceIn(0f, 1f)
}

/**
 * How far a title too long for its line has moved, [distance] being what it lacks: still for [wait], so that its start is read, then at
 * [speed] (a second) up to its end, held there for [hold], then back at its start for good. It moves once.
 */
class MarqueeTimeline(
    private val distance: Float,
    private val speed: Float = 50f,
    val wait: Duration = 2.seconds,
    val hold: Duration = 1_500.milliseconds,
) {
    private val run: Duration = if (distance > 0f) (distance / speed * 1000).toDouble().milliseconds else Duration.ZERO

    /** When it reaches its end, to be held there; zero for a title that fits. */
    val arrival: Duration = if (distance > 0f) wait + run else Duration.ZERO

    /** When it is back at its start for good; zero for a title that fits. */
    val end: Duration = if (distance > 0f) wait + run + hold else Duration.ZERO

    /** The distance moved [elapsed] after the title showed. */
    fun offsetAt(elapsed: Duration): Float = when {
        distance <= 0f || elapsed <= wait || elapsed >= end -> 0f
        elapsed >= wait + run -> distance
        else -> ((elapsed - wait) / run).toFloat() * distance
    }
}

/** When the banner opened in full folds back by itself: [after] once it opened or took its last key, whatever plays or not. */
class OpenedBannerClosing(private val after: Duration = 15.seconds) {
    /** What is left before it folds, [sinceKey] after it opened or took its last key; zero once it folds. */
    fun left(sinceKey: Duration): Duration = (after - sinceKey).coerceAtLeast(Duration.ZERO)
}
