package io.github.zimbrel.qorvel.ui.movies

import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.resume.ResumeRule
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlin.time.Duration.Companion.milliseconds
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

    /** What the other devices of the household did with it last is awaited for a moment: nothing of it is asked for yet. */
    HEARING,

    /** Another device may be playing it: nothing is open, nor will be, until the viewer says so. */
    ELSEWHERE,
}

/**
 * Where a movie is, as its bar says.
 *
 * @param canMove whether it can be moved in; null until the stream and its server have told.
 * @param aimsForward which way the viewer is going, null when not choosing where to go.
 */
data class MovieProgress(val positionMs: Long = 0, val durationMs: Long? = null, val canMove: Boolean? = null, val aimsForward: Boolean? = null) {
    /** The viewer is still choosing where to go, [positionMs] being that place: nothing has been asked of the provider yet. */
    val isAimed: Boolean get() = aimsForward != null
}

/**
 * What plays one movie.
 *
 * @param itemOf the item to play it from a place: the connection of the stream before is closed, and the address composed now.
 * @param announcedOf how long it was said to be, in milliseconds, by what is known of it already: nothing is asked for it. Null when it is not known.
 * @param elsewhere where another device of the household stopped what is about to play, when it may still be playing it; null otherwise, and once the viewer [answered].
 * @param answered is told that the viewer plays it here all the same.
 * @param endedAt when it was last seen to its end, on any device; null when it never was, or when nobody tells.
 * @param opened is told that the viewer has it play here, once it is known from where: what another device tells of an earlier time is then told of apart.
 * With it goes where another device stopped it, when that was heard of after the viewer had asked for its start.
 * @param untilHeard waits, for a moment at most, for what the other devices of the household did last to be here; null where there are none to hear from.
 * @param awaitingNews held while that is awaited, and while the viewer is asked whether it plays here: nothing is open, and what the others tell is to come first.
 * @param keep tells where it stopped; [seen] that it was seen to its end. One that is hardly begun is told nowhere: what is kept of it stays.
 */
class MoviePlayerSource(
    val itemOf: suspend (movie: MovieEntry, startMs: Long) -> PlaybackItem,
    val keep: suspend (movie: MovieEntry, positionMs: Long, durationMs: Long?) -> Unit,
    val seen: suspend (movie: MovieEntry) -> Unit,
    val resumeOf: suspend (movie: MovieEntry) -> MovieResume?,
    val announcedOf: suspend (movie: MovieEntry) -> Long? = { null },
    val elsewhere: suspend (movie: MovieEntry) -> MovieResume? = { null },
    val answered: suspend (movie: MovieEntry) -> Unit = {},
    val endedAt: suspend (movie: MovieEntry) -> Long? = { null },
    val opened: suspend (movie: MovieEntry, late: MovieResume?) -> Unit = { _, _ -> },
    val untilHeard: (suspend () -> Unit)? = null,
    val awaitingNews: suspend () -> Unit = {},
) {
    /** The same, but for the item, which [itemOf] gives: whatever else this one tells or asks goes with it. */
    fun playing(itemOf: suspend (movie: MovieEntry, startMs: Long) -> PlaybackItem) =
        MoviePlayerSource(itemOf, keep, seen, resumeOf, announcedOf, elsewhere, answered, endedAt, opened, untilHeard, awaitingNews)
}

/**
 * The TV's until both read this one, with what a finger asks for: any place of the movie ([goTo]), and where it is told when asked ([keep]).
 *
 * Plays [movie] on [engine], from [startMs] the first time, then from where it stopped each time it is run again (the app came back in
 * front, or the viewer asks again after a failure): the stream is then opened once, at that position, with the connection of the stream
 * before closed first, and [source] told where it stops as it plays. Everything it does lives in [run]: cancelled, it tells what is left to
 * tell and nothing runs after. The caller stops and releases [engine].
 *
 * @param startMs its start when the viewer asks for it, null when nothing is known of where it was stopped: it may be told until it opens.
 * @param announcedMs as that of [MovieResumeRecorder]; null for what [source] knows of it, if anything.
 * @param hasPlayed whether it was seen already, on a former engine: it is not opened, it goes on.
 * @param known as [MoviePlayback.known] was on that engine, and [chosen] as [MoviePlayback.chosen] was.
 */
internal class MoviePlayback(
    private val engine: PlaybackEngine<*>,
    private val source: MoviePlayerSource,
    private val movie: MovieEntry,
    private val startMs: Long?,
    private val time: TimeSource = TimeSource.Monotonic,
    private val announcedMs: Long? = null,
    hasPlayed: Boolean = false,
    known: MovieKnown? = null,
    chosen: MovieKnown? = null,
) {
    private val mutableState = MutableStateFlow(if (source.untilHeard != null) MovieScreenState.HEARING else openingState(hasPlayed))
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

    /** Whether any of it was seen. */
    var hasPlayed = hasPlayed
        private set

    /** What another device told of it and the viewer did not answer yet: it stays asked, though that device may stop meanwhile. */
    private var asked: MovieResume? = null

    /** The viewer answered, and it did not run since. */
    private var isAnswered = false

    /** What was known of it as it was last opened, null until it is: a later stop of another device, or a later end, is of what was done there since. */
    var known = known
        private set

    /** What was known of it as the viewer chose it, before anything was awaited to open it: a question may stand between, whose answer runs it again, or the app be left. */
    var chosen = chosen
        private set

    /** Where it was opened, and again where another device had taken it: glances are counted from there. Null while nothing is known of it. */
    private var openedFrom = startMs

    /** The other device that may be playing it, as [MovieScreenState.ELSEWHERE] says: its name, empty when it gave none. */
    var otherDevice: String = ""
        private set

    /** What tells where the movie is, null before it runs. */
    private var recording: MovieResumeRecorder<MovieEntry>? = null

    /** Where to open the movie again once this is over: where it was last seen, else where it was to start. */
    val leftAt: Long? get() = seenMs ?: openedFrom

    val state: StateFlow<MovieScreenState> = mutableState

    /** Read again twice a second while it runs, and at once when the viewer moves. */
    val progress: StateFlow<MovieProgress> = mutableProgress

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

    /** Opens the movie and follows it until cancelled. */
    suspend fun run() = coroutineScope {
        if (known == null && chosen == null) chosen = MovieKnown(source.resumeOf(movie)?.updatedAt, source.endedAt(movie))
        // What the viewer answered, or is being asked, is not waited for again.
        val untilHeard = source.untilHeard.takeIf { asked == null && !isAnswered }
        mutableState.value = if (asked != null) MovieScreenState.ELSEWHERE else if (untilHeard != null) MovieScreenState.HEARING else openingState(hasPlayed)
        untilHeard?.invoke()
        if (isToBeAsked()) {
            mutableState.value = MovieScreenState.ELSEWHERE
            return@coroutineScope
        }
        mutableState.value = openingState(hasPlayed)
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
        } catch (_: Exception) {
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
        recording = recorder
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

    /** Aims further on, or further back: by steps that grow as they follow one another the same way. */
    fun move(forward: Boolean) = move(forward, grows = true)

    /** The button that goes ten seconds further on, or further back, however many times it is pressed. */
    fun skip(forward: Boolean) = move(forward, grows = false)

    private fun move(forward: Boolean, grows: Boolean) {
        val length = length() ?: return
        val before = aim.value
        val from = before?.positionMs ?: engine.positionMs
        val steps = if (grows && before?.isForward == forward) before.steps else 0
        val last = lastOf(length)
        val to = if (forward) (from + stepOf(steps)).coerceAtMost(maxOf(last, from)) else (from - stepOf(steps)).coerceAtLeast(0)
        // At either end already.
        if (before == null && to == from) return
        aimAt(MovieAim(to, forward, if (grows) steps + 1 else 0))
    }

    /** Aims at [positionMs]. */
    fun goTo(positionMs: Long) {
        val length = length() ?: return
        val to = positionMs.coerceIn(0, lastOf(length))
        aimAt(MovieAim(to, isForward = to >= engine.positionMs, steps = 0))
    }

    /** Tells now where the movie is, should nothing be told after. */
    suspend fun keep() {
        if (engine.state.value == PlaybackState.Playing || engine.state.value == PlaybackState.Paused) recording?.keep()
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
    private class MovieAim(val positionMs: Long, val isForward: Boolean, val steps: Int)

    internal companion object {
        /** How long after the last press the movie goes there. */
        val SETTLED_AFTER = 800.milliseconds
        private val SEEN_EVERY = 500.milliseconds

        private fun openingState(hasPlayed: Boolean) = if (hasPlayed) MovieScreenState.RECONNECTING else MovieScreenState.OPENING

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
