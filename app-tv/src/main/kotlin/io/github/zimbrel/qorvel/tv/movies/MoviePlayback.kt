package io.github.zimbrel.qorvel.tv.movies

import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.resume.ResumeRule
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.StreamGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** What was known of a movie as it was opened: when it was last stopped, and when it was last seen to its end, on any device. */
class MovieKnown(val stoppedAt: Long?, val endedAt: Long?)

/** What the screen of a movie says. */
enum class MovieScreenState {
    /** Nothing of it was seen yet. */
    OPENING,
    PLAYING, PAUSED, FAILED, ENDED,

    /** It played, and waits for what comes next: the network is slow, or it was moved. */
    WAITING,

    /** It played, and is opened again from where it was: it failed, or the app was behind another. */
    RECONNECTING,

    /** Another app has the sound for a moment: it goes on by itself after. */
    HELD,

    /** Its source is being refreshed: it is closed meanwhile, and goes on after. */
    REFRESHING,

    /** What the other devices of the household did with it last is awaited for a moment: nothing of it is asked for yet. */
    HEARING,

    /** Another device of the household may be playing it: nothing was asked of the provider, and only the viewer has it play here. */
    ELSEWHERE,
}

/**
 * Where a movie is, as its bar says.
 *
 * @param canMove whether it can be moved in; null until the stream and its server have told.
 * @param aimsForward which way the viewer is going, null when not choosing where to go.
 * @param isNamed whether the viewer named that place instead of going a way.
 */
data class MovieProgress(val positionMs: Long = 0, val durationMs: Long? = null, val canMove: Boolean? = null, val aimsForward: Boolean? = null, val isNamed: Boolean = false) {
    /** The viewer is still choosing where to go, [positionMs] being that place: nothing has been asked of the provider yet. */
    val isAimed: Boolean get() = aimsForward != null || isNamed
}

/**
 * Plays [movie] on [engine], from [startMs] the first time, then from where it stopped each time it is run again (the app came back in
 * front, or the viewer asks again after a failure): the stream is then opened once, at that position, with the connection of the stream
 * before closed first, and [source] told where it stops as it plays. Everything it does lives in [run]: cancelled, it tells what is left to
 * tell and nothing runs after. The caller stops and releases [engine].
 *
 * @param startMs its start when the viewer asks for it, null when nothing is known of where it was stopped: it may be told until it opens.
 * @param announcedMs as that of [MovieResumeRecorder]; null for what [source] knows of it, if anything.
 */
class MoviePlayback(
    private val engine: PlaybackEngine<*>,
    private val source: MoviePlayerSource,
    private val movie: MovieEntry,
    private val startMs: Long?,
    private val time: TimeSource = TimeSource.Monotonic,
    private val announcedMs: Long? = null,
) {
    private val mutableState = MutableStateFlow(if (source.untilHeard == null) MovieScreenState.OPENING else MovieScreenState.HEARING)
    private val mutableProgress = MutableStateFlow(MovieProgress(startMs ?: 0))
    private val aim = MutableStateFlow<MovieAim?>(null)

    /** Where the movie was last seen, null until it played. */
    private var seenMs: Long? = null

    /** What [seenMs] was as this run began: a notice in the place of the movie leaves it so. */
    private var seenBeforeMs: Long? = null

    /** How long the movie that runs was said to be, null when unknown. */
    private var expectedMs: Long? = null

    /** Whether [source] was told anything since the movie was opened: until then, what it keeps is older than what was seen here. */
    private var isTold = false

    /** Whether it was last near its start: what [source] keeps of it is elsewhere, and is not where the viewer is. */
    private var isHardlyBegun = false

    /** Whether any of it was seen: from then on it is not opened, it goes on. */
    var hasPlayed = false
        private set

    /** What another device told of it and the viewer did not answer yet: it stays asked, though that device may stop meanwhile. */
    private var asked: MovieResume? = null

    /** The viewer answered, and it did not run since. */
    private var isAnswered = false

    /** What was known of it as it was last opened, null until it is: a later stop of another device, or a later end, is of what was done there since. */
    private var known: MovieKnown? = null

    /** What was known of it as the viewer chose it, before anything was awaited to open it: a question may stand between, whose answer runs it again. */
    private var chosen: MovieKnown? = null

    /** Where it was opened, and again where another device had taken it: glances are counted from there. Null while nothing is known of it. */
    private var openedFrom = startMs

    val state: StateFlow<MovieScreenState> = mutableState

    /** What stopped the movie from opening, when it could not be given an address. */
    private var openFailure: Exception? = null

    /** Whether the movie failed because of an engine that does not answer, and what the viewer is to do about it; null for any other failure. */
    val stuck: Stuck?
        get() = when {
            // The failure of this try is the address, whatever the engine of the try before says.
            openFailure != null -> if (openFailure is StreamGate.StillOpenForGoodException) Stuck.QUIT else null
            else -> when ((engine.state.value as? PlaybackState.Failed)?.error) {
                PlaybackError.STUCK -> Stuck.CHANGE_OR_QUIT
                PlaybackError.STUCK_FOR_GOOD -> Stuck.QUIT
                else -> null
            }
        }

    /** What the viewer is to do once libVLC does not answer: change, or quit and open the app again. */
    enum class Stuck { CHANGE_OR_QUIT, QUIT }

    /** The other device that may be playing it, as [MovieScreenState.ELSEWHERE] says: its name, empty when it gave none. */
    var otherDevice: String = ""
        private set

    /** The viewer has it play here all the same, once it is [run] again. */
    fun playAnyway() {
        asked = null
        isAnswered = true
    }

    /** Whether the viewer is to be asked before anything of it is opened. */
    private suspend fun isToBeAsked(): Boolean {
        if (isAnswered) {
            isAnswered = false
            source.answered(movie)
            return false
        }
        source.elsewhere(movie)?.let {
            asked = it
            otherDevice = it.stoppedOn.orEmpty()
        }
        return asked != null
    }

    /**
     * Where it goes on: where it was seen, unless another device went on with it since. Asked for from its start, it starts there. Null when another device ended it
     * since: going on would have it begun again.
     */
    private suspend fun start(): Long? {
        val kept = source.resumeOf(movie)
        val ended = source.endedAt(movie)
        val before = known
        known = MovieKnown(kept?.updatedAt, ended)
        val seen = seenMs
        if (kept == null && ended != null && ended != (before ?: chosen)?.endedAt && (seen ?: openedFrom ?: 0) > 0) return null
        val there = kept?.takeIf { it.stoppedOn != null && it.updatedAt != before?.stoppedAt }?.positionMs
        val from = when {
            // From its start as asked, whatever is kept of it.
            before == null && startMs == 0L -> 0
            there != null -> there
            seen == null -> openedFrom ?: kept?.positionMs ?: 0
            isTold && !isHardlyBegun -> kept?.positionMs ?: seen
            else -> seen
        }
        if (seen == null || there != null) openedFrom = from
        // Asked for from its start, it leaves behind the place that was heard of meanwhile: the viewer is to know of it.
        val late = kept?.takeIf { there != null && before == null && startMs == 0L && it.updatedAt != chosen?.stoppedAt }
        if (before == null || there != null) source.opened(movie, late)
        return from
    }

    /** Read again twice a second while it runs, and at once when the viewer moves. */
    val progress: StateFlow<MovieProgress> = mutableProgress

    /** Opens the movie and follows it until cancelled. */
    suspend fun run() = coroutineScope {
        openFailure = null
        if (known == null && chosen == null) chosen = MovieKnown(source.resumeOf(movie)?.updatedAt, source.endedAt(movie))
        if (asked == null && !isAnswered) source.untilHeard?.let {
            mutableState.value = MovieScreenState.HEARING
            it()
        }
        if (isToBeAsked()) {
            mutableState.value = MovieScreenState.ELSEWHERE
            return@coroutineScope
        }
        mutableState.value = if (hasPlayed) MovieScreenState.RECONNECTING else MovieScreenState.OPENING
        aim.value = null
        val seen = seenMs
        val from = start()
        if (from == null) {
            mutableState.value = MovieScreenState.ENDED
            return@coroutineScope
        }
        mutableProgress.value = MovieProgress(from)
        val item = try {
            source.itemOf(movie, from)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            openFailure = e
            mutableState.value = MovieScreenState.FAILED
            return@coroutineScope
        }
        seenBeforeMs = seen
        expectedMs = announcedMs ?: source.announcedOf(movie)
        val shown = MutableStateFlow<MovieEntry?>(null)
        val recorder = MovieResumeRecorder(engine, shown, time,
            write = { of, positionMs, durationMs -> source.keep(of, positionMs, durationMs); isTold = true; isHardlyBegun = false },
            seen = { source.seen(it); isTold = true; isHardlyBegun = false; known = MovieKnown(known?.stoppedAt, source.endedAt(it)) },
            hardlyBegun = { isHardlyBegun = true },
            announcedMs = expectedMs,
            // Glances of one opening add up: they are counted from where it was opened, not from where this run begins.
            glancedFrom = openedFrom.takeIf { !isTold },
        )
        launch { follow() }
        // The movie is named once its item is prepared, as the recorder wants it.
        engine.prepare(item)
        shown.value = movie
        engine.play()
        launch { aim.collectLatest { if (it != null) go(it, recorder) } }
        try {
            launch {
                while (true) {
                    see()
                    delay(SEEN_EVERY)
                }
            }
            recorder.run()
        } finally {
            see()
        }
    }

    /** Closes the movie while its source is refreshed, once [run] was cancelled: run again, it goes on from where it was. */
    fun setAside() {
        engine.stop()
        mutableState.value = MovieScreenState.REFRESHING
    }

    private suspend fun follow() {
        engine.state.collect { state ->
            if (state == PlaybackState.Playing) hasPlayed = true
            mutableState.value = when (state) {
                PlaybackState.Playing -> MovieScreenState.PLAYING
                PlaybackState.Paused, PlaybackState.Interrupted -> MovieScreenState.PAUSED
                is PlaybackState.Failed -> MovieScreenState.FAILED
                PlaybackState.Idle -> if (mutableState.value == MovieScreenState.PLAYING || mutableState.value == MovieScreenState.PAUSED) MovieScreenState.ENDED else mutableState.value
                PlaybackState.Held -> if (mutableState.value == MovieScreenState.PAUSED) MovieScreenState.PAUSED else MovieScreenState.HELD
                PlaybackState.Preparing -> when (mutableState.value) {
                    MovieScreenState.PLAYING, MovieScreenState.HELD -> if (hasPlayed) MovieScreenState.WAITING else MovieScreenState.OPENING
                    else -> mutableState.value
                }
            }
        }
    }

    private fun see() {
        val state = engine.state.value
        if (state == PlaybackState.Idle || state is PlaybackState.Failed) return
        if (state != PlaybackState.Preparing) sawAt(engine.positionMs)
        val aimed = aim.value
        mutableProgress.value = MovieProgress(aimed?.positionMs ?: engine.positionMs, engine.durationMs, engine.isSeekable, aimed?.isForward)
    }

    /** Where a notice is tells nothing of the movie. Its length may come late: what was seen of it by then is taken back. */
    private fun sawAt(positionMs: Long) {
        seenMs = if (ResumeRule.isStandIn(engine.durationMs, expectedMs)) seenBeforeMs else positionMs
    }

    /** One move once the viewer stops choosing, whatever the presses that led there: each one is a request to the provider. */
    private suspend fun go(to: MovieAim, recorder: MovieResumeRecorder<MovieEntry>) {
        delay(SETTLED_AFTER)
        engine.seekTo(to.positionMs)
        sawAt(to.positionMs)
        recorder.moved(to.positionMs)
        if (aim.compareAndSet(to, null)) see()
    }

    /** The key of play and pause: pauses what plays, plays what is paused. */
    fun toggle() {
        when (engine.state.value) {
            PlaybackState.Playing, PlaybackState.Held -> engine.pause()
            PlaybackState.Paused, PlaybackState.Interrupted -> engine.play()
            else -> Unit
        }
    }

    /** The key that only plays, or only pauses. */
    fun play(isWanted: Boolean) {
        val plays = engine.state.value.let { it == PlaybackState.Playing || it == PlaybackState.Held }
        if (plays != isWanted) toggle()
    }

    /** Aims further on, or further back: by steps that grow as they follow one another the same way. [isHeld] when the key repeats by itself. */
    fun move(forward: Boolean, isHeld: Boolean = false) = move(forward, isHeld, grows = true)

    /** The button that goes ten seconds further on, or further back, however many times it is pressed. */
    fun skip(forward: Boolean) = move(forward, isHeld = false, grows = false)

    private fun move(forward: Boolean, isHeld: Boolean, grows: Boolean) {
        val length = length() ?: return
        val before = aim.value
        if (isHeld && before != null && before.at.elapsedNow() < HELD_EVERY) return
        val from = before?.positionMs ?: engine.positionMs
        val steps = if (grows && before?.isForward == forward) before.steps else 0
        val last = lastOf(length)
        val to = if (forward) (from + stepOf(steps)).coerceAtMost(maxOf(last, from)) else (from - stepOf(steps)).coerceAtLeast(0)
        // At either end already.
        if (before == null && to == from) return
        aimAt(MovieAim(to, forward, if (grows) steps + 1 else 0, time.markNow()))
    }

    /** Aims at [tenths] tenths of the movie. */
    fun moveTo(tenths: Int) {
        val length = length() ?: return
        val to = (length * tenths / 10).coerceAtMost(lastOf(length))
        aimAt(MovieAim(to, isForward = to >= engine.positionMs, steps = 0, time.markNow()))
    }

    private fun aimAt(to: MovieAim) {
        aim.value = to
        see()
    }

    /** How long the movie is, null while it cannot be moved in. */
    private fun length(): Long? = engine.durationMs?.takeIf { engine.isSeekable == true && engine.state.value.let { it != PlaybackState.Idle && it !is PlaybackState.Failed } }

    /** Never so near the end that the movie would close at once. */
    private fun lastOf(length: Long) = (length - BEFORE_THE_END_MS).coerceAtLeast(0)

    /** Where the viewer is going, after so many [steps] one way: none where the place was named. */
    private class MovieAim(val positionMs: Long, val isForward: Boolean, val steps: Int, val at: TimeMark)

    internal companion object {
        /** How long after the last press the movie goes there. */
        val SETTLED_AFTER = 800.milliseconds
        private val SEEN_EVERY = 500.milliseconds

        /** A held key repeats some twenty times a second: this pace can be read. */
        private val HELD_EVERY = 250.milliseconds
        private const val BEFORE_THE_END_MS = 10_000L

        /** How far the step after [steps] others goes: ten seconds at first, two minutes in the end. */
        internal fun stepOf(steps: Int): Long = when {
            steps < 4 -> 10_000
            steps < 8 -> 30_000
            steps < 14 -> 60_000
            else -> 120_000
        }
    }
}
