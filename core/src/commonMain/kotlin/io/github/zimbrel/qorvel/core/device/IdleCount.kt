package io.github.zimbrel.qorvel.core.device

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** What the time nobody touched the remote comes to. */
sealed interface IdleStep {
    /** Nothing to say before [left] has played. */
    data class Wait(val left: Duration) : IdleStep

    /** Playback stops in [left] unless a key is pressed. */
    data class Warn(val left: Duration) : IdleStep

    data object Stop : IdleStep
}

/**
 * The time something played since the last key, on a clock that goes on during sleep (elapsed time, never the device's hour); what
 * is held, as a pause or a failure, does not count. It starts held at [now].
 */
class IdleCount(now: Duration) {
    /** What was counted before [since]. */
    private var counted = Duration.ZERO

    /** Since when it counts, null while it is held. */
    private var since: Duration? = null

    /** What was counted when the warning started, null without one: it lasts its whole minute, whatever the limit came to. */
    private var warnedAt: Duration? = null

    init {
        hold(now)
    }

    /** A key: the count starts from nothing at [now], running or held as it was. */
    fun reset(now: Duration) {
        counted = Duration.ZERO
        warnedAt = null
        if (since != null) since = now
    }

    /** It plays from [now] on. */
    fun run(now: Duration) {
        if (since == null) since = now
    }

    /** The picture is still from [now] on: what follows is not counted. */
    fun hold(now: Duration) {
        counted = idle(now)
        since = null
    }

    private fun idle(now: Duration): Duration = counted + (since?.let { (now - it).coerceAtLeast(Duration.ZERO) } ?: Duration.ZERO)

    /**
     * What the count comes to at [now] for playback to stop after [limit] and a minute of warning. A limit lowered below what was
     * counted warns from then on: playback never stops without its minute of warning.
     */
    fun step(now: Duration, limit: Duration): IdleStep {
        val idle = idle(now)
        if (idle < limit) {
            warnedAt = null
            return IdleStep.Wait(limit - idle)
        }
        val from = warnedAt ?: idle.also { warnedAt = it }
        val left = from + WARNING - idle
        return if (left.isPositive()) IdleStep.Warn(left) else IdleStep.Stop
    }

    companion object {
        /** How long the warning shows before playback stops. */
        val WARNING = 1.minutes
    }
}
