package io.github.zimbrel.qorvel.tv.player

import io.github.zimbrel.qorvel.core.device.EngineChoice
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.takeWhile

/** An engine that still holds its surface for a while once stopped. */
interface FreesSurfaceLater {
    /** Runs [then], on the main thread, once nothing draws on the surface any more. To be called after [PlaybackEngine.stop]. */
    fun whenSurfaceFree(then: () -> Unit)
}

/**
 * Two engines as one: [PlaybackItem.engine] says which reads an item, [media3] unless libVLC is asked for. One of them only has a stream
 * and the surface at a time: the other is stopped before anything is asked of it. It never changes engine by itself, a failure stays that
 * of the engine it came from.
 *
 * @param isLibVlcSpent whether so many engines of libVLC are stuck in the process that none is built again.
 * @param libVlc builds the other engine, called the first time an item asks for it: a device that never does loads nothing of it.
 */
class SwitchingEngine<S : Any>(
    private val media3: PlaybackEngine<S>,
    private val isLibVlcSpent: () -> Boolean = { false },
    private val libVlc: () -> PlaybackEngine<S>,
) : PlaybackEngine<S>, SurfaceRenewal {
    private val renewals = MutableStateFlow(0)
    override val surfaceRenewals: StateFlow<Int> = renewals
    private val active = MutableStateFlow(media3)
    private var built: PlaybackEngine<S>? = null

    /** What both engines are to know, the second one as it is built. */
    private var languages: Pair<List<String>, List<String>?>? = null
    private var areSubtitlesOff = false
    private var surface: S? = null

    /** The last time the surface was handed over: an older one still waiting has nothing left to do. */
    private var handing = 0
    private var isHanding = false

    override val state: StateFlow<PlaybackState> = OfActive { it.state }
    override val tracks: StateFlow<List<PlaybackTrack>> = OfActive { it.tracks }
    override val playing: StateFlow<Map<TrackKind, PlaybackTrack>> = OfActive { it.playing }
    override val videoSize: StateFlow<VideoSize?> = OfActive { it.videoSize }
    override val streamInfo: StateFlow<StreamInfo?> = OfActive { it.streamInfo }
    override val subtitles: StateFlow<Subtitles?> = OfActive { it.subtitles }

    override val positionMs: Long get() = active.value.positionMs

    override val durationMs: Long? get() = active.value.durationMs

    override val isSeekable: Boolean? get() = active.value.isSeekable

    override fun delivered(): Delivered = active.value.delivered()

    override fun prepare(item: PlaybackItem) {
        val kept = built?.takeUnless { it.isStuckNow() }
        val next = when {
            item.engine != EngineChoice.LIBVLC -> media3
            // One that answers is kept, whatever became of the others.
            kept != null -> kept
            // Too many are stuck in the process: none is tried again, and the screen says to quit.
            isLibVlcSpent() -> spent
            else -> replaceStuck()
        }
        val left = active.value
        if (next !== left) {
            left.stop()
            active.value = next
            handSurface(left, next)
        }
        retiring?.let { old ->
            retiring = null
            old.release()
        }
        next.prepare(item)
    }

    override fun play() = active.value.play()

    override fun pause() = active.value.pause()

    override fun seekTo(positionMs: Long) = active.value.seekTo(positionMs)

    override fun stop() = active.value.stop()

    override fun selectTrack(track: PlaybackTrack) {
        active.value.selectTrack(track)
        if (track.kind == TrackKind.SUBTITLE) areSubtitlesOff = false
    }

    override fun turnSubtitlesOff() {
        areSubtitlesOff = true
        forEach { it.turnSubtitlesOff() }
    }

    override fun forgetChoices() {
        areSubtitlesOff = false
        forEach { it.forgetChoices() }
    }

    override fun setPreferredLanguages(audio: List<String>, subtitles: List<String>?) {
        languages = audio to subtitles
        forEach { it.setPreferredLanguages(audio, subtitles) }
    }

    override fun setSurface(surface: S?) {
        this.surface = surface
        // It is about to be destroyed: neither may draw on it any more.
        if (surface == null) forEach { it.setSurface(null) } else if (!isHanding) active.value.setSurface(surface)
    }

    override fun release() {
        handing++
        forEach { it.release() }
        spent.release()
    }

    /** The stuck engine that [prepare] replaced, let go of once it is no longer called. */
    private var retiring: PlaybackEngine<S>? = null

    /** What answers instead of libVLC once too many are stuck in the process: it reads nothing, it only says so. */
    private val spent: PlaybackEngine<S> = SpentEngine()

    private fun PlaybackEngine<S>.isStuckNow() = this is CanBeStuck && isStuck

    /** libVLC as it is built, or built again when the one that was did not answer: that one is let go of without waiting for it, and its surface is not to be trusted. */
    private fun replaceStuck(): PlaybackEngine<S> {
        built?.let { old ->
            built = null
            // Let go of after the engine that has the item was stopped and the surface handed over: it may be that one.
            retiring = old
        }
        return build()
    }

    private fun build(): PlaybackEngine<S> = libVlc().also { made ->
        built = made
        if (made is CanBeStuck) made.onStuck = { wasLeftStuck(made) }
        languages?.let { (audio, subtitles) -> made.setPreferredLanguages(audio, subtitles) }
        if (areSubtitlesOff) made.turnSubtitlesOff()
    }

    /** What waits for an engine to free the surface, with the engine it waits for: the same hand-over, given at once if that engine turns out to be stuck. */
    private var pending: Pair<PlaybackEngine<S>, () -> Unit>? = null

    /** A surface has one producer at a time: [next] could not decode on it before [left] lets it go. The main thread never waits for that. */
    private fun handSurface(left: PlaybackEngine<S>, next: PlaybackEngine<S>) {
        val turn = ++handing
        var isDone = false
        // One that does not answer will not free it: the surface is given at once, and the screen makes another, which the one it holds cannot spoil.
        val hand = { isLost: Boolean ->
            if (turn == handing && !isDone) {
                isDone = true
                isHanding = false
                pending = null
                // A surface a lost engine may hold is not given to the next: the screen makes another, which the next is given on its own.
                if (isLost) {
                    next.setSurface(null)
                    renewals.value++
                } else {
                    left.setSurface(null)
                    next.setSurface(surface)
                }
            }
        }
        val waits = left is FreesSurfaceLater && !left.isStuckNow()
        isHanding = waits
        if (!waits) return hand(left.isStuckNow())
        pending = left to { hand(true) }
        (left as FreesSurfaceLater).whenSurfaceFree { hand(left.isStuckNow()) }
    }

    private fun wasLeftStuck(engine: PlaybackEngine<S>) {
        pending?.takeIf { it.first === engine }?.second?.invoke()
    }

    private inline fun forEach(action: (PlaybackEngine<S>) -> Unit) {
        action(media3)
        built?.let(action)
    }

    /** What the engine that has the item says, from the very call that gave it. */
    @OptIn(ExperimentalForInheritanceCoroutinesApi::class, ExperimentalCoroutinesApi::class)
    private inner class OfActive<T>(private val of: (PlaybackEngine<S>) -> StateFlow<T>) : StateFlow<T> {
        override val value: T get() = of(active.value).value
        override val replayCache: List<T> get() = listOf(value)

        override suspend fun collect(collector: FlowCollector<T>): Nothing {
            // One that was left goes idle: that is no more of the item.
            active.flatMapLatest { engine -> of(engine).takeWhile { active.value === engine } }.distinctUntilChanged().collect(collector)
            awaitCancellation()
        }
    }
}
