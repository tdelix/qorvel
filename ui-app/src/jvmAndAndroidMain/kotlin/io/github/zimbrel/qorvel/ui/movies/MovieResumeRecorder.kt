package io.github.zimbrel.qorvel.ui.movies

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
import kotlin.math.abs
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * The TV's until both read this one, with what the app asks for as it is about to go ([keep]): to be changed there and here at once.
 *
 * Keeps where the movie of [movie] stopped, as [ResumeRule] says: read from [engine] every second while it plays, told to [write] or, when
 * it reached its end, to [seen] while it plays, at a pause, as it stops and as another movie replaces it. One that is near its start then is
 * told to [hardlyBegun], and forgets nothing. What is told as it stops is the last position read while it played, for
 * [PlaybackEngine.stop] sends it back to 0.
 *
 * A movie is followed once its item is prepared: set [movie] after [PlaybackEngine.prepare], or the state of the item before is read as its
 * own. A wait or a failure tell nothing. The movie is the one the event came with, never the one the screen shows later.
 *
 * Nothing is told of a stream far shorter than [announcedMs], the length its movie was said to have: it is something else.
 *
 * Nor of a movie left at once, less than [ResumeRule.FLOOR_MS] from [glancedFrom], where it opened, unless its end is there or the viewer
 * moved in it: it was opened by mistake. Null for it to be told as any other.
 *
 * It lives in the scope of [run]: cancelled, it tells what is left to tell, and nothing runs after.
 */
internal class MovieResumeRecorder<M : Any>(
    private val engine: PlaybackEngine<*>,
    private val movie: StateFlow<M?>,
    private val time: TimeSource = TimeSource.Monotonic,
    private val write: suspend (movie: M, positionMs: Long, durationMs: Long?) -> Unit,
    private val seen: suspend (movie: M) -> Unit,
    private val hardlyBegun: (movie: M) -> Unit = {},
    private val announcedMs: Long? = null,
    private val glancedFrom: Long? = null,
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

    /** The app may be gone soon: where the movie is, is told now, unless it is a glance still. */
    suspend fun keep() {
        following?.keep()
    }

    private inner class Following(private val of: M) {
        private val origin = time.markNow()
        private var position = 0L
        private var duration: Long? = null

        /** Whether it played: until then the position of the engine is that of nothing. */
        private var played = false
        private var writtenAt = 0L
        private var writtenPosition = 0L

        /** Whether its end was told, since the last position kept. */
        private var toldSeen = false

        /** Whether it is more than a glance: once it is, it stays so. */
        private var isWatched = glancedFrom == null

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
            isWatched = true
            tell(ResumeTrigger.PAUSE)
        }

        suspend fun keep() {
            if (!played) return
            read()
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
            if (ResumeRule.isStandIn(duration, announcedMs)) return
            if (glancedFrom != null && abs(position - glancedFrom) >= ResumeRule.FLOOR_MS) isWatched = true
            if (!isWatched && !ResumeRule.isSeen(position, duration)) return
            when (ResumeRule.decide(position, duration, writtenAt, writtenPosition, now(), trigger)) {
                ResumeDecision.Write -> {
                    withContext(NonCancellable) { write(of, position, duration) }
                    writtenAt = now()
                    writtenPosition = position
                    toldSeen = false
                }
                ResumeDecision.Seen -> if (!toldSeen) {
                    withContext(NonCancellable) { seen(of) }
                    toldSeen = true
                }
                ResumeDecision.HardlyBegun -> hardlyBegun(of)
                ResumeDecision.Nothing -> Unit
            }
        }
    }

    private companion object {
        val TICK = 1.seconds
    }
}
