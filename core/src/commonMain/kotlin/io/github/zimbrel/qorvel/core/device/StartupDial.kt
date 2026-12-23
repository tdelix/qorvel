package io.github.zimbrel.qorvel.core.device

/**
 * The dial shown while the app opens: its [TICKS] ticks light one by one, one every [TICK_MS], for as long as the
 * opening lasts and never longer. It plays once: a longer opening keeps it full. The light render shows it whole at
 * once. Times are those of the frames, given by the caller.
 *
 * Nothing lights before the render level is known, since it decides whether to animate; the count starts with it.
 */
class StartupDial {
    private var since: Long? = null
    private var last = 0

    /** The first screen is shown: nothing is to be drawn or waited for any more. */
    var isOver: Boolean = false
        private set

    /** The ticks lit at [nowMs] for [level], none while it is not known; once [isOver], those lit then. */
    fun lit(level: RenderLevel?, nowMs: Long): Int {
        if (isOver) return last
        last = when (level) {
            null -> 0
            RenderLevel.LIGHT -> TICKS
            else -> {
                val start = since ?: nowMs.also { since = it }
                ((nowMs - start) / TICK_MS + 1).coerceIn(1, TICKS.toLong()).toInt()
            }
        }
        return last
    }

    /** How long until the next tick lights, null when nothing will change any more: no frame is then to be asked for. */
    fun untilNext(level: RenderLevel?, nowMs: Long): Long? {
        if (isOver || level == null || level == RenderLevel.LIGHT) return null
        val lit = lit(level, nowMs)
        if (lit == TICKS) return null
        return checkNotNull(since) + lit * TICK_MS - nowMs
    }

    fun finish() {
        isOver = true
    }

    companion object {
        const val TICKS = 24
        const val TICK_MS = 45L
    }
}
