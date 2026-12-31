package io.github.zimbrel.qorvel.ui.movies

import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.live.LiveState
import io.github.zimbrel.qorvel.tv.live.TrackChoices
import io.github.zimbrel.qorvel.tv.live.TracksLeft
import io.github.zimbrel.qorvel.tv.live.holdFor
import io.github.zimbrel.qorvel.tv.live.openLive
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.ui.live.HasTracks
import kotlin.time.TimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * What the screen of a movie that plays lives on, as [io.github.zimbrel.qorvel.ui.live.LiveSession] is for a channel: one engine, made and
 * released by the caller, [movie] played from [startMs], and what the touches changed of its controls. Nothing runs before [start], nor once
 * [close]d but the writing of where the movie stopped. [tracksLeft] is what was chosen of its tracks on a former engine, and
 * [hasPlayed] whether it was seen on it, [known] being what was known of it there, and [chosen] as it was chosen.
 */
class MovieSession(
    private val scope: CoroutineScope,
    private val engine: PlaybackEngine<*>,
    private val source: MoviePlayerSource,
    val movie: MovieTitle,
    startMs: Long?,
    startsFullscreen: Boolean = false,
    time: TimeSource = TimeSource.Monotonic,
    tracksLeft: TracksLeft? = null,
    hasPlayed: Boolean = false,
    known: MovieKnown? = null,
    chosen: MovieKnown? = null,
) : HasTracks {
    private val played = MoviePlayback(engine, source, movie.entry, startMs, time, hasPlayed = hasPlayed, known = known, chosen = chosen)
    private val mutableFullscreen = MutableStateFlow(startsFullscreen)
    private val mutableControls = MutableStateFlow(true)
    private val mutablePlayback = MutableStateFlow<LivePlayback>(LivePlayback.Loading)
    private var job: Job? = null
    private var closed = false

    /** Completed by the viewer who plays again a movie that was closed while it was paused; null while none waits so. */
    private var wanting: CompletableDeferred<Unit>? = null

    val state: StateFlow<MovieScreenState> get() = played.state
    val progress: StateFlow<MovieProgress> get() = played.progress

    override val offeredTracks: StateFlow<List<PlaybackTrack>> get() = engine.tracks
    override val playingTracks: StateFlow<Map<TrackKind, PlaybackTrack>> get() = engine.playing

    /** Until the viewer is done with the movie. */
    override val tracks = TrackChoices(engine, tracksLeft)

    /** Whether the viewer wants the picture alone in the window. */
    val fullscreen: StateFlow<Boolean> = mutableFullscreen.asStateFlow()

    /** Whether the controls are over a picture that is alone in the window. */
    val controls: StateFlow<Boolean> = mutableControls.asStateFlow()

    /** The same movie as what counts the time nobody touches the screen reads a channel: [playback] alone changes. */
    val wanted: StateFlow<LiveState<MovieTitle>> = MutableStateFlow(openLive(movie)).asStateFlow()
    val playback: StateFlow<LivePlayback> = mutablePlayback.asStateFlow()

    /** Where to open the movie again once this is closed. */
    val leftAt: Long? get() = played.leftAt

    /** What was known of it as it was opened, null before that. */
    val known: MovieKnown? get() = played.known

    /** What was known of it as the viewer chose it: all there is of it until it opens. */
    val chosen: MovieKnown? get() = played.chosen

    /** Whether any of it was seen. */
    val hasPlayed: Boolean get() = played.hasPlayed

    /** Once only, and never after [close]. */
    fun start() {
        if (closed || job != null) return
        job = scope.launch { run() }
    }

    private suspend fun run() = coroutineScope {
        launch {
            state.collect {
                mutablePlayback.value = when (it) {
                    MovieScreenState.OPENING, MovieScreenState.HEARING, MovieScreenState.WAITING, MovieScreenState.RECONNECTING, MovieScreenState.HELD -> LivePlayback.Loading
                    MovieScreenState.PLAYING -> LivePlayback.Playing
                    MovieScreenState.PAUSED, MovieScreenState.FAILED, MovieScreenState.ENDED, MovieScreenState.ELSEWHERE -> LivePlayback.Held
                }
            }
        }
        launch { tracks.follow() }
        launch { holdFor(state.map { movie.takeIf { _ -> it == MovieScreenState.HEARING || it == MovieScreenState.ELSEWHERE } }, source.awaitingNews) }
        played.run()
    }

    fun toggle() = ifOpen { if (state.value == MovieScreenState.ELSEWHERE) playAnyway() else if (!goesOn()) played.toggle() }

    fun play(isWanted: Boolean) = ifOpen { if (wanting == null) played.play(isWanted) else if (isWanted) goesOn() }

    /** The name of the device that may be playing it, for [MovieScreenState.ELSEWHERE]. */
    val otherDevice: String get() = played.otherDevice

    /** The viewer has it play here though another device may be playing it. */
    fun playAnyway() = ifOpen {
        if (state.value == MovieScreenState.ELSEWHERE) {
            played.playAnyway()
            reopen(isWanted = true)
        }
    }

    /** Whether a movie closed while paused was waiting for this. */
    private fun goesOn(): Boolean = wanting?.complete(Unit) == true

    /** Ten seconds further on or back, however many times. */
    fun skip(forward: Boolean) = ifOpen { played.skip(forward) }

    /** The same by the arrows of a keyboard: further at each step as they follow one another. */
    fun move(forward: Boolean) = ifOpen { played.move(forward) }

    fun goTo(positionMs: Long) = ifOpen { played.goTo(positionMs) }

    /** The app may be gone soon: where the movie is, is written now. */
    fun keep() = ifOpen { scope.launch(start = CoroutineStart.UNDISPATCHED) { played.keep() } }

    /** Opens again, from where it was, a movie that failed. */
    fun retry() = ifOpen { reopen(isWanted = true) }

    /**
     * Closes the stream and asks for the movie again, from where it was: what gives its address says when it may play. One that is paused
     * waits for the viewer too; one that failed, or is over, is closed already.
     */
    fun restart() = ifOpen {
        if (state.value != MovieScreenState.FAILED && state.value != MovieScreenState.ENDED) reopen(isWanted = state.value != MovieScreenState.PAUSED)
    }

    private fun reopen(isWanted: Boolean) {
        val before = job ?: return
        before.cancel()
        engine.stop()
        val wait = if (isWanted) null else CompletableDeferred<Unit>()
        wanting = wait
        job = scope.launch {
            before.join()
            wait?.await()
            wanting = null
            run()
        }
    }

    fun showWhole(isWhole: Boolean) {
        mutableFullscreen.value = isWhole
        mutableControls.value = true
    }

    fun showControls(areShown: Boolean) {
        mutableControls.value = areShown
    }

    /** The stream stops at once; where it was is told from the last second it played. */
    fun close() {
        if (closed) return
        closed = true
        job?.cancel()
        engine.stop()
    }

    private fun ifOpen(act: () -> Unit) {
        if (!closed) act()
    }
}
