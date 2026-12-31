package io.github.zimbrel.qorvel.desktop

import io.github.zimbrel.qorvel.tv.player.Delivered
import io.github.zimbrel.qorvel.tv.player.PictureOutput
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.StreamInfo
import io.github.zimbrel.qorvel.tv.player.Subtitles
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.tv.player.VideoSize
import io.github.zimbrel.qorvel.ui.MissingPlayer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** In the place of an engine where this PC has none: it reads no channel, and says so. It opens nothing. [why] is what the window says of it. */
internal class NoEngine(val why: MissingPlayer? = null) : PlaybackEngine<PictureOutput> {
    private val mutableState = MutableStateFlow<PlaybackState>(PlaybackState.Idle)
    override val state: StateFlow<PlaybackState> = mutableState
    override val tracks: StateFlow<List<PlaybackTrack>> = MutableStateFlow(emptyList())
    override val playing: StateFlow<Map<TrackKind, PlaybackTrack>> = MutableStateFlow(emptyMap())
    override val videoSize: StateFlow<VideoSize?> = MutableStateFlow(null)
    override val streamInfo: StateFlow<StreamInfo?> = MutableStateFlow(null)
    override val subtitles: StateFlow<Subtitles?> = MutableStateFlow(null)
    override val positionMs = 0L
    override val durationMs: Long? = null
    override val isSeekable: Boolean? = null

    override fun delivered() = Delivered.NOTHING

    override fun prepare(item: PlaybackItem) {
        mutableState.value = PlaybackState.Failed(PlaybackError.FORMAT)
    }

    override fun stop() {
        mutableState.value = PlaybackState.Idle
    }

    override fun play() = Unit
    override fun pause() = Unit
    override fun seekTo(positionMs: Long) = Unit
    override fun selectTrack(track: PlaybackTrack) = Unit
    override fun turnSubtitlesOff() = Unit
    override fun forgetChoices() = Unit
    override fun setPreferredLanguages(audio: List<String>, subtitles: List<String>?) = Unit
    override fun setSurface(surface: PictureOutput?) = Unit
    override fun release() = Unit
}
