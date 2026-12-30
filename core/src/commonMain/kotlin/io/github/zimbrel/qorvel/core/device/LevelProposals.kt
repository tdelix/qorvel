package io.github.zimbrel.qorvel.core.device

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/** The lighter level the interface is offered, over the one in use. */
data class LevelProposal(val from: RenderLevel, val to: RenderLevel)

/** When the interface counts as stuttering, and how long a refusal is respected. */
object JankPolicy {
    /** Frames are counted in windows of this length. */
    const val WINDOW_MILLIS = 30_000L

    /** A window with fewer frames says nothing: the screen was hardly drawn. */
    const val MIN_FRAMES_PER_WINDOW = 150

    /** A window stutters when more than this share of its frames is a jank. */
    const val JANKY_FRAME_SHARE = 0.10

    /** Stuttering is repeated when [JANKY_WINDOWS_TO_PROPOSE] of the last [RECENT_WINDOWS] windows that said something stutter. */
    const val RECENT_WINDOWS = 5
    const val JANKY_WINDOWS_TO_PROPOSE = 3

    /** After a refusal nothing is proposed again for this long. */
    val SLEEP_AFTER_REFUSAL: Duration = 7.days
}

/**
 * Offers a lighter render level when the interface keeps stuttering, from the frames [onFrame] is given (JankStats on a thread of its
 * own: every function is safe to call from any thread).
 *
 * - Frames count only while [isWanted]: not while something plays ([setPlaying]), not at the lightest level, not while a proposal
 *   waits for its answer, not while a refusal sleeps. Whoever feeds the frames stops measuring when it is not, so a weak box pays
 *   nothing then; a frame that comes anyway leaves no trace.
 * - The proposal is only made: it waits in [proposal] until [accept] or [refuse], and nothing here changes the level.
 *   Whoever shows it hides it while something plays.
 */
class LevelProposals(private val clock: Clock) {

    private data class State(
        val level: RenderLevel? = null,
        val isPlaying: Boolean = false,
        val asleepUntil: Instant? = null,
        val pending: LevelProposal? = null,
        val windowStart: Long = 0,
        val frames: Int = 0,
        val janky: Int = 0,
        val recent: List<Boolean> = emptyList(),
    ) {
        val counts: Boolean get() = level != null && level != RenderLevel.LIGHT && !isPlaying && pending == null && asleepUntil == null

        fun fresh() = copy(windowStart = 0, frames = 0, janky = 0, recent = emptyList())

        fun withFrame(isJank: Boolean, millis: Long): State {
            var s = this
            if (s.frames == 0) {
                s = s.copy(windowStart = millis)
            } else if (millis - s.windowStart >= JankPolicy.WINDOW_MILLIS) {
                s = s.closed().copy(windowStart = millis, frames = 0, janky = 0)
            }
            return s.copy(frames = s.frames + 1, janky = s.janky + if (isJank) 1 else 0)
        }

        private fun closed(): State {
            if (frames < JankPolicy.MIN_FRAMES_PER_WINDOW) return this
            val recent = (recent + (janky.toDouble() / frames > JankPolicy.JANKY_FRAME_SHARE)).takeLast(JankPolicy.RECENT_WINDOWS)
            val from = checkNotNull(level)
            return if (recent.count { it } >= JankPolicy.JANKY_WINDOWS_TO_PROPOSE) {
                copy(pending = LevelProposal(from, RenderLevel.entries[from.ordinal - 1]), recent = emptyList())
            } else {
                copy(recent = recent)
            }
        }
    }

    private val state = MutableStateFlow(State())

    /** The proposal waiting for an answer, or null. */
    val proposal: Flow<LevelProposal?> = state.map { it.pending }.distinctUntilChanged()

    /** Whether frames are worth measuring now, each time it changes; [isWanted] says it again once a refusal has slept long enough. */
    val wanted: Flow<Boolean> = state.map { it.counts }.distinctUntilChanged()

    /** Whether frames are worth measuring now. */
    fun isWanted(): Boolean {
        val now = clock.now()
        state.update { if (it.asleepUntil != null && it.asleepUntil <= now) it.copy(asleepUntil = null) else it }
        return state.value.counts
    }

    /** Until when a refusal is respected, or null. */
    fun sleepsUntil(): Instant? = state.value.asleepUntil

    /** A frame of the interface, drawn at [frameMillis] (any steady clock) and [isJank] or not. */
    fun onFrame(isJank: Boolean, frameMillis: Long) {
        if (!state.value.counts) return
        state.update { if (it.counts) it.withFrame(isJank, frameMillis) else it }
    }

    /** The level in use: a proposal made over another one is forgotten, and the count starts again. */
    fun setLevel(level: RenderLevel) {
        state.update { if (it.level == level) it else it.fresh().copy(level = level, pending = it.pending?.takeIf { p -> p.from == level }) }
    }

    /** Whether something plays: the frames of the screens under it say nothing of the interface. */
    fun setPlaying(isPlaying: Boolean) {
        state.update { if (it.isPlaying == isPlaying) it else it.fresh().copy(isPlaying = isPlaying) }
    }

    /** A refusal that was kept for a later launch, over at [until] (a time already past changes nothing). */
    fun sleepUntil(until: Instant?) {
        if (until != null && until > clock.now()) state.update { it.copy(asleepUntil = until) }
    }

    /** The viewer agreed: the proposal, now answered, or null when none was waiting. Changing the level is up to the caller. */
    fun accept(): LevelProposal? = state.getAndUpdate { it.fresh().copy(pending = null) }.pending

    /** The viewer refused: nothing is proposed again before the returned time, which the caller keeps for the next launch. */
    fun refuse(): Instant {
        val until = clock.now() + JankPolicy.SLEEP_AFTER_REFUSAL
        state.update { it.fresh().copy(pending = null, asleepUntil = until) }
        return until
    }
}
