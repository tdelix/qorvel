package io.github.zimbrel.qorvel.core.device

/**
 * Counts slow frames from successive frame times: an interval longer than [SLOW_FRAME_NANOS] is a slow
 * frame. Only intervals count, so the first frame (which composes the list) is never judged.
 */
class SlowFrameTally {
    private var lastFrameNanos: Long? = null
    private var intervals = 0
    private var slow = 0

    fun record(frameTimeNanos: Long) {
        lastFrameNanos?.let { last ->
            intervals++
            if (frameTimeNanos - last > SLOW_FRAME_NANOS) slow++
        }
        lastFrameNanos = frameTimeNanos
    }

    /** Slow intervals over all intervals, or null before two frames. */
    fun slowShare(): Double? = if (intervals == 0) null else slow.toDouble() / intervals

    companion object {
        /** Two frames at 60 Hz, past which a scroll is seen to stutter. */
        const val SLOW_FRAME_NANOS = 33_400_000L
    }
}
