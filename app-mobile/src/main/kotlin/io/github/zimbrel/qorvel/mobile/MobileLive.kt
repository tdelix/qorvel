package io.github.zimbrel.qorvel.mobile

import android.view.Surface
import io.github.zimbrel.qorvel.core.overlay.Channel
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
 */
class MobileLive(
    private val scope: CoroutineScope,
    private val engineFactory: () -> PlaybackEngine<Surface>,
    private val itemOf: suspend (Channel) -> PlaybackItem,
    private val whilePlaying: suspend () -> Nothing,
    private val replayOf: suspend (Channel, io.github.zimbrel.qorvel.core.catchup.ReplaySlot, kotlin.time.Duration) -> io.github.zimbrel.qorvel.tv.live.ReplayItem? = { _, _, _ -> null },
) {
    private val group = MutableStateFlow<List<Channel>>(emptyList())
    private var surface: Surface? = null
    private var owner: Any? = null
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
        }

    fun nameOf(channel: Channel): String = names[channel].orEmpty()

    /** The channel last watched, kept through [release]. */
    var last: Channel? = null
        private set

    private var wasFullscreen = false

    /** The session of the screen, made on [first] (or the channel last watched) when none is open; [channels] is the group the zap goes round. */
    fun open(first: Channel, channels: List<Channel>): LiveSession<Channel> {
        group.value = channels
        session?.let { return it }
        val made = engineFactory()
        surface?.let(made::setSurface)
        engine = made
        val opened = LiveSession(scope, made, group, last ?: first, replayOf, wasFullscreen, itemOf)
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

    /** The surface of [owner] came, the view of the picture on the screen shown: the engine draws on it. */
    fun bind(owner: Any, surface: Surface) {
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

    /** The source [sourceId] is gone for good: what plays of it stops, and is not the channel to come back to. */
    fun forget(sourceId: String) {
        if (last?.sourceId != sourceId) return
        release()
        last = null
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
