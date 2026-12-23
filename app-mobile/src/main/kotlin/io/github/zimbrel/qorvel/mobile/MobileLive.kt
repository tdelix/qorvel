package io.github.zimbrel.qorvel.mobile

import android.view.Surface
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.live.RatingGate
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.ui.live.LiveSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * What the live screen of the app lives on while the app is in front: one engine, one session, and the surface of the picture bound to
 * the engine, made when a channel is first asked for and given up by [release] as the app goes behind another: nothing plays, nothing
 * asks a provider, nothing is held then. The next [open] makes them anew, on the channel last watched, in fullscreen if it was.
 *
 * One engine and one stream at a time: [open] while it is open only changes the group the zap goes round, and the new engine of a
 * return is made after the old one was released.
 *
 * @param whilePlaying keeps the connections of the providers for what plays, until cancelled.
 * @param gateOf what holds the profile in use to its rating cap, asked for each session: nothing it let play stays open for the next one.
 */
class MobileLive(
    private val scope: CoroutineScope,
    private val engineFactory: () -> PlaybackEngine<Surface>,
    private val itemOf: suspend (Channel) -> PlaybackItem,
    private val whilePlaying: suspend () -> Nothing,
    private val replayOf: suspend (Channel, io.github.zimbrel.qorvel.core.catchup.ReplaySlot, kotlin.time.Duration) -> io.github.zimbrel.qorvel.tv.live.ReplayItem? = { _, _, _ -> null },
    private val gateOf: () -> RatingGate<Channel>? = { null },
) {
    private val group = MutableStateFlow<List<Channel>>(emptyList())
    private var surface: Surface? = null
    private var holding: Job? = null
    private var following: Job? = null

    /** The engine in use, null while nothing is open. */
    var engine: PlaybackEngine<Surface>? = null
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
            if (last == null) last = aside?.takeIf { it in shown }
            aside = null
        }

    fun nameOf(channel: Channel): String = names[channel].orEmpty()

    /** The channel last watched, kept through [release]. */
    var last: Channel? = null
        private set

    /** The channel last watched as the adult channels were locked: not named, nor played, before a list without them has it. */
    private var aside: Channel? = null

    private var wasFullscreen = false

    /** The session of the screen, made on [first] (or the channel last watched) when none is open; [channels] is the group the zap goes round. */
    fun open(first: Channel, channels: List<Channel>): LiveSession<Channel> {
        group.value = channels
        session?.let { return it }
        val made = engineFactory()
        surface?.let(made::setSurface)
        engine = made
        val opened = LiveSession(scope, made, group, last ?: first, replayOf, wasFullscreen, gateOf(), itemOf)
        mutableOpened.value = opened
        holding = scope.launch { whilePlaying() }
        following = scope.launch { opened.state.collect { last = it.channel } }
        opened.start()
        return opened
    }

    /** The group the zap goes round changed: the lists were made again. */
    fun regroup(channels: List<Channel>) {
        group.value = channels
    }

    /** The surface of the picture came, or went: the engine draws on it, or stops. */
    fun bind(surface: Surface?) {
        this.surface = surface
        engine?.setSurface(surface)
    }

    /** The source [sourceId] is gone for good: what plays of it stops, and is not the channel to come back to. */
    fun forget(sourceId: String) {
        if (last?.sourceId != sourceId) return
        release()
        last = null
    }

    /** The adult channels are hidden again: what plays stops, and neither its name nor that of any other channel is kept. */
    fun lock() {
        release()
        val held = last ?: aside
        last = null
        names = emptyMap()
        aside = held
    }

    /** The same for a channel that is none of them: it plays on, under its name, alone in its group until a list without them has it. */
    fun lockAround(channel: Channel) {
        group.value = listOf(channel)
        aside = null
        names = emptyMap()
    }

    /** Another profile watches: what the one before did is not for it. */
    fun forgetAll() {
        release()
        last = null
        aside = null
        names = emptyMap()
    }

    /** The app goes behind another, or closes: the stream stops, the engine is released, the connections are given back. */
    fun release() {
        val opened = session ?: return
        wasFullscreen = opened.touch.value.fullscreen
        holding?.cancel()
        following?.cancel()
        opened.close()
        engine?.setSurface(null)
        engine?.release()
        engine = null
        mutableOpened.value = null
    }
}
