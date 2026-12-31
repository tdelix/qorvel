package io.github.zimbrel.qorvel.core.resume

import kotlin.math.abs

/** What made the rule be asked. */
enum class ResumeTrigger {
    /** Time went by while the movie plays. */
    PLAYING,
    PAUSE,
    STOP,

    /** Another movie, or none, replaces this one. */
    CHANGE,
}

/** What to do with the resume point of a movie. */
sealed interface ResumeDecision {
    data object Write : ResumeDecision

    /** It was watched to its end: it does not resume any more. */
    data object Seen : ResumeDecision

    /** It is at its start, opened by mistake or gone back to: what is kept of it stays as it is. */
    data object HardlyBegun : ResumeDecision

    data object Nothing : ResumeDecision
}

/** When the position of a movie is kept to be resumed from, and when it is forgotten: once seen, or taken out by the viewer, which is not told here. */
object ResumeRule {
    /** While it plays, the position is written at most this often... */
    const val WRITE_EVERY_MS = 30_000L

    /** ...and only when it moved by more than this since the last one. */
    const val MOVED_MS = 10_000L

    /** Under this position, nothing is kept: a movie opened by mistake does not resume. */
    const val FLOOR_MS = 30_000L

    /** From this share of the duration, in percent, the movie is seen. */
    const val SEEN_PERCENT = 95

    /** Whether what stands at [position] is seen: never of an unknown [duration], null or zero. */
    fun isSeen(position: Long, duration: Long?): Boolean = duration != null && duration > 0 && position * 100 >= duration * SEEN_PERCENT

    /** Under this share of the length that was announced, in percent, what plays is something else. */
    private const val STAND_IN_PERCENT = 25

    /**
     * Above this, what plays is no notice, whatever was announced: a notice lasts from a few seconds to a minute or two, while the length
     * announced comes from the provider and may be wrong, in seconds for minutes for instance. A short episode lasts longer than this.
     */
    private const val STAND_IN_MAX_MS = 180_000L

    /** Whether a stream of this [duration] is not what was [announced], but a short notice in its place: never when either is unknown. */
    fun isStandIn(duration: Long?, announced: Long?): Boolean =
        duration != null && duration in 1..STAND_IN_MAX_MS && announced != null && announced > 0 && duration * 100 < announced * STAND_IN_PERCENT

    /**
     * [lastWrittenAt] and [now] are readings of the same clock in milliseconds; [lastWrittenPosition] is the position then. A null or
     * zero [duration] is unknown: the position is kept, and never forgotten as seen.
     */
    fun decide(
        position: Long,
        duration: Long?,
        lastWrittenAt: Long,
        lastWrittenPosition: Long,
        now: Long,
        trigger: ResumeTrigger,
    ): ResumeDecision = when {
        isSeen(position, duration) -> ResumeDecision.Seen
        // While it plays, a position under the floor is no news.
        position < FLOOR_MS -> if (trigger == ResumeTrigger.PLAYING) ResumeDecision.Nothing else ResumeDecision.HardlyBegun
        trigger != ResumeTrigger.PLAYING -> ResumeDecision.Write
        now - lastWrittenAt >= WRITE_EVERY_MS && abs(position - lastWrittenPosition) > MOVED_MS -> ResumeDecision.Write
        else -> ResumeDecision.Nothing
    }
}
