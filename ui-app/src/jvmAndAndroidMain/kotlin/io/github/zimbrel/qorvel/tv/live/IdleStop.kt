package io.github.zimbrel.qorvel.tv.live

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import io.github.zimbrel.qorvel.core.device.IdleCount
import io.github.zimbrel.qorvel.core.device.IdleStep
import io.github.zimbrel.qorvel.tv.remote.RemoteTouches
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** What stops playback once nobody touched the remote for a while. */
class IdleSource(
    /** After how many hours, now and each time it changes; null for never. */
    val hours: Flow<Int?>,
    val touches: RemoteTouches,
    /** Whether another window is told over the screen, read as a state: the warning waits for it to go. */
    val isHeld: () -> Boolean = { false },
)

/**
 * Whether the picture of [state] is still, which lets the device sleep: nobody is watching it go on. A channel said not to answer is, even
 * though it is tried again from time to time.
 */
fun isStill(state: LiveState<*>, playback: LivePlayback): Boolean =
    state.paused || playback == LivePlayback.Held || playback is LivePlayback.Failed || playback is LivePlayback.Blocked

/**
 * Counts the time [wanted] plays with nobody at the remote, a still picture aside, and stops it after the delay of [source] and a minute
 * of warning, unless a key comes meanwhile.
 */
class IdleStop(private val source: IdleSource, private val wanted: StateFlow<LiveState<*>>, private val playback: StateFlow<LivePlayback>) {
    /** What is left before playback stops, while the warning shows; null without it. */
    var left by mutableStateOf<Duration?>(null)
        private set

    /** Until cancelled: as long as the app is in front, from nothing each time. [onStop] is told once the time is out. */
    suspend fun run(onStop: () -> Unit) {
        val elapsed = source.touches.elapsed
        val count = IdleCount(elapsed())
        var pressed: Long? = null
        val plays = combine(wanted, playback) { state, plays -> !isStill(state, plays) }
        val shows = combine(plays, snapshotFlow { source.isHeld() }) { isPlaying, isHeld -> isPlaying && !isHeld }.distinctUntilChanged()
        try {
            combine(source.hours, source.touches.presses, shows, ::Triple).collectLatest { (hours, presses, counts) ->
                val now = elapsed()
                if (pressed != null && presses != pressed) count.reset(source.touches.lastAt)
                pressed = presses
                if (counts) count.run(now) else count.hold(now)
                left = null
                val limit = hours?.hours
                if (limit == null || !counts) return@collectLatest
                while (true) {
                    when (val step = count.step(elapsed(), limit)) {
                        is IdleStep.Wait -> {
                            left = null
                            // Read again at each step: the time asleep or behind is not that of the coroutines.
                            delay(step.left.coerceAtMost(STEP))
                        }
                        is IdleStep.Warn -> {
                            left = step.left
                            // Until the next whole second.
                            delay((step.left.inWholeMilliseconds % 1000).milliseconds.takeIf { it.isPositive() } ?: STEP)
                        }
                        IdleStep.Stop -> {
                            left = null
                            onStop()
                            awaitCancellation()
                        }
                    }
                }
            }
        } finally {
            left = null
        }
    }

    fun touch() = source.touches.touch()
}

/** The longest wait between two looks at the time elapsed. */
private val STEP = 1.seconds
