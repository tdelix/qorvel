package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.live.LiveReplay
import io.github.zimbrel.qorvel.tv.live.RatingGate
import io.github.zimbrel.qorvel.tv.live.ReplayItem
import io.github.zimbrel.qorvel.tv.live.ReplayMoves
import io.github.zimbrel.qorvel.tv.live.StreamServer
import io.github.zimbrel.qorvel.tv.live.openReplay
import kotlin.time.Duration
import io.github.zimbrel.qorvel.tv.live.LivePlayer
import io.github.zimbrel.qorvel.tv.live.LiveState
import io.github.zimbrel.qorvel.tv.live.TrackChoices
import io.github.zimbrel.qorvel.tv.live.TracksLeft
import io.github.zimbrel.qorvel.tv.live.goingOnFrom
import io.github.zimbrel.qorvel.tv.live.neighbour
import io.github.zimbrel.qorvel.tv.live.openLive
import io.github.zimbrel.qorvel.tv.live.pause
import io.github.zimbrel.qorvel.tv.live.reopenedFrom
import io.github.zimbrel.qorvel.tv.live.withQuality
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.StreamInfo
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.tv.player.VideoSize
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** How long the source that took the place of another is told: as on the TV. */
private val SWITCH_SAID_FOR = 5.seconds

/** Whether a picture moves in [state]: it goes on in a small window when the viewer leaves the app, and only then. */
fun isWatched(state: LiveState<*>, playback: LivePlayback): Boolean = !state.paused && playback == LivePlayback.Playing

/**
 * What the live screen of the phone, the tablet and the desktop app lives on: one engine, created by the caller and kept while the screen
 * is, the channel asked for, and what the touches changed of the controls. One stream at a time: [LivePlayer] closes what plays before it
 * asks the address of the next, and a zap that comes while another waits for its address abandons that one.
 *
 * [channels] are those of the group the channel plays in, in the order of the list; [itemOf] composes the address, for each try, and waits
 * for what must not be open beside it. [from] is how the channel starts, as it was [left]. [startsFullscreen] gives back the picture alone, as the viewer left it. [gate] tells what the
 * profile is not to see: it does not play, nor is its address asked for. [standIns] are the qualities of its line and the channels of other sources that take its place when it fails, null where there are none. [engines] is null where one engine reads everything. [tracksLeft] is what was chosen of the tracks of the channel [from] is on. Nothing runs once [close]d, and nothing before [start]: no task outlives the window.
 */
class LiveSession<C : Any>(
    private val scope: CoroutineScope,
    private val engine: PlaybackEngine<*>,
    private val channels: StateFlow<List<C>>,
    first: C,
    private val replayOf: suspend (C, ReplaySlot, Duration) -> ReplayItem? = { _, _, _ -> null },
    startsFullscreen: Boolean = false,
    private val gate: RatingGate<C>? = null,
    from: LiveState<C> = openLive(first),
    private val engines: LiveEngines<C>? = null,
    tracksLeft: TracksLeft? = null,
    private val standIns: LiveStandIns<C>? = null,
    private val itemOf: suspend (C) -> PlaybackItem,
) : HasTracks {
    private val wanted = MutableStateFlow(from)
    private val mutableTouch = MutableStateFlow(TouchState(controls = !startsFullscreen, fullscreen = startsFullscreen))
    private var job: Job? = null
    private var closed = false
    private var telling: Job? = null
    private var knowing: Job? = null

    /** The line asked for with all its qualities, once they are known: a channel that breaks off does not wait for the storage. */
    private var line: Pair<C, List<C>>? = null

    /** The channels of other sources that may play for the line asked for, as they are now. */
    private var others: Pair<C, List<C>>? = null

    private val player = LivePlayer(
        engine, wanted, gate?.let { it::of }, replayOf = replayOf,
        qualitiesOf = { asked -> line?.takeIf { it.first == asked }?.second.orEmpty() },
        standInsOf = { line -> standIns?.of?.invoke(line).orEmpty() },
        sourceOf = { channel -> standIns?.sourceOf?.invoke(channel) ?: Unit },
        serverOf = { channel -> if (standIns == null) StreamServer(host = null) else standIns.serverOf(channel) },
        tried = standIns?.tried ?: HashMap(),
        engineOf = engines?.engineOf, tracksLeft = tracksLeft, itemOf = { channel -> itemOf(channel) },
    )

    /** The channels a zap goes round. */
    val around: StateFlow<List<C>> get() = channels

    /** The channel asked for and whether it is paused. */
    val state: StateFlow<LiveState<C>> = wanted.asStateFlow()

    /** What plays, to be played anew by another session: paused if it is, its replay from where it was seen on. */
    val left: LiveState<C> get() = wanted.value.goingOnFrom(player.played.value)

    private val mutableSwitched = MutableStateFlow<C?>(null)

    /** The other quality, or the channel of another source, that just took the place of the one asked for, said for a while once it plays; null otherwise. */
    val switched: StateFlow<C?> = mutableSwitched.asStateFlow()

    /** The channels whose programme of now was looked at and may be seen, as [RatingGate.lookedAt] tells them; null for a profile that watches everything. */
    val lookedAt: StateFlow<Map<C, Instant?>>? get() = gate?.lookedAt

    /** Where the replay is, and how the viewer goes elsewhere in it, from the line, the buttons and the keyboard. */
    val moves: ReplayMoves get() = player.moves

    /** What the screen says of the channel. */
    val playback: StateFlow<LivePlayback> get() = player.playback

    private val restarts = MutableStateFlow(0)

    /** As [playback], but [LivePlayback.Refreshing] while the channel loads again after a [restart]: nobody asked for another one. */
    internal val viewing: Flow<LivePlayback> = flow {
        var over = restarts.value
        var isLoading = false
        emitAll(
            combine(playback, restarts) { its, count ->
                if (its == LivePlayback.Loading && count != over) {
                    isLoading = true
                    return@combine LivePlayback.Refreshing
                }
                if (isLoading) over = count
                isLoading = false
                its
            },
        )
    }

    /** What the stream that plays carries, null as long as it did not tell. */
    val streamInfo: StateFlow<StreamInfo?> get() = engine.streamInfo

    /** The size of the picture that plays, null as long as there is none. */
    val videoSize: StateFlow<VideoSize?> get() = engine.videoSize

    override val offeredTracks: StateFlow<List<PlaybackTrack>> get() = engine.tracks

    override val playingTracks: StateFlow<Map<TrackKind, PlaybackTrack>> get() = engine.playing

    /** For as long as the channel is the one asked for. */
    override val tracks: TrackChoices get() = player.tracks

    /** The controls and the fullscreen. */
    val touch: StateFlow<TouchState> = mutableTouch.asStateFlow()

    /** Starts playing the channel; once only, and never after [close]. */
    fun start() {
        if (closed || job != null) return
        job = scope.launch { player.run() }
        telling = scope.launch { tellSwitches() }
        knowing = standIns?.let { scope.launch { followQualities(it) } }
    }

    private suspend fun followQualities(standIns: LiveStandIns<C>) = wanted.map { it.channel }.distinctUntilChanged().collectLatest { asked ->
        coroutineScope {
            launch { standIns.qualitiesOf(asked).collect { line = it?.let { known -> asked to known } } }
            launch { standIns.followed(asked).collect { others = it?.let { known -> asked to known } } }
        }
    }

    /** Whether [quality] may still play for the line of [channel]: one put apart since, or no longer said to be the same channel, may not. In doubt, it may. */
    private fun mayPlay(channel: C, quality: C): Boolean {
        val own = line?.takeIf { it.first == channel } ?: return true
        val same = others?.takeIf { it.first == channel } ?: return true
        return quality in own.second || quality in same.second
    }

    private suspend fun tellSwitches(): Nothing = player.switched.collectLatest { switch ->
        mutableSwitched.value = switch?.to ?: return@collectLatest
        // What broke off may still be said to play; one that plays already is told at once.
        withTimeoutOrNull(1.seconds) { playback.first { it != LivePlayback.Playing } }
        playback.first { it == LivePlayback.Playing }
        delay(SWITCH_SAID_FOR)
        mutableSwitched.value = null
    }

    /** What a touch asks for: the new state of the controls, and whether Back leaves the screen. */
    fun touched(touch: Touch): Boolean {
        val step = mutableTouch.value.after(touch)
        mutableTouch.value = step.state
        return step.leaves
    }

    /** The picture alone, or with what is around it again. */
    fun toggleFullscreen() {
        touched(if (touch.value.fullscreen) Touch.LEAVE_FULLSCREEN else Touch.ENTER_FULLSCREEN)
    }

    /** The next channel of the group, or the previous one, going round it. */
    fun zap(forward: Boolean) {
        if (closed) return
        val current = wanted.value.channel
        neighbour(channels.value, current, forward)?.let { wanted.value = openLive(it) }
    }

    /** The channel asked for by the list or the guide. The drawer it was chosen in closes. */
    fun tune(channel: C) {
        touched(Touch.CLOSE_LIST)
        if (!closed) wanted.value = openLive(channel).reopenedFrom(wanted.value) { mayPlay(channel, it) }
    }

    /** The same for one [quality] of its line, asked for by its own number: the best one is not opened before it. Null for the best one. */
    fun tune(channel: C, quality: C?) {
        touched(Touch.CLOSE_LIST)
        if (!closed) wanted.value = openLive(channel).withQuality(quality.takeIf { it != channel })
    }

    /** [quality], one of the line that plays or of the same channel at another source, in place of the one that does, whose stream is closed first. */
    fun choose(quality: C) {
        val line = wanted.value
        if (!closed && line.replay == null) wanted.value = line.withQuality(quality.takeIf { it != line.channel })
    }

    /** A programme [replay] of [channel] that the viewer chose to see again, from its beginning; the live comes after it. */
    fun tuneReplay(channel: C, replay: LiveReplay) {
        touched(Touch.CLOSE_LIST)
        if (!closed) wanted.value = openReplay(channel, replay)
    }

    fun togglePause() {
        wanted.value = wanted.value.let { if (it.paused) it.copy(paused = false) else it.pause() }
    }

    /** Tries again a channel that failed, without waiting. */
    fun retry() = player.retry()

    /** Has libVLC read the channel, where that is proposed: [LivePlayer] opens it again with it. */
    fun playWithLibVlc() {
        if ((playback.value as? LivePlayback.Failed)?.offersLibVlc == true) engines?.useLibVlc?.invoke(wanted.value.played)
    }

    /** Lets what is above the rating cap of the profile play, with the [pass] of its PIN: that programme alone, until another is asked for. */
    fun unlock(pass: PinPass) {
        (playback.value as? LivePlayback.Blocked)?.let { gate?.open(it, pass) }
    }

    /** Closes the stream and asks for the channel again: [itemOf] says when it may play. A replay goes on from where it was. */
    fun restart() {
        val before = job ?: return
        restarts.value++
        before.cancel()
        engine.stop()
        job = scope.launch { before.join(); player.run() }
    }

    /** The window is closing, or the app leaves: the stream stops, nothing asks for another. */
    fun close() {
        closed = true
        job?.cancel()
        job = null
        telling?.cancel()
        knowing?.cancel()
        engine.stop()
    }
}
