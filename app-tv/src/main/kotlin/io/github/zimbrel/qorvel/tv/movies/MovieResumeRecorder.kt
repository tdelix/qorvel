package io.github.zimbrel.qorvel.tv.movies

import io.github.zimbrel.qorvel.core.resume.ResumeDecision
import io.github.zimbrel.qorvel.core.resume.ResumeRule
import io.github.zimbrel.qorvel.core.resume.ResumeTrigger
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Keeps where the movie of [movie] stopped, as [ResumeRule] says: read from [engine] every second while it plays, told to [write] or
 * [clear] while it plays, at a pause, as it stops and as another movie replaces it. What is told as it stops is the last position read
 * while it played, for [PlaybackEngine.stop] sends it back to 0.
 *
 * A movie is followed once its item is prepared: set [movie] after [PlaybackEngine.prepare], or the state of the item before is read as its
 * own. A wait or a failure tell nothing. The movie is the one the event came with, never the one the screen shows later.
 *
 * It lives in the scope of [run]: cancelled, it tells what is left to tell, and nothing runs after.
 */
class MovieResumeRecorder<M : Any>(
    private val engine: PlaybackEngine<*>,
    private val movie: StateFlow<M?>,
    private val time: TimeSource = TimeSource.Monotonic,
    private val write: suspend (movie: M, positionMs: Long, durationMs: Long?) -> Unit,
    private val clear: suspend (movie: M) -> Unit,
) {
    private var following: Following? = null

    /** Runs until cancelled. */
    suspend fun run(): Nothing = movie.collectLatest { followed ->
        following = followed?.let(::Following)
        following?.run()
    }

    /** The viewer moved to [positionMs] in the movie that plays: told at once, for the movie may be left before it plays from there. */
    suspend fun moved(positionMs: Long) {
        following?.moved(positionMs)
    }

    private inner class Following(private val of: M) {
        private val origin = time.markNow()
        private var position = 0L
        private var duration: Long? = null

        /** Whether it played: until then the position of the engine is that of nothing. */
        private var played = false
        private var writtenAt = 0L
        private var writtenPosition = 0L

        /** Unknown at first: what a former session kept is there, or not. */
        private var stored = true

        /** The position of the last pause or stop told, until it plays again. */
        private var settledAt: Long? = null

        private fun now() = origin.elapsedNow().inWholeMilliseconds

        private fun read() {
            position = engine.positionMs
            engine.durationMs?.let { duration = it }
        }

        suspend fun moved(to: Long) {
            if (!played) return
            position = to
            tell(ResumeTrigger.PAUSE)
        }

        suspend fun run() {
            try {
                engine.state.collectLatest { state ->
                    when (state) {
                        PlaybackState.Playing -> play()
                        PlaybackState.Paused, PlaybackState.Interrupted -> if (played) {
                            read()
                            tell(ResumeTrigger.PAUSE)
                        }
                        PlaybackState.Idle -> if (played) tell(ResumeTrigger.STOP)
                        else -> Unit
                    }
                }
            } finally {
                // The screen goes: what the engine says now may be after its stop.
                if (played && settledAt != position) withContext(NonCancellable) {
                    if (engine.state.value.let { it == PlaybackState.Playing || it == PlaybackState.Paused }) read()
                    tell(ResumeTrigger.STOP)
                }
            }
        }

        private suspend fun play() {
            read()
            val first = !played
            if (first) {
                played = true
                writtenPosition = position
            }
            // After a pause the thirty seconds start again; after a wait they go on.
            if (first || settledAt != null) writtenAt = now()
            settledAt = null
            while (true) {
                delay(TICK)
                read()
                tell(ResumeTrigger.PLAYING)
            }
        }

        private suspend fun tell(trigger: ResumeTrigger) {
            if (trigger != ResumeTrigger.PLAYING) settledAt = position
            when (ResumeRule.decide(position, duration, writtenAt, writtenPosition, now(), trigger)) {
                ResumeDecision.Write -> {
                    withContext(NonCancellable) { write(of, position, duration) }
                    writtenAt = now()
                    writtenPosition = position
                    stored = true
                }
                ResumeDecision.Clear -> if (stored) {
                    withContext(NonCancellable) { clear(of) }
                    stored = false
                }
                ResumeDecision.Nothing -> Unit
            }
        }
    }

    private companion object {
        val TICK = 1.seconds
    }
}
