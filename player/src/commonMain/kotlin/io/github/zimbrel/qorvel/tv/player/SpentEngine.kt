package io.github.zimbrel.qorvel.tv.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * What stands in for libVLC once too many engines of it are stuck in the process: each keeps its threads and its memory until the process
 * ends, so none is built again. It reads nothing and fails with [PlaybackError.STUCK_FOR_GOOD], which tells the viewer to quit the app and open it again.
 */
internal class SpentEngine<S : Any> : PlaybackEngine<S> {
    private val mutableState = MutableStateFlow<PlaybackState>(PlaybackState.Idle)
    override val state: StateFlow<PlaybackState> = mutableState
    override val tracks: StateFlow<List<PlaybackTrack>> = MutableStateFlow(emptyList())
    override val playing: StateFlow<Map<TrackKind, PlaybackTrack>> = MutableStateFlow(emptyMap())
    override val videoSize: StateFlow<VideoSize?> = MutableStateFlow(null)
    override val streamInfo: StateFlow<StreamInfo?> = MutableStateFlow(null)
    override val subtitles: StateFlow<Subtitles?> = MutableStateFlow(null)
    override val positionMs: Long get() = 0
    override val durationMs: Long? get() = null
    override val isSeekable: Boolean? get() = null

    override fun delivered(): Delivered = Delivered.NOTHING

    override fun prepare(item: PlaybackItem) {
        mutableState.value = PlaybackState.Failed(PlaybackError.STUCK_FOR_GOOD)
    }

    override fun play() = Unit

    override fun pause() = Unit

    override fun seekTo(positionMs: Long) = Unit

    override fun stop() {
        mutableState.value = PlaybackState.Idle
    }

    override fun selectTrack(track: PlaybackTrack) = Unit

    override fun turnSubtitlesOff() = Unit

    override fun forgetChoices() = Unit

    override fun setPreferredLanguages(audio: List<String>, subtitles: List<String>?) = Unit

    override fun setSurface(surface: S?) = Unit

    override fun release() = Unit
}
