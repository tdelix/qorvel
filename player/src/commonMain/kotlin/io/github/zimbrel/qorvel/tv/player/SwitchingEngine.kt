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
 * @param libVlc builds the other engine, called the first time an item asks for it: a device that never does loads nothing of it.
 */
class SwitchingEngine<S : Any>(private val media3: PlaybackEngine<S>, private val libVlc: () -> PlaybackEngine<S>) : PlaybackEngine<S>, SurfaceRenewal {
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
        val next = if (item.engine == EngineChoice.LIBVLC) built ?: build() else media3
        val left = active.value
        if (next !== left) {
            left.stop()
            active.value = next
            handSurface(left, next)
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
    }

    private fun build(): PlaybackEngine<S> = libVlc().also { made ->
        built = made
        languages?.let { (audio, subtitles) -> made.setPreferredLanguages(audio, subtitles) }
        if (areSubtitlesOff) made.turnSubtitlesOff()
    }

    /** A surface has one producer at a time: [next] could not decode on it before [left] lets it go. The main thread never waits for that. */
    private fun handSurface(left: PlaybackEngine<S>, next: PlaybackEngine<S>) {
        val turn = ++handing
        val hand = {
            if (turn == handing) {
                isHanding = false
                left.setSurface(null)
                next.setSurface(surface)
            }
        }
        isHanding = left is FreesSurfaceLater
        if (left is FreesSurfaceLater) left.whenSurfaceFree(hand) else hand()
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
