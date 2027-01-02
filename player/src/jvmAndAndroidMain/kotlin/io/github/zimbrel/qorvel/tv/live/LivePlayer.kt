package io.github.zimbrel.qorvel.tv.live

import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.catchup.ReplayStarts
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
import kotlinx.coroutines.awaitCancellation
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
import kotlinx.coroutines.flow.combine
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
import kotlin.time.Clock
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

/** The line [line] went on by itself with its quality [to], or with a channel of another source in its place, what played before having broken off. */
class QualitySwitch<C : Any>(val line: C, val to: C)

/** Where a channel is asked for: its [host], null when nothing tells it, and whether it [isResting], not to be asked now. */
data class StreamServer(val host: String?, val isResting: Boolean = false)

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
 * After its qualities come [standInsOf] the line, channels of other sources someone said are the same one, under the same rules: once its stream is closed, each at most once in
 * [SWITCH_AGAIN_AFTER], and one that this device could not play no more until the viewer asks. None is asked of a host that refused one since the viewer last asked, of the one just out of reach, nor of a server at rest, as [serverOf] tells them. Once
 * they all fell, what the viewer asked for is tried again as a channel alone is, once its server is not at rest, unless its own provider refused it: then, only when the viewer asks. Before each play, a channel
 * of another source than the line, as [sourceOf] tells them, that is no longer in [standInsOf] gives way to the line. What [blockedBy] says of the line and of the channel in its place both hold.
 *
 * A replay has the place of the live until its end, then gives it back. Its address comes from [replayOf], past what was seen of it. Where
 * the address starts a little before, that is where it counts from; broken off at the same place again, it is asked for as a channel that
 * did not recover is, and one that ends there again has nothing more. [moves] leads elsewhere in it: what plays is closed, then its address
 * is asked for at that place, in the same replay: what the PIN let play goes on, its tracks too. What fails at once there is said, and
 * never passes for the end of the programme. Whatever stops a replay while the viewer aims at a place, neither the live nor the place it
 * stopped at is asked for: what he chooses is awaited.
 *
 * Nothing is asked for what [blockedBy] tells not to play, and what plays stops as soon as it does; null lets it play. Under it, a replay
 * ends with its programme: the recording may hold the next one too.
 *
 * [whileFree] runs what plays a quality, address included, whenever its source is not being refreshed, and closes it first when it is: it
 * then opens again, a replay from where it was.
 *
 * What the system pauses is paused in [wanted] too: the screen shows it, and one press resumes.
 *
 * [engineOf] a line, or a channel in its place, is what reads it, all its qualities and its replays. Another choice closes what plays, and opens it again with that
 * engine, on the quality the viewer had asked for; one that [waits], as nobody made it in front of the screen, leaves what plays as it is and
 * holds from the next time that the line is opened, tried again included. Nothing here ever changes engine by itself: where Media3, chosen by nobody, cannot read
 * the format of a line, in any quality tried, [LivePlayback.Failed.offersLibVlc] tells it.
 *
 * [tried] is when each channel was last tried by a switch, or broke off: kept from one player to the next, a live left and opened again is no way round the minute.
 *
 * [marks] are told of each zap, for whoever times it. [tracksLeft] is what was chosen of the tracks of the channel [wanted] on a former engine.
 */
class LivePlayer<C : Any>(
    private val engine: PlaybackEngine<*>,
    private val wanted: MutableStateFlow<LiveState<C>>,
    private val blockedBy: ((channel: C, replay: LiveReplay?) -> Flow<LivePlayback.Blocked?>)? = null,
    private val replayOf: suspend (channel: C, slot: ReplaySlot, seen: Duration) -> ReplayItem? = { _, _, _ -> null },
    private val qualitiesOf: (line: C) -> List<C> = { emptyList() },
    private val standInsOf: suspend (line: C) -> List<C> = { emptyList() },
    private val sourceOf: (channel: C) -> Any = { Unit },
    private val serverOf: suspend (channel: C) -> StreamServer? = { StreamServer(host = null) },
    private val tried: MutableMap<C, ComparableTimeMark> = HashMap(),
    private val timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
    private val clock: Clock = Clock.System,
    private val marks: ZapMarks = ZapMarks.NONE,
    private val engineOf: ((line: C) -> Flow<EngineChoice>)? = null,
    private val waits: suspend (line: C) -> Boolean = { false },
    tracksLeft: TracksLeft? = null,
    private val whileFree: suspend (quality: C, stop: () -> Unit, play: suspend () -> Unit) -> Unit = { _, _, play -> play() },
    private val itemOf: suspend (channel: C) -> PlaybackItem,
) {
    private val mutableSwitched = MutableStateFlow<QualitySwitch<C>?>(null)

    /** The last quality the line went on with by itself; a new one at each switch. */
    val switched: StateFlow<QualitySwitch<C>?> = mutableSwitched.asStateFlow()

    /** What the last switch asked for, until it is asked. */
    private var switchingTo: Asked<C>? = null

    /** What this player last gave the line back as, until it is asked. */
    private var givingBack: Asked<C>? = null

    /** Whether the engine could not read one of the qualities since the viewer last asked. */
    private var hasUnread = false

    /** What reads the line, null until it is asked for. */
    private var engineInUse: EngineChoice? = null
    /** The tries that failed one after the other since something played for a while, whatever channel of the line they were of. */
    private var failures = 0

    /**
     * Since the viewer last asked: the channels whose failure is not for the app to try again by itself, what those refused were refused with, and the
     * hosts that refused one, null for one that nothing tells.
     */
    private val givenUp = HashSet<C>()
    private val refused = HashMap<C, LiveFailure>()
    private val refusing = HashSet<String?>()

    /** What the viewer chose of the tracks of the channel, until another one is asked for. */
    val tracks = TrackChoices(engine, tracksLeft)

    /** The channel they are for. */
    private var tracksOf: C? = wanted.value.channel.takeIf { tracksLeft != null }

    private val mutablePlayed = MutableStateFlow(wanted.value.replay?.startAt ?: Duration.ZERO)

    /** How much of the replay was seen: the engine only knows where it is in what it was last given. */
    val played: StateFlow<Duration> = mutablePlayed.asStateFlow()

    private val mutablePlayback = MutableStateFlow<LivePlayback>(LivePlayback.Loading)
    private val retries = Channel<Unit>(Channel.CONFLATED)
    private var last: Asked<C>? = null

    /** Where the provider can start the replay asked for, null until it gave it an address. */
    private val starting = MutableStateFlow<ReplayMoves.Starting?>(null)

    /** Whether the replay can go on from where it stops. */
    private val goesOn: Boolean get() = starting.value?.starts != ReplayStarts.AT_THE_BEGINNING

    /** How many times the viewer moved in a replay, and how many he had when the engine was last given something. */
    private val jumps = MutableStateFlow(0)
    private var jumpsPlayed = 0

    /** Whether he moved since something of it was seen. */
    private val hasJumped: Boolean get() = jumps.value != jumpsPlayed

    /** Whether he moved in the replay asked for, and whether nothing was seen of it since. */
    private var hasMoved = false
    private var isJustMoved = false

    /** How much of what the engine was last given played. */
    private var playedHere = Duration.ZERO

    /** The furthest place where the replay broke off, null while it did not. */
    private var brokeAt: Duration? = null

    val playback: StateFlow<LivePlayback> = mutablePlayback.asStateFlow()

    /** Where the replay is, and how the viewer goes elsewhere in it. */
    val moves = ReplayMoves(wanted, played, starting, playback, timeSource, clock) { goTo(it) }

    private val prepared: Boolean
        get() = engine.state.value.let { it != PlaybackState.Idle && it !is PlaybackState.Failed }

    /** Tries a failed channel again, without waiting. */
    fun retry() {
        retries.trySend(Unit)
    }

    /** The stream that plays is closed by whoever opened it, which then opens the one at [place]: never both. */
    private fun goTo(place: Duration) {
        mutablePlayed.value = place
        brokeAt = null
        hasMoved = true
        isJustMoved = true
        jumps.value++
        // A replay that failed waits for it, whatever it failed with.
        retry()
    }

    /** Plays until cancelled; the engine is then left as it is, for the caller to stop or release. */
    suspend fun run() = coroutineScope {
        launch { moves.follow() }
        playWanted()
    }

    private suspend fun playWanted() = wanted.map { it.asked.line }.distinctUntilChanged().collectLatest { line ->
        coroutineScope {
            // One for all the qualities of the line: what the PIN let play goes on in another one.
            val blocks = (blockedBy?.invoke(line.channel, line.replay) ?: flowOf(null)).shareIn(this, SharingStarted.Eagerly, replay = 1)
            wanted.map { it.asked }.filter { it.line == line }.distinctUntilChanged().collectLatest { playUnless(blocksOf(it, blocks), it) }
        }
    }

    /** What blocks [asked]: [ofLine], and what the channel in place of the line shows, which its own guide tells. */
    private fun blocksOf(asked: Asked<C>, ofLine: Flow<LivePlayback.Blocked?>): Flow<LivePlayback.Blocked?> {
        if (blockedBy == null || asked.variant == null || !asked.isOfAnotherSource()) return ofLine
        return combine(ofLine, blockedBy(asked.variant, null)) { line, standIn -> line ?: standIn }.distinctUntilChanged()
    }

    /** Plays [asked] whenever the last of [blocks] is null. */
    private suspend fun playUnless(blocks: Flow<LivePlayback.Blocked?>, asked: Asked<C>) {
        marks.asked()
        val switching = asked == switchingTo
        switchingTo = null
        // Given back by itself, a line whose provider refused it is not asked for again: its refusal is said as if it had just come.
        var refusal = if (asked == givingBack) refusalOf(asked) else null
        if (!switching) hasUnread = false
        // What the viewer asks for may be switched to again at once.
        if (!switching && asked != givingBack) {
            tried.remove(asked.played)
            forgetFailures()
        }
        givingBack = null
        leaveFor(asked, switching)
        if (!mayPlay(asked)) return giveTheLineBack(asked)
        var followsFailures = switching
        blocks.collectLatest { blocked ->
            if (blocked == null) {
                whileFree(asked.played, ::setAside) {
                    // What failed before it was blocked, or its source refreshed, does not count.
                    if (!followsFailures) failures = 0
                    followsFailures = false
                    watchWithItsEngine(asked, refusal.also { refusal = null })
                }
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

    private fun forgetFailures() {
        failures = 0
        givenUp.clear()
        refused.clear()
        refusing.clear()
    }

    /** Whether what [asked] plays is of another source than its line. */
    private fun Asked<C>.isOfAnotherSource() = variant != null && sourceOf(variant) != sourceOf(channel)

    /** Whether [asked] may still play: hidden, locked again, or no longer said to be the same channel, the one in place of the line may not. */
    private suspend fun mayPlay(asked: Asked<C>): Boolean = !asked.isOfAnotherSource() || asked.variant in standInsOf(asked.channel)

    private fun giveTheLineBack(asked: Asked<C>) {
        while (true) {
            val current = wanted.value
            givingBack = null
            if (current.asked != asked) return
            val back = current.withoutVariant()
            givingBack = back.asked
            if (wanted.compareAndSet(current, back)) return
        }
    }

    private fun leaveFor(asked: Asked<C>, switching: Boolean) {
        // Stopped, not paused: the provider gets back the one connection it may allow before the next address is asked, which may
        // take requests (a portal's session, a replay's link).
        if (prepared) engine.stop()
        if (asked.channel != tracksOf) tracks.forget()
        tracksOf = asked.channel
        // The same one is back in front: it goes on.
        if (asked != last) {
            mutablePlayed.value = asked.replay?.startAt ?: Duration.ZERO
            brokeAt = null
            starting.value = null
            hasMoved = false
            isJustMoved = false
            jumpsPlayed = jumps.value
        }
        last = asked
        // The same line, opened again under its last picture.
        mutablePlayback.update {
            when {
                !switching -> LivePlayback.Loading
                // The engine offered was for the one before.
                it is LivePlayback.Failed && it.retrying -> it.copy(offersLibVlc = false)
                else -> LivePlayback.Reconnecting
            }
        }
    }

    /** [refusal] as in [watch]. */
    private suspend fun watchWithItsEngine(asked: Asked<C>, refusal: LiveFailure?) {
        engineInUse = null
        enginesFor(asked).filter { it != engineInUse && (engineInUse == null || !waits(asked.read())) }.collectLatest { choice ->
            val isAnother = engineInUse != null
            engineInUse = choice
            if (isAnother) {
                // Closed before the other engine asks for anything.
                if (prepared) engine.stop()
                mutablePlayback.value = LivePlayback.Loading
                forgetUnread(asked)
                failures = 0
                // One of another source has its own: the line is not to be asked again for it.
                if (!asked.isOfAnotherSource() && backToAsked(asked)) return@collectLatest
            }
            watch(asked, refusal.takeUnless { isAnother })
        }
    }

    /** What the choice of an engine is for: the line, or the channel of another source in its place. */
    private fun Asked<C>.read(): C = if (isOfAnotherSource()) played else channel

    private fun enginesFor(asked: Asked<C>): Flow<EngineChoice> = engineOf?.invoke(asked.read()) ?: flowOf(EngineChoice.AUTOMATIC)

    /** What reads [asked] now that no stream of it is open: a choice that waited for that holds from here on. */
    private suspend fun engineFor(asked: Asked<C>): EngineChoice = enginesFor(asked).first().also {
        if (it != engineInUse) {
            engineInUse = it
            forgetUnread(asked)
        }
    }

    /** Another engine may read what the one before could not. */
    private suspend fun forgetUnread(asked: Asked<C>) {
        hasUnread = false
        tried.keys.removeAll((qualitiesOf(asked.channel) + standInsOf(asked.channel) + asked.channel + asked.played).toSet())
        givenUp.retainAll(refused.keys)
    }

    /** What the viewer had asked for, where [asked] took its place by itself; null where it is what the viewer chose. Told by [state], which outlives this player. */
    private fun askedFirst(asked: Asked<C>, state: LiveState<C> = wanted.value): Asked<C>? {
        val switch = state.switch?.takeIf { state.asked == asked && asked.replay == null && it.to == asked.variant && it.from != it.to } ?: return null
        return asked.copy(variant = switch.from)
    }

    /** Back to the quality the viewer had asked for before those of [asked] were tried; false when it is the one. */
    private fun backToAsked(asked: Asked<C>): Boolean {
        val first = askedFirst(asked) ?: return false
        wanted.update { if (it.asked == asked) it.copy(variant = first.variant) else it }
        return true
    }

    /** Plays [asked] over and over; from [refusal] on, where its provider is known to refuse it. */
    private suspend fun watch(asked: Asked<C>, refusal: LiveFailure?) {
        var known = refusal
        mutablePlayback.update { if (it == LivePlayback.Reconnecting || it is LivePlayback.Failed) it else LivePlayback.Loading }
        while (true) {
            // Nothing is asked for a paused channel: its address would be spent, or its stream left behind.
            plays(asked).first { it }
            // He may have paused meanwhile.
            if (awaitsTheChoice(asked)) continue
            if (hasJumped) {
                // Another place is another try that the viewer asked for.
                forgetFailures()
                mutablePlayback.value = LivePlayback.Loading
            }
            // The list may have changed since the last try.
            if (!mayPlay(asked)) return giveTheLineBack(asked)
            val engineChoice = engineFor(asked)
            val cause = known ?: play(asked, engineChoice, onSteady = { failures = 0 })
            known = null
            // Another try would take the sound back from the app that borrowed it.
            if (mutablePlayback.value == LivePlayback.Held) pause(asked)
            // Closed before anything else is asked, or waited for: the provider counts the connection that stalled until it is.
            if (engine.state.value != PlaybackState.Idle) engine.stop()
            if (cause == null || !plays(asked).first()) {
                failures = 0
                mutablePlayback.value = LivePlayback.Loading
                continue
            }
            if (awaitsTheChoice(asked) && (hasJumped || !plays(asked).first())) continue
            if (asked.replay?.isOver(cause) == true) {
                wanted.update { if (it.asked == asked) openLive(it.channel, it.group) else it }
                return
            }
            if (asked.replay != null && !hasJumped) brokeAt = maxOf(brokeAt ?: Duration.ZERO, played.value)
            if (cause is LiveFailure.Stream && cause.error == PlaybackError.FORMAT) hasUnread = true
            if (!cause.mayPass()) givenUp += asked.played
            if (cause.isRefusal()) {
                refused[asked.played] = cause
                serverOf(asked.played)?.let { refusing += it.host }
            }
            val next = (if (cause.switches()) nextQuality(asked) else null) ?: nextStandIn(asked, cause)
            if (next != null) return switchTo(asked, next)
            // They all fell.
            val first = if (asked.isOfAnotherSource()) askedFirst(asked) else null
            val comesBack = first != null && first.played !in givenUp && refusalOf(first) == null
            while (!hasJumped) {
                val pause = if (comesBack || cause.mayPass()) retryDelay(failures++) else null
                // The first tries are said quietly, over the last picture.
                val again = if (pause != null && failures < UNANSWERED_FROM) {
                    mutablePlayback.value = LivePlayback.Reconnecting
                    withTimeoutOrNull(pause) { jumps.first { it != jumpsPlayed } }
                    null
                } else {
                    // What was asked before this failure, during a try or of another channel, is not for it.
                    retries.tryReceive()
                    mutablePlayback.value = LivePlayback.Failed(cause, retrying = pause != null, offersLibVlc = engineChoice == EngineChoice.AUTOMATIC && mayBeRead(cause))
                    if (pause == null) retries.receive() else withTimeoutOrNull(pause) { retries.receive() }
                }
                if (again != null) {
                    if (first != null) return wanted.update { if (it.asked == asked) it.copy(variant = first.variant) else it }
                    forgetFailures()
                    mutablePlayback.value = LivePlayback.Loading
                    break
                }
                if (!comesBack) break
                if (serverOf(first.played)?.isResting != true) return switchTo(asked, first.variant)
                // Meanwhile the one in its place, unless another try of it would do no better.
                if (cause.mayPass()) break
            }
        }
    }

    /** True once the viewer, who was aiming at a place in the replay of [asked], went there or gave it up; false at once where he was not. */
    private suspend fun awaitsTheChoice(asked: Asked<C>): Boolean {
        val replay = asked.replay?.takeIf(moves::isAimedIn) ?: return false
        mutablePlayback.update { if (it == LivePlayback.Playing) LivePlayback.Loading else it }
        moves.awaitChoice(replay)
        return true
    }

    /** Plays what is [asked] until it ends or fails, and says why; null when the viewer moved in it: it is to be played again, from there. */
    private suspend fun play(asked: Asked<C>, engineChoice: EngineChoice, onSteady: () -> Unit): LiveFailure? {
        // Now and not when it was chosen: a pause may have come between.
        if (hasJumped) moves.onOpening()
        jumpsPlayed = jumps.value
        val replay = asked.replay
        val before = played.value
        if (replay != null && before >= replay.length) return LiveFailure.Ended
        playedHere = Duration.ZERO
        val item = try {
            if (replay == null) {
                itemOf(asked.played)
            } else {
                val given = replayOf(asked.channel, replay.slot, before)
                // Meanwhile: this address is for a place left behind.
                if (hasJumped) return null
                if (given == null) return LiveFailure.NoReplay
                mutablePlayed.value = given.from
                starting.value = ReplayMoves.Starting(replay, given.starts)
                given.item
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return if (hasJumped) null else LiveFailure.Address(e)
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
            val moved = jumps.filter { it != jumpsPlayed }.map { PlaybackState.Idle }
            val end = merge(engine.state, over, stalled, moved).first { it == PlaybackState.Idle || it is PlaybackState.Failed || it == LiveFailure.Stalled }
            coroutineContext.cancelChildren()
            if (hasJumped) return@coroutineScope null
            val isEmpty = replay != null && (played.value == Duration.ZERO || isJustMoved)
            // Nothing was seen of it: the next try would otherwise start from a minute before this one, and so on.
            if (replay != null && goesOn && playedHere == Duration.ZERO) mutablePlayed.value = before
            when {
                end == LiveFailure.Stalled -> LiveFailure.Stalled
                end is PlaybackState.Failed -> LiveFailure.Stream(end.error, end.httpStatus)
                // Nothing came of it: the live in its place would pass for the programme.
                isEmpty -> LiveFailure.NoReplay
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
        // After it only: a better one would be one more connection than the viewer asked for.
        return qualities.drop(at + 1).firstOrNull(::mayBeTried)
    }

    /** The channel of another source that may take the place of what [asked] plays, after [cause]; none for a replay, which is the line's. */
    private suspend fun nextStandIn(asked: Asked<C>, cause: LiveFailure): C? {
        if (asked.replay != null || cause.holdsBackAny()) return null
        val outOfReach = if (cause.isOutOfReach()) serverOf(asked.played)?.host else null
        // After it only, when it is one of them already.
        val following = standInsOf(asked.channel).let { it.drop(it.indexOf(asked.played) + 1) }
        return following.firstOrNull { it !in givenUp && mayBeTried(it) && serverOf(it).mayBeAsked(outOfReach) }
    }

    /** Whether this server may be asked for a channel in place of the line, [outOfReach] being the host that just did not answer. Null for a channel that is gone. */
    private fun StreamServer?.mayBeAsked(outOfReach: String?): Boolean = when {
        this == null || isResting -> false
        // Asked again under another name, or it may be.
        refusing.isNotEmpty() && (host == null || null in refusing || host in refusing) -> false
        else -> host == null || host != outOfReach
    }

    /** What the provider of the line of [asked], or of the channel the viewer chose in its place, refused it with, null when it did not: all its qualities are on one server. */
    private fun refusalOf(asked: Asked<C>): LiveFailure? = (qualitiesOf(asked.channel) + asked.played).firstNotNullOfOrNull { refused[it] }

    private fun mayBeTried(channel: C): Boolean = tried[channel]?.let { timeSource.markNow() - it >= SWITCH_AGAIN_AFTER } ?: true

    /** Plays [next], null for the line's own, in place of the quality of [asked], whose stream is closed. */
    private fun switchTo(asked: Asked<C>, next: C?) {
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
            val from = (askedFirst(asked, current) ?: asked).variant
            // Before: what is asked now replaces this play.
            switchingTo = to
            if (wanted.compareAndSet(current, current.copy(variant = next, switch = if (from == next) null else LiveSwitch(from, next)))) break
        }
        tried[to.played] = now
        mutableSwitched.value = QualitySwitch(asked.channel, to.played)
    }

    private suspend fun follow(asked: Asked<C>, state: PlaybackState, onSteady: () -> Unit) {
        when (state) {
            PlaybackState.Playing -> {
                mutablePlayback.value = LivePlayback.Playing
                coroutineScope {
                    if (asked.replay != null) launch { countPlayed() }
                    delay(STEADY)
                    // It may have started before the place where it broke off: until it is past it, nothing tells that it recovered.
                    if (asked.replay != null) played.first { !isBeforeTheBreak() }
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
            // What plays is closed in a moment: it is no longer where the viewer went.
            if (hasJumped) awaitCancellation()
            mutablePlayed.value += PLAYED_STEP
            playedHere += PLAYED_STEP
            isJustMoved = false
        }
    }

    /** Whether the replay, which goes on from before the place where it broke off, is not past it yet. */
    private fun isBeforeTheBreak(): Boolean = goesOn && brokeAt?.let { played.value <= it + BREAK_MARGIN } == true

    /** Whether it stops where it broke off before. */
    private fun isAtTheBreak(): Boolean = brokeAt?.let { (played.value - it).absoluteValue <= BREAK_MARGIN } == true

    /**
     * Whether the live follows. Past the end of the programme, or nearly, whatever stops the recording is its end. A server may also
     * close the stream long before, and the rest is then asked for; not where it would be the whole programme again, over and over
     * when its recording is the shorter one, nor where it played up to the same place again. Right after
     * a move, whatever stops it is a failure: the live in its place would hide it.
     */
    private fun LiveReplay.isOver(cause: LiveFailure): Boolean = when {
        played.value == Duration.ZERO || isJustMoved -> false
        length - played.value <= END_MARGIN -> true
        hasMoved && caughtUp() && (cause == LiveFailure.Ended || cause == LiveFailure.Stalled) -> true
        else -> cause == LiveFailure.Ended && (!goesOn || playedHere >= STEADY && isAtTheBreak())
    }

    /** Whether the programme is still on air, and was seen up to about now: what comes next is the live. */
    private fun LiveReplay.caughtUp(): Boolean = clock.now().let { it < slot.end && it - slot.start - played.value <= CAUGHT_UP_WITHIN }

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
        // A stuck libVLC takes nothing more: another quality would find it as it is.
        is LiveFailure.Stream -> httpStatus == null && error != PlaybackError.LIMIT_REACHED && error != PlaybackError.STUCK && error != PlaybackError.STUCK_FOR_GOOD
        // It would wait for the same stream to close.
        is LiveFailure.Address -> failure !is StreamGate.StillOpenException && mayPass()
        else -> mayPass()
    }

    /** Whether its server could not be reached, or broke off without an answer: another channel of it would do no better now. */
    private fun LiveFailure.isOutOfReach(): Boolean = when (this) {
        is LiveFailure.Stream -> error == PlaybackError.NETWORK && httpStatus == null
        is LiveFailure.Address -> failure.isOnTheWay()
        else -> false
    }

    /** Whether the provider answered, and not with the channel: its server is not to be asked for another one. */
    private fun LiveFailure.isRefusal(): Boolean = when (this) {
        is LiveFailure.Stream -> httpStatus != null || error == PlaybackError.LIMIT_REACHED
        is LiveFailure.Address -> !holdsBackAny() && !failure.isOnTheWay()
        else -> false
    }

    /** Whether it is of this device, and would be found again by any other channel: the stream before, still open for all it knows, or a libVLC that is stuck. */
    private fun LiveFailure.holdsBackAny(): Boolean = when (this) {
        is LiveFailure.Stream -> error == PlaybackError.STUCK || error == PlaybackError.STUCK_FOR_GOOD
        is LiveFailure.Address -> failure is StreamGate.StillOpenException
        else -> false
    }

    /** Whether libVLC may read what failed for [cause]: a format, here or in another quality tried before, and not the network nor the provider. */
    private fun mayBeRead(cause: LiveFailure): Boolean = engineOf != null && hasUnread &&
        cause is LiveFailure.Stream && (cause.error == PlaybackError.FORMAT || cause.error == PlaybackError.DECODER)

    private fun Exception.isOnTheWay(): Boolean = when (this) {
        is NetException.Transport, is NetException.ConnectTimeout, is NetException.ReadTimeout, is NetException.RequestTimeout -> true
        // Of the stream before, which nobody will tell closed: waiting for it does no good.
        is StreamGate.StillOpenForGoodException -> false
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

        /** What the same place may be told apart by: what played is counted by the second. */
        private val BREAK_MARGIN = 5.seconds

        /** How far behind now a replay moved to its last place may be when it stops: the minute it started on, and the time it took to open. */
        private val CAUGHT_UP_WITHIN = ReplayMoves.BEHIND_NOW + 2.minutes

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
