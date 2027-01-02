package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.live.LiveState
import io.github.zimbrel.qorvel.tv.live.RatingGate
import io.github.zimbrel.qorvel.tv.live.TracksLeft
import io.github.zimbrel.qorvel.tv.live.openLive
import io.github.zimbrel.qorvel.tv.live.pause
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * What the live screen of the app lives on while the app is in front: one engine, one session, and the surface [S] of the picture bound to
 * the engine, made when a channel is first asked for and given up by [release] as the app goes behind another: nothing plays, nothing
 * asks a provider, nothing is held then. The next [open] makes them anew, on the channel last watched, in fullscreen,
 * paused or in its replay if it was.
 *
 * One engine and one stream at a time: [open] while it is open only changes the group the zap goes round, and the new engine of a
 * return is made after the old one was released.
 *
 * @param whilePlaying keeps the connections of the providers for what plays, until cancelled.
 * @param gateOf what holds the profile in use to its rating cap, asked for each session: nothing it let play stays open for the next one.
 * @param engines what reads each channel, where the engine is made of two.
 * @param standIns the qualities of its line and the channels of other sources that take the place of one that fails.
 */
class LiveHolder<S : Any>(
    private val scope: CoroutineScope,
    private val engineFactory: () -> PlaybackEngine<S>,
    private val itemOf: suspend (Channel) -> PlaybackItem,
    private val whilePlaying: suspend () -> Nothing,
    private val replayOf: suspend (Channel, io.github.zimbrel.qorvel.core.catchup.ReplaySlot, kotlin.time.Duration) -> io.github.zimbrel.qorvel.tv.live.ReplayItem? = { _, _, _ -> null },
    private val gateOf: () -> RatingGate<Channel>? = { null },
    private val engines: LiveEngines<Channel>? = null,
    private val standIns: LiveStandIns<Channel>? = null,
) {
    private val group = MutableStateFlow<List<Channel>>(emptyList())
    private var surface: S? = null
    private var owner: Any? = null
    private var holding: Job? = null
    private var following: Job? = null

    /** The engine in use, null while nothing is open. */
    var engine: PlaybackEngine<S>? = null
        private set

    private val mutableOpened = MutableStateFlow<LiveSession<Channel>?>(null)

    /** The session of the screen, null while nothing is open. */
    val opened: StateFlow<LiveSession<Channel>?> = mutableOpened.asStateFlow()
    val session: LiveSession<Channel>? get() = mutableOpened.value

    /** The names the list shows, for the bar that stands for the picture under the other screens. */
    var names: Map<Channel, String> = emptyMap()
        set(shown) {
            // The channel that plays keeps its name once it is hidden: it plays on.
            val kept = last?.takeIf { it !in shown }?.let { channel -> field[channel]?.let { channel to it } }
            field = if (kept == null) shown else shown + kept
            // One the viewer still sees was no adult channel: it is the one to come back to.
            if (last == null) {
                last = aside?.takeIf { it in shown }
                if (last != null) asLeft = asideLeft
            }
            aside = null
            asideLeft = null
        }

    fun nameOf(channel: Channel): String = names[channel].orEmpty()

    /** The channel last watched, kept through [release]. */
    var last: Channel? = null
        private set

    /** The channel last watched as the adult channels were locked: not named, nor played, before a list without them has it. */
    private var aside: Channel? = null

    /** How it was left, where the PIN did not open it. */
    private var asideLeft: Left? = null

    /** Whether the next channel waits for the viewer, who is gone: none opens by itself but paused. */
    private var opensPaused = false

    private var wasFullscreen = false

    /** How [last] was left: paused or not, how far its replay was seen, and what was chosen of its tracks. */
    private var asLeft: Left? = null

    private class Left(val state: LiveState<Channel>, val tracks: TracksLeft?)

    /** The session of the screen, made on [first] (or the channel last watched) when none is open; [channels] is the group the zap goes round. */
    fun open(first: Channel, channels: List<Channel>): LiveSession<Channel> {
        group.value = channels
        session?.let { return it }
        val made = engineFactory()
        surface?.let(made::setSurface)
        engine = made
        val channel = last ?: first
        val left = asLeft?.takeIf { it.state.channel == channel }
        val from = left?.state ?: openLive(channel).let { if (opensPaused) it.pause() else it }
        val opened = LiveSession(scope, made, group, channel, replayOf, wasFullscreen, gateOf(), from, engines, left?.tracks, standIns, itemOf)
        asLeft = null
        opensPaused = false
        mutableOpened.value = opened
        holding = scope.launch { whilePlaying() }
        following = scope.launch { opened.state.collect { last = it.channel } }
        opened.start()
        return opened
    }

    /** Opens the channel last watched again, where no screen does; none when there is none. */
    fun reopen() {
        last?.let { open(it, group.value) }
    }

    /** What to play when a channel is next asked for or the screen of one shows, as it was left before the app was closed; nothing where something plays. */
    fun comeBackTo(state: LiveState<Channel>, isWhole: Boolean) {
        if (session != null) return
        last = state.channel
        asLeft = Left(state, tracks = null)
        wasFullscreen = isWhole
    }

    /** The channel last watched is next opened live and not paused, however it was left, with what was chosen of its tracks. */
    fun comeBackLive() {
        asLeft = asLeft?.live()
        asideLeft = asideLeft?.live()
    }

    private fun Left.live() = Left(openLive(state.channel), tracks)

    /** The channel last watched is no longer one to come back to; nothing where one plays. */
    fun forgetLast() {
        if (session != null) return
        last = null
        asLeft = null
        wasFullscreen = false
    }

    /** The next channel is shown with what is around it, however the last one was. */
    fun leaveWhole() {
        wasFullscreen = false
    }

    /** The group the zap goes round changed: the lists were made again. */
    fun regroup(channels: List<Channel>) {
        group.value = channels
    }

    /** The surface of [owner] came, the view of the picture on the screen shown: the engine draws on it. */
    fun bind(owner: Any, surface: S) {
        this.owner = owner
        this.surface = surface
        engine?.setSurface(surface)
    }

    /** The surface of [owner] went: the engine stops drawing, unless the view of the next screen has given its own already. */
    fun unbind(owner: Any) {
        if (this.owner !== owner) return
        this.owner = null
        surface = null
        engine?.setSurface(null)
    }

    /** The source [sourceId] is gone for good: what plays of it stops, and is not the channel to come back to. In the place of another, it leaves it. */
    fun forget(sourceId: String) {
        // The channel asked for has its place back, or another one takes it.
        if (!leave(sourceId)) session?.takeIf { it.state.value.played.sourceId == sourceId }?.restart()
    }

    /** What plays stops, and is not the channel to come back to, where that one is of the source [sourceId]; false, nothing being touched, where it is not. */
    fun leave(sourceId: String): Boolean {
        if (last?.sourceId != sourceId) return false
        release()
        last = null
        asLeft = null
        return true
    }

    /**
     * The adult channels are hidden again: what plays stops, and neither its name nor that of any other channel is kept. [ordinary] is the
     * channel the PIN did not open: it alone is found again as it was left, once a list without the adult ones has it. Where the viewer is gone
     * and the app is still there, what comes next [staysPaused].
     */
    fun lock(ordinary: Channel? = null, staysPaused: Boolean = false) {
        release()
        val held = last ?: aside
        val how = if (last == null) asideLeft else asLeft?.takeIf { it.state.channel == ordinary }
        last = null
        asLeft = null
        names = emptyMap()
        aside = held
        asideLeft = how
        if (staysPaused) opensPaused = true
    }

    /** The same for a channel that is none of them: it plays on, under its name, alone in its group until a list without them has it. */
    fun lockAround(channel: Channel) {
        group.value = listOf(channel)
        aside = null
        asideLeft = null
        names = emptyMap()
    }

    /** Another profile watches: what the one before did is not for it. */
    fun forgetAll() {
        release()
        last = null
        asLeft = null
        aside = null
        asideLeft = null
        names = emptyMap()
    }

    /** The app goes behind another, or closes: the stream stops, the engine is released, the connections are given back. */
    fun release() {
        val opened = session ?: return
        wasFullscreen = opened.touch.value.fullscreen
        asLeft = Left(opened.left, opened.tracks.left)
        holding?.cancel()
        following?.cancel()
        opened.close()
        engine?.setSurface(null)
        engine?.release()
        engine = null
        mutableOpened.value = null
    }
}
