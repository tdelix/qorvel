package io.github.zimbrel.qorvel.tv.movies

import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlin.time.TimeSource

/** What the screen of a movie says. */
enum class MovieScreenState { OPENING, PLAYING, PAUSED, FAILED, ENDED }

/**
 * Plays [movie] on [engine], from [startMs] the first time, then from where it stopped each time it is run again (the app came back in
 * front): the stream is then opened once, at that position, with the connection of the stream before closed first, and [source] told where it
 * stops as it plays. Everything it does lives in [run]: cancelled, it tells what is left to tell and nothing runs after. The caller stops
 * and releases [engine].
 */
class MoviePlayback(
    private val engine: PlaybackEngine<*>,
    private val source: MoviePlayerSource,
    private val movie: MovieEntry,
    private val startMs: Long,
    private val time: TimeSource = TimeSource.Monotonic,
) {
    private val mutableState = MutableStateFlow(MovieScreenState.OPENING)
    private var isFirst = true

    val state: StateFlow<MovieScreenState> = mutableState

    /** Opens the movie and follows it until cancelled. */
    suspend fun run() = coroutineScope {
        mutableState.value = MovieScreenState.OPENING
        val from = if (isFirst) startMs else source.resumeOf(movie)?.positionMs ?: 0
        isFirst = false
        val item = try {
            source.itemOf(movie, from)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            mutableState.value = MovieScreenState.FAILED
            return@coroutineScope
        }
        val shown = MutableStateFlow<MovieEntry?>(null)
        launch { follow() }
        // The movie is named once its item is prepared, as the recorder wants it.
        engine.prepare(item)
        shown.value = movie
        engine.play()
        MovieResumeRecorder(engine, shown, time, write = source.keep, clear = source.forget).run()
    }

    private suspend fun follow() {
        engine.state.collect { state ->
            mutableState.value = when (state) {
                PlaybackState.Playing -> MovieScreenState.PLAYING
                PlaybackState.Paused, PlaybackState.Interrupted -> MovieScreenState.PAUSED
                is PlaybackState.Failed -> MovieScreenState.FAILED
                PlaybackState.Idle -> if (mutableState.value == MovieScreenState.PLAYING || mutableState.value == MovieScreenState.PAUSED) MovieScreenState.ENDED else mutableState.value
                else -> if (mutableState.value == MovieScreenState.PLAYING) MovieScreenState.OPENING else mutableState.value
            }
        }
    }

    /** The key of play and pause: pauses what plays, plays what is paused. */
    fun toggle() {
        when (engine.state.value) {
            PlaybackState.Playing, PlaybackState.Held -> engine.pause()
            PlaybackState.Paused, PlaybackState.Interrupted -> engine.play()
            else -> Unit
        }
    }
}
