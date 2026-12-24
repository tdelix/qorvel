package io.github.zimbrel.qorvel.tv.live

import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.tv.player.Delivered
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.StreamGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** What the live screen says of the channel it plays. */
sealed interface LivePlayback {
    data object Loading : LivePlayback

    /** It plays, or would if it were not paused. */
    data object Playing : LivePlayback

    /** Its stream gave nothing for a while, or broke off: it is closed and opened again, under the last picture. */
    data object Reconnecting : LivePlayback

    /** Its source is being refreshed: it is closed meanwhile, and opened again after, under the last picture. */
    data object Refreshing : LivePlayback

    /** Another app has the sound for a moment, the channel waits under its last picture. */
    data object Held : LivePlayback

    /**
     * [retrying]: the channel does not answer, and is tried again by itself from time to time; otherwise only when the viewer asks.
     * [offersLibVlc]: Media3, which nobody chose, cannot read it; libVLC may, once the viewer asks for it.
     */
    data class Failed(val cause: LiveFailure, val retrying: Boolean, val offersLibVlc: Boolean = false) : LivePlayback

    /**
     * Nothing plays: the programme is meant to be seen from [age] on, more than the profile allows, or has no rating on an adult channel when
     * null. One for each programme: no two are equal.
     */
    class Blocked(val age: Int?, val isAwaited: Boolean = false) : LivePlayback
}

/** The line [line] went on with its quality [to] by itself, its quality before having broken off. */
class QualitySwitch<C : Any>(val line: C, val to: C)

/** Why a channel does not play. */
sealed interface LiveFailure {
    /** Its address could not be composed. */
    data class Address(val failure: Exception) : LiveFailure

    /** [httpStatus] is what the server answered the stream with, when it answered a status. */
    data class Stream(val error: PlaybackError, val httpStatus: Int? = null) : LiveFailure

    /** The stream came to its end, which a live channel has not. */
    data object Ended : LiveFailure

    /** The stream stays open but gives nothing: no new picture, or too few bytes for one. */
    data object Stalled : LiveFailure

    /** The provider has nothing to play for this replay: it left its archive, or never was in it. */
    data object NoReplay : LiveFailure
}

/**
 * Plays on [engine] what the viewer asks for: the channel of [wanted] and whether it is paused. A channel that ends, breaks off on the
 * network or stalls ([STALLED_AFTER] without anything new while it is to play) is closed, then opened again: at once, then [RETRY_DELAYS]
 * apart, said not to answer from the [UNANSWERED_FROM]th failure on, and tried again every [RETRY_DELAYS]' last as long as it is asked
 * for, or at once on [retry]. Never after a status of the provider: only [retry] tries again then. Its address is composed by [itemOf]
 * for each try and never kept: a portal's is good for one play. A line of several qualities plays the one [LiveState.variant] names, its
 * own otherwise; what [blockedBy] and [replayOf] are asked of is the line. Where its quality stalls or breaks off on the way or in the
 * device, the line goes on with the next of [qualitiesOf] instead of trying again, never back to a better one, and with none tried by
 * itself less than [SWITCH_AGAIN_AFTER] before; [switched] tells it. Never after a status either: all are on the same server.
 *
 * A replay has the place of the live until its end, then gives it back. Its address comes from [replayOf], past what was seen of it.
 *
 * Nothing is asked for what [blockedBy] tells not to play, and what plays stops as soon as it does; null lets it play. Under it, a replay
 * ends with its programme: the recording may hold the next one too.
 *
 * [whileFree] runs what plays a quality, address included, whenever its source is not being refreshed, and closes it first when it is: it
 * then opens again, a replay from where it was.
 *
 * What the system pauses is paused in [wanted] too: the screen shows it, and one press resumes.
 *
 * [engineOf] a line is what reads it, all its qualities and its replays. Another choice closes what plays, and opens it again with that
 * engine, on the quality the viewer had asked for; one that [waits], as nobody made it in front of the screen, leaves what plays as it is and
 * holds from the next time that the line is opened, tried again included. Nothing here ever changes engine by itself: where Media3, chosen by nobody, cannot read
 * the format of a line, in any quality tried, [LivePlayback.Failed.offersLibVlc] tells it.
 *
 * [marks] are told of each zap, for whoever times it.
 */
class LivePlayer<C : Any>(
    private val engine: PlaybackEngine<*>,
    private val wanted: MutableStateFlow<LiveState<C>>,
    private val blockedBy: ((channel: C, replay: LiveReplay?) -> Flow<LivePlayback.Blocked?>)? = null,
    private val replayOf: suspend (channel: C, slot: ReplaySlot, seen: Duration) -> ReplayItem? = { _, _, _ -> null },
    private val qualitiesOf: (line: C) -> List<C> = { emptyList() },
    private val timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
    private val marks: ZapMarks = ZapMarks.NONE,
    private val engineOf: ((line: C) -> Flow<EngineChoice>)? = null,
    private val waits: (line: C) -> Boolean = { false },
    private val whileFree: suspend (quality: C, stop: () -> Unit, play: suspend () -> Unit) -> Unit = { _, _, play -> play() },
    private val itemOf: suspend (channel: C) -> PlaybackItem,
) {
    private val mutableSwitched = MutableStateFlow<QualitySwitch<C>?>(null)

    /** The last quality the line went on with by itself; a new one at each switch. */
    val switched: StateFlow<QualitySwitch<C>?> = mutableSwitched.asStateFlow()

    /** When each quality was last tried by a switch, or broke off. */
    private val tried = HashMap<C, ComparableTimeMark>()

    /** What the last switch asked for, until it is asked. */
    private var switchingTo: Asked<C>? = null

    /** What the viewer asked for, before any switch of quality; and whether the engine could not read one of the qualities since. */
    private var before: Asked<C>? = null
    private var hasUnread = false

    /** What reads the line, null until it is asked for. */
    private var engineInUse: EngineChoice? = null

    /** What the viewer chose of the tracks of the channel, until another one is asked for. */
    val tracks = TrackChoices(engine)

    private val mutablePlayed = MutableStateFlow(wanted.value.replay?.startAt ?: Duration.ZERO)

    /** How much of the replay was seen: the engine only knows where it is in what it was last given. */
    val played: StateFlow<Duration> = mutablePlayed.asStateFlow()

    private val mutablePlayback = MutableStateFlow<LivePlayback>(LivePlayback.Loading)
    private val retries = Channel<Unit>(Channel.CONFLATED)
    private var last: Asked<C>? = null

    /** Whether the replay last given can go on from where it stops. */
    private var goesOn = true

    val playback: StateFlow<LivePlayback> = mutablePlayback.asStateFlow()

    private val prepared: Boolean
        get() = engine.state.value.let { it != PlaybackState.Idle && it !is PlaybackState.Failed }

    /** Tries a failed channel again, without waiting. */
    fun retry() {
        retries.trySend(Unit)
    }

    /** Plays until cancelled; the engine is then left as it is, for the caller to stop or release. */
    suspend fun run() = wanted.map { it.asked.line }.distinctUntilChanged().collectLatest { line ->
        coroutineScope {
            // One for all the qualities of the line: what the PIN let play goes on in another one.
            val blocks = (blockedBy?.invoke(line.channel, line.replay) ?: flowOf(null)).shareIn(this, SharingStarted.Eagerly, replay = 1)
            wanted.map { it.asked }.filter { it.line == line }.distinctUntilChanged().collectLatest { playUnless(blocks, it) }
        }
    }

    /** Plays [asked] whenever the last of [blocks] is null. */
    private suspend fun playUnless(blocks: Flow<LivePlayback.Blocked?>, asked: Asked<C>) {
        marks.asked()
        val switching = asked == switchingTo
        switchingTo = null
        // What the viewer asks for may be switched to again at once.
        if (!switching) {
            tried.remove(asked.played)
            before = asked
            hasUnread = false
        }
        leaveFor(asked, switching)
        blocks.collectLatest { blocked ->
            if (blocked == null) {
                whileFree(asked.played, ::setAside) { watchWithItsEngine(asked) }
            } else {
                engine.stop()
                mutablePlayback.value = blocked
            }
        }
    }

    private fun setAside() {
        if (prepared) engine.stop()
        mutablePlayback.value = LivePlayback.Refreshing
    }

    private fun leaveFor(asked: Asked<C>, switching: Boolean) {
        // Stopped, not paused: the provider gets back the one connection it may allow before the next address is asked, which may
        // take requests (a portal's session, a replay's link).
        if (prepared) engine.stop()
        if (asked.channel != last?.channel) tracks.forget()
        // The same one is back in front: it goes on.
        if (asked != last) mutablePlayed.value = asked.replay?.startAt ?: Duration.ZERO
        last = asked
        // The same line, opened again under its last picture.
        mutablePlayback.value = if (switching) LivePlayback.Reconnecting else LivePlayback.Loading
    }

    private suspend fun watchWithItsEngine(asked: Asked<C>) {
        engineInUse = null
        enginesFor(asked).filter { it != engineInUse && (engineInUse == null || !waits(asked.channel)) }.collectLatest { choice ->
            val isAnother = engineInUse != null
            engineInUse = choice
            if (isAnother) {
                // Closed before the other engine asks for anything.
                if (prepared) engine.stop()
                mutablePlayback.value = LivePlayback.Loading
                // It may read what the one before could not.
                hasUnread = false
                tried.clear()
                if (backToAsked(asked)) return@collectLatest
            }
            watch(asked)
        }
    }

    private fun enginesFor(asked: Asked<C>): Flow<EngineChoice> = engineOf?.invoke(asked.channel) ?: flowOf(EngineChoice.AUTOMATIC)

    /** What reads [asked] now that no stream of it is open: a choice that waited for that holds from here on. */
    private suspend fun engineFor(asked: Asked<C>): EngineChoice = enginesFor(asked).first().also {
        if (it != engineInUse) {
            engineInUse = it
            hasUnread = false
            tried.clear()
        }
    }

    /** Back to the quality the viewer had asked for before those of [asked] were tried; false when it is the one. */
    private fun backToAsked(asked: Asked<C>): Boolean {
        val first = before?.takeIf { asked.replay == null && it.replay == null && it.channel == asked.channel && it != asked } ?: return false
        wanted.update { if (it.asked == asked) it.copy(variant = first.variant) else it }
        return true
    }

    private suspend fun watch(asked: Asked<C>) {
        if (mutablePlayback.value != LivePlayback.Reconnecting) mutablePlayback.value = LivePlayback.Loading
        var failures = 0
        while (true) {
            // Nothing is asked for a paused channel: its address would be spent, or its stream left behind.
            plays(asked).first { it }
            val engineChoice = engineFor(asked)
            val cause = play(asked, engineChoice, onSteady = { failures = 0 })
            // Another try would take the sound back from the app that borrowed it.
            if (mutablePlayback.value == LivePlayback.Held) pause(asked)
            // Closed before anything else is asked, or waited for: the provider counts the connection that stalled until it is.
            if (engine.state.value != PlaybackState.Idle) engine.stop()
            if (!plays(asked).first()) {
                failures = 0
                mutablePlayback.value = LivePlayback.Loading
                continue
            }
            if (asked.replay?.isOver(cause) == true) {
                wanted.update { if (it.asked == asked) openLive(it.channel, it.group) else it }
                return
            }
            if (cause is LiveFailure.Stream && cause.error == PlaybackError.FORMAT) hasUnread = true
            if (cause.switches()) {
                val next = nextQuality(asked)
                if (next != null) return switchTo(asked, next)
            }
            val pause = if (cause.mayPass()) retryDelay(failures++) else null
            // The first tries are said quietly, over the last picture.
            if (pause != null && failures < UNANSWERED_FROM) {
                mutablePlayback.value = LivePlayback.Reconnecting
                delay(pause)
                continue
            }
            // What was asked before this failure, during a try or of another channel, is not for it.
            retries.tryReceive()
            mutablePlayback.value = LivePlayback.Failed(cause, retrying = pause != null, offersLibVlc = engineChoice == EngineChoice.AUTOMATIC && mayBeRead(cause))
            val asked = if (pause == null) retries.receive() else withTimeoutOrNull(pause) { retries.receive() }
            if (asked != null) {
                failures = 0
                mutablePlayback.value = LivePlayback.Loading
            }
        }
    }

    /** Plays what is [asked] until it ends or fails, and says why. */
    private suspend fun play(asked: Asked<C>, engineChoice: EngineChoice, onSteady: () -> Unit): LiveFailure {
        val replay = asked.replay
        if (replay != null && played.value >= replay.length) return LiveFailure.Ended
        val item = try {
            if (replay == null) {
                itemOf(asked.played)
            } else {
                val given = replayOf(asked.channel, replay.slot, played.value) ?: return LiveFailure.NoReplay
                mutablePlayed.value = given.from
                goesOn = given.fromAnyTime
                given.item
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return LiveFailure.Address(e)
        }
        engine.prepare(item.readBy(engineChoice))
        return coroutineScope {
            // At once, before the engine does anything: it keeps the play or pause of the previous channel.
            launch(start = CoroutineStart.UNDISPATCHED) {
                plays(asked).collect { if (prepared) if (it) engine.play() else engine.pause() }
            }
            launch { engine.state.collectLatest { follow(asked, it, onSteady) } }
            launch { tracks.follow() }
            launch { engine.videoSize.first { it != null }; marks.firstImage() }
            launch { engine.state.collect { if (it == PlaybackState.Playing) marks.playing() } }
            val over = if (replay == null || blockedBy == null) emptyFlow() else played.filter { it >= replay.length }.map { PlaybackState.Idle }
            val stalled = flow<Any> { awaitStall(asked); emit(LiveFailure.Stalled) }
            val end = merge(engine.state, over, stalled).first { it == PlaybackState.Idle || it is PlaybackState.Failed || it == LiveFailure.Stalled }
            coroutineContext.cancelChildren()
            when {
                end == LiveFailure.Stalled -> LiveFailure.Stalled
                end is PlaybackState.Failed -> LiveFailure.Stream(end.error, end.httpStatus)
                // Nothing came of it: the live in its place would pass for the programme.
                replay != null && played.value == Duration.ZERO -> LiveFailure.NoReplay
                else -> LiveFailure.Ended
            }
        }
    }

    /** The quality after the one [asked] plays that may be tried now, none for a replay, which is the line's. */
    private fun nextQuality(asked: Asked<C>): C? {
        if (asked.replay != null) return null
        val qualities = qualitiesOf(asked.channel)
        val at = qualities.indexOf(asked.played)
        if (at < 0) return null
        val now = timeSource.markNow()
        // After it only: a better one would be one more connection than the viewer asked for.
        return qualities.drop(at + 1).firstOrNull { quality -> tried[quality]?.let { now - it >= SWITCH_AGAIN_AFTER } ?: true }
    }

    /** Plays [next] in place of the quality of [asked], whose stream is closed. */
    private fun switchTo(asked: Asked<C>, next: C) {
        val now = timeSource.markNow()
        tried[asked.played] = now
        val to = Asked(asked.channel, null, next)
        while (true) {
            val current = wanted.value
            // Something else asked for meanwhile has the last word.
            if (current.asked != asked) {
                switchingTo = null
                return
            }
            // Before: what is asked now replaces this play.
            switchingTo = to
            if (wanted.compareAndSet(current, current.copy(variant = next))) break
        }
        tried[next] = now
        mutableSwitched.value = QualitySwitch(asked.channel, next)
    }

    private suspend fun follow(asked: Asked<C>, state: PlaybackState, onSteady: () -> Unit) {
        when (state) {
            PlaybackState.Playing -> {
                mutablePlayback.value = LivePlayback.Playing
                coroutineScope {
                    if (asked.replay != null) launch { countPlayed() }
                    delay(STEADY)
                    onSteady()
                }
            }
            PlaybackState.Paused -> mutablePlayback.value = LivePlayback.Playing
            // A failure, or a reconnection, stays said until the channel plays.
            PlaybackState.Preparing -> mutablePlayback.update { if (it is LivePlayback.Failed || it == LivePlayback.Reconnecting) it else LivePlayback.Loading }
            PlaybackState.Held -> mutablePlayback.value = LivePlayback.Held
            PlaybackState.Interrupted -> {
                // A failure said until now would hide the pause, and take the press that resumes for a retry.
                mutablePlayback.value = LivePlayback.Loading
                pause(asked)
            }
            PlaybackState.Idle, is PlaybackState.Failed -> Unit
        }
    }

    /**
     * Returns once [asked] gave nothing new for [STALLED_AFTER] while it was to play, loading included: no new picture, or, before its
     * tracks are known and for a channel without a picture, fewer than [FEWEST_BYTES]. A pause, a wait for the sound, starts the time again.
     */
    private suspend fun awaitStall(asked: Asked<C>) {
        // One a second, the oldest [STALLED_AFTER] ago.
        val seen = ArrayDeque<Delivered>()
        while (true) {
            if (isToPlay(asked)) seen.addLast(engine.delivered()) else seen.clear()
            if (seen.size > STALL_CHECKS) {
                val before = seen.removeFirst()
                val now = seen.last()
                val pictured = engine.streamInfo.value?.hasPicture == true
                val stalled = now.frames == before.frames && (pictured || now.bytes - before.bytes < FEWEST_BYTES)
                if (stalled) return
            }
            delay(STALL_CHECK)
        }
    }

    /** Whether [asked] is to give pictures now: neither paused, nor waiting for the sound, nor replaced. */
    private fun isToPlay(asked: Asked<C>): Boolean = wanted.value.let { it.asked == asked && !it.paused } &&
        engine.state.value.let { it == PlaybackState.Playing || it == PlaybackState.Preparing }

    private suspend fun countPlayed(): Nothing {
        while (true) {
            delay(PLAYED_STEP)
            mutablePlayed.value += PLAYED_STEP
        }
    }

    /**
     * Whether the live follows. Past the end of the programme, or nearly, whatever stops the recording is its end. A server may also
     * close the stream long before, and the rest is then asked for; not where it would be the whole programme again, over and over
     * when its recording is the shorter one.
     */
    private fun LiveReplay.isOver(cause: LiveFailure): Boolean = when {
        played.value == Duration.ZERO -> false
        length - played.value <= END_MARGIN -> true
        else -> cause == LiveFailure.Ended && !goesOn
    }

    /** The system's pause, unless something else was asked for since. */
    private fun pause(asked: Asked<C>) = wanted.update { if (it.asked == asked) it.pause() else it }

    /** Whether [asked] is to be heard; false as soon as something else is asked for, before this one is left. */
    private fun plays(asked: Asked<C>): Flow<Boolean> = wanted.map { it.asked == asked && !it.paused }.distinctUntilChanged()

    /**
     * Whether another try may do better: only for the network, cut or too slow. Not for what this device cannot read nor for
     * what the provider answered, a refusal or a failure of its own.
     */
    private fun LiveFailure.mayPass(): Boolean = when (this) {
        LiveFailure.Ended, LiveFailure.Stalled -> true
        LiveFailure.NoReplay -> false
        // A status is the provider's answer: asked again at once, it would see a burst.
        is LiveFailure.Stream -> error == PlaybackError.NETWORK && httpStatus == null
        is LiveFailure.Address -> failure.isOnTheWay()
    }

    /** Whether another quality may do better: as [mayPass], and also for what this device could not read of this one. */
    private fun LiveFailure.switches(): Boolean = when (this) {
        is LiveFailure.Stream -> httpStatus == null && error != PlaybackError.LIMIT_REACHED
        // It would wait for the same stream to close.
        is LiveFailure.Address -> failure !is StreamGate.StillOpenException && mayPass()
        else -> mayPass()
    }

    /** Whether libVLC may read what failed for [cause]: a format, here or in another quality tried before, and not the network nor the provider. */
    private fun mayBeRead(cause: LiveFailure): Boolean = engineOf != null && hasUnread &&
        cause is LiveFailure.Stream && (cause.error == PlaybackError.FORMAT || cause.error == PlaybackError.DECODER)

    private fun Exception.isOnTheWay(): Boolean = when (this) {
        is NetException.Transport, is NetException.ConnectTimeout, is NetException.ReadTimeout, is NetException.RequestTimeout -> true
        // Of the stream before, not yet closed: no answer of the provider.
        is StreamGate.StillOpenException -> true
        else -> false
    }

    /** What plays: the live of [channel], in its quality [variant] when one was chosen, or a programme of its past. */
    private data class Asked<C>(val channel: C, val replay: LiveReplay?, val variant: C?) {
        /** The quality that plays. */
        val played: C get() = variant ?: channel

        /** The same, whatever its quality. */
        val line: Asked<C> get() = copy(variant = null)
    }

    // A replay is that of the line, whatever quality played before it.
    private val LiveState<C>.asked get() = Asked(channel, replay, variant.takeIf { replay == null })

    companion object {
        private val PLAYED_STEP = 1.seconds

        /** What the guide and the recording may differ by. */
        private val END_MARGIN = 2.minutes

        private val LiveReplay.length get() = slot.end - slot.start

        /**
         * Before each try, of a channel that does not play [STEADY] meanwhile: further and further apart, then the last one again for as
         * long as the channel is asked for. Never closer: a provider would see a burst.
         */
        val RETRY_DELAYS = listOf(Duration.ZERO, 8.seconds, 30.seconds, 60.seconds)

        /** From this failure on, the channel is said not to answer, its tries going on. */
        const val UNANSWERED_FROM = 3

        /** A channel that played this long has recovered: its next failure is a first one. */
        val STEADY = 10.seconds

        /** How long a channel to play may give nothing new before it is said to stall. */
        val STALLED_AFTER = 8.seconds

        /**
         * What a stream without a picture, or whose tracks are not known yet, gives at least in [STALLED_AFTER]: far less than a radio,
         * more than the few packets a server may go on sending from a stream that broke off.
         */
        const val FEWEST_BYTES = 32L * 1024

        private val STALL_CHECK = 1.seconds
        private val STALL_CHECKS = (STALLED_AFTER / STALL_CHECK).toInt()

        /** How long a quality tried by a switch waits before another switch may try it again. */
        val SWITCH_AGAIN_AFTER = 1.minutes

        private fun retryDelay(failure: Int): Duration = RETRY_DELAYS.getOrElse(failure) { RETRY_DELAYS.last() }
    }
}
