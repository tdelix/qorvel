package io.github.zimbrel.qorvel.tv.live

import io.github.zimbrel.qorvel.core.catchup.ReplayStarts
import kotlin.time.Clock
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first

/** Why the viewer cannot move within a replay. */
enum class ReplayStill {
    /** It was given no address yet: nothing tells where its provider can start. */
    NOT_KNOWN_YET,

    /** Its provider only plays programmes from their beginning. */
    WHOLE_ONLY,

    /** The PIN is awaited, or the guide that tells whether it is needed. */
    LOCKED,
}

/**
 * Where a replay is in its programme.
 *
 * @param at where it plays, or the place aimed at while the viewer chooses one.
 * @param still why the viewer cannot move, null when he can.
 * @param isAimed whether [at] is a place being chosen: nothing was asked of the provider for it yet.
 * @param aimsForward the way of the last step, null for none and for a place that was named.
 * @param isToTheMinute whether the provider starts on a minute of the clock: nothing finer is to be shown.
 */
data class ReplayProgress(
    val at: Duration,
    val length: Duration,
    val still: ReplayStill? = null,
    val isAimed: Boolean = false,
    val aimsForward: Boolean? = null,
    val isToTheMinute: Boolean = false,
) {
    val canMove: Boolean get() = still == null

    /** From 0 to 1. */
    val share: Float get() = if (length > Duration.ZERO) (at / length).toFloat().coerceIn(0f, 1f) else 0f
}

/**
 * Moves within the replay that plays, for the keys, the line and the buttons of every screen. A place is aimed at first, under the picture
 * that goes on, and nothing is asked meanwhile: once nothing was pressed for [SETTLED], and [APART] at least after the move before, the
 * last place alone is opened, by [go]; never under a finger that is on the line, see [hold]. What is aimed at when the replay or the screen
 * is left goes with it.
 *
 * Nothing here does anything for a live, nor where [ReplayProgress.canMove] is false.
 */
class ReplayMoves internal constructor(
    private val wanted: StateFlow<LiveState<*>>,
    private val played: StateFlow<Duration>,
    private val starting: StateFlow<Starting?>,
    private val playback: StateFlow<LivePlayback>,
    private val timeSource: TimeSource.WithComparableMarks,
    private val clock: Clock,
    private val go: (to: Duration) -> Unit,
) {
    /** Where the provider of [replay] can start it. */
    internal class Starting(val replay: LiveReplay, val starts: ReplayStarts)

    /**
     * The place [to] the viewer aims at in [replay].
     *
     * @param steps how many steps came one after the other the same way, [isForward], null for a place that was named.
     * @param net how far the steps lead all together, null once a place was named.
     * @param isBounded whether one of them was cut short by an end of what may be aimed at: those that come back do not lead where they started.
     */
    private class Aim(
        val replay: LiveReplay,
        val to: Duration,
        val isForward: Boolean?,
        val steps: Int,
        val net: Duration?,
        val isBounded: Boolean,
        val since: ComparableTimeMark,
    )

    private val aim = MutableStateFlow<Aim?>(null)
    private var isFollowed = false

    /** The replay whose line is under a finger, null for none. */
    private val held = MutableStateFlow<LiveReplay?>(null)

    /** When the last place the viewer went to was asked for. */
    private var wentAt: ComparableTimeMark? = null

    /** Where the replay is now, null for a live. */
    val current: ReplayProgress? get() = wanted.value.replay?.let(::progressOf)

    /** [current], as it changes. */
    val progress: Flow<ReplayProgress?> = combine(wanted, played, starting, playback, aim) { _, _, _, _, _ -> current }.distinctUntilChanged()

    /** Whether a finger is on the line of the replay. */
    val isHeld: Boolean get() = held.value.let { it != null && it === wanted.value.replay }

    /**
     * Told that a finger came on the line, and that it left it, after [moveTo] where it chose a place: the viewer is choosing meanwhile, and
     * nothing is opened, not even the place aimed at before.
     */
    fun hold(isHeld: Boolean) {
        held.value = if (isHeld) wanted.value.replay else null
    }

    /** One step, longer and longer as they follow one another the same way. [isHeld]: the key repeats by itself, which counts for a few steps a second only. */
    fun move(forward: Boolean, isHeld: Boolean = false) {
        val replay = movable() ?: return
        val before = aimIn(replay)
        if (isHeld && before != null && before.since.elapsedNow() < HELD_EVERY) return
        val steps = if (before?.isForward == forward) before.steps + 1 else 1
        step(replay, forward, steps, stepOf(steps))
    }

    /** One step of a minute, however many follow: a button says how far it goes. */
    fun skip(forward: Boolean) {
        step(movable() ?: return, forward, steps = 0, FIRST_STEP)
    }

    /** To [place] in the programme, or as near as its provider and its bounds allow. */
    fun moveTo(place: Duration) {
        val replay = movable() ?: return
        aim.value = Aim(replay, within(replay, place), isForward = null, steps = 0, net = null, isBounded = false, timeSource.markNow())
    }

    /** To [percent] of the programme, from 0 to 100. */
    fun moveToPercent(percent: Int) {
        val replay = movable() ?: return
        moveTo(replay.length * (percent.coerceIn(0, 100) / 100.0))
    }

    private fun step(replay: LiveReplay, forward: Boolean, steps: Int, size: Duration) {
        val before = aimIn(replay)
        val from = before?.to ?: played.value
        val signed = if (forward) size else -size
        // Past the last place that may be aimed at, a step forward would lead back.
        val to = within(replay, from + signed, forward).let { if (forward) maxOf(it, from) else it }
        if (before == null && to == from) return
        aim.value = Aim(
            replay, to, forward, steps,
            net = if (before == null) signed else before.net?.plus(signed),
            isBounded = before?.isBounded == true || from + signed !in Duration.ZERO..lastOf(replay),
            timeSource.markNow(),
        )
    }

    /** The last place of [replay] that may be aimed at now. */
    private fun lastOf(replay: LiveReplay): Duration =
        minOf(replay.length - BEFORE_THE_END, clock.now() - replay.slot.start - BEHIND_NOW).coerceAtLeast(Duration.ZERO)

    /**
     * [place] within what may be aimed at, on a minute where the provider only starts there: the one before, or the nearest for a step
     * [forward], which from the end of a minute would otherwise lead a few seconds on, or back once it is opened.
     */
    private fun within(replay: LiveReplay, place: Duration, forward: Boolean = false): Duration {
        val last = lastOf(replay)
        val to = place.coerceIn(Duration.ZERO, last)
        if (startsOf(replay) != ReplayStarts.ON_THE_MINUTE) return to
        val nearest = if (forward) minuteOf(replay, to + HALF_A_MINUTE).takeIf { it <= last } else null
        return nearest ?: minuteOf(replay, to)
    }

    /** The minute [place] is in, that of the clock and not of the programme, which may start between two. */
    private fun minuteOf(replay: LiveReplay, place: Duration): Duration {
        val at = (replay.slot.start + place).epochSeconds
        return (Instant.fromEpochSeconds(at - at.mod(60)) - replay.slot.start).coerceAtLeast(Duration.ZERO)
    }

    private fun movable(): LiveReplay? = wanted.value.replay?.takeIf { isFollowed && stillOf(it) == null }

    private fun aimIn(replay: LiveReplay): Aim? = aim.value?.takeIf { it.replay === replay }

    private fun startsOf(replay: LiveReplay): ReplayStarts? = starting.value?.takeIf { it.replay === replay }?.starts

    private fun stillOf(replay: LiveReplay): ReplayStill? = when {
        playback.value is LivePlayback.Blocked -> ReplayStill.LOCKED
        startsOf(replay) == null -> ReplayStill.NOT_KNOWN_YET
        startsOf(replay) == ReplayStarts.AT_THE_BEGINNING -> ReplayStill.WHOLE_ONLY
        else -> null
    }

    private fun progressOf(replay: LiveReplay): ReplayProgress {
        val still = stillOf(replay)
        val aimed = aimIn(replay).takeIf { still == null }
        return ReplayProgress(
            at = aimed?.to ?: played.value,
            length = replay.length,
            still = still,
            isAimed = aimed != null,
            aimsForward = aimed?.isForward,
            isToTheMinute = startsOf(replay) == ReplayStarts.ON_THE_MINUTE,
        )
    }

    /** Opens what is aimed at until cancelled; nothing can be aimed at otherwise. */
    internal suspend fun follow() {
        try {
            isFollowed = true
            aim.collectLatest { it?.let { aimed -> settle(aimed) } }
        } finally {
            isFollowed = false
            held.value = null
            aim.value = null
        }
    }

    /** Whether the viewer is aiming at a place in [replay], or about to. */
    internal fun isAimedIn(replay: LiveReplay): Boolean = aimIn(replay) != null || held.value === replay

    /** Returns once he no longer is: [go] was called before, or the place was given up. */
    internal suspend fun awaitChoice(replay: LiveReplay) {
        combine(aim, held) { _, _ -> isAimedIn(replay) }.first { !it }
    }

    /** The last place he went to is asked for now. */
    internal fun onOpening() {
        wentAt = timeSource.markNow()
    }

    private suspend fun settle(aimed: Aim) {
        delay(maxOf(SETTLED, APART - (wentAt?.elapsedNow() ?: APART)))
        held.first { it !== aimed.replay }
        // Another was named as the finger left the line.
        if (aim.value !== aimed) return
        if (movable() === aimed.replay && !aimed.isBack() && !aimed.isPassed()) go(aimed.to)
        // After: the place would otherwise show as the one before for a moment.
        aim.compareAndSet(aimed, null)
    }

    /** Whether the steps came back to where it plays: opening it again would only cut it. */
    private fun Aim.isBack(): Boolean =
        net == Duration.ZERO && (!isBounded || (to - played.value).absoluteValue < FIRST_STEP) && playback.value !is LivePlayback.Failed

    /** Whether the steps led on, to a place that has played since. */
    private fun Aim.isPassed(): Boolean = net != null && net > Duration.ZERO && to <= played.value

    internal companion object {
        /** How long nothing is pressed before the place aimed at is opened. */
        val SETTLED = 1.seconds

        /** Between two moves that open a stream, at least. */
        val APART = 3.seconds

        /** The last place that may be aimed at: closer to the end, there is nothing worth opening. */
        val BEFORE_THE_END = 1.minutes

        /** How far behind now a programme still on air may be aimed at: the archive is a little late. */
        val BEHIND_NOW = 2.minutes

        private val HELD_EVERY = 250.milliseconds
        private val FIRST_STEP = 1.minutes
        private val HALF_A_MINUTE = 30.seconds

        private fun stepOf(steps: Int): Duration = when {
            steps <= 4 -> FIRST_STEP
            steps <= 8 -> 2.minutes
            else -> 5.minutes
        }
    }
}

/** How long its programme is. */
internal val LiveReplay.length: Duration get() = slot.end - slot.start
