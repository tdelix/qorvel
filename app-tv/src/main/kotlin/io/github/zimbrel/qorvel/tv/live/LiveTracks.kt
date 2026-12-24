package io.github.zimbrel.qorvel.tv.live

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.live_choose_hint
import io.github.zimbrel.qorvel.resources.live_quality_playing
import io.github.zimbrel.qorvel.resources.live_track
import io.github.zimbrel.qorvel.resources.remote_do_audio_track
import io.github.zimbrel.qorvel.resources.remote_do_subtitles
import io.github.zimbrel.qorvel.resources.settings_subtitles_off
import io.github.zimbrel.qorvel.tv.organize.PanelLine
import io.github.zimbrel.qorvel.tv.organize.PanelLines
import io.github.zimbrel.qorvel.tv.organize.TALL_LINE_HEIGHT
import io.github.zimbrel.qorvel.tv.organize.spoken
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.tv.settings.trackLanguageName
import io.github.zimbrel.qorvel.tv.ui.ToldLine
import io.github.zimbrel.qorvel.tv.ui.theme.MAX_FONT_SCALE
import org.jetbrains.compose.resources.stringResource

/**
 * The tracks chosen for the channel that plays, over the languages wanted, for as long as that channel plays: its stream opened again,
 * another of its qualities or its replay goes on with them. [engine] takes them on the stream that plays, which is never opened again
 * for it; it finds the very same tracks again by itself, and [follow] their like in a stream made otherwise.
 */
class TrackChoices(private val engine: PlaybackEngine<*>) {
    private val chosen = mutableMapOf<TrackKind, PlaybackTrack>()

    /** Plays [track], unless its stream is gone. */
    fun choose(track: PlaybackTrack) {
        if (track !in engine.tracks.value) return
        engine.selectTrack(track)
        chosen[track.kind] = track
    }

    fun turnSubtitlesOff() {
        engine.turnSubtitlesOff()
        chosen -= TrackKind.SUBTITLE
    }

    /** Another channel is to play. */
    fun forget() {
        engine.forgetChoices()
        chosen.clear()
    }

    /** Runs while an item plays. */
    suspend fun follow() {
        engine.tracks.collect { offered ->
            for ((kind, track) in chosen) offered.likest(track)?.takeIf { it != engine.playing.value[kind] }?.let(engine::selectTrack)
        }
    }
}

/** What stands for [track] in another stream: itself, else the one of its language and name, else the first of its language. */
private fun List<PlaybackTrack>.likest(track: PlaybackTrack): PlaybackTrack? {
    val sameLanguage = filter { it.kind == track.kind && it.language != null && it.language == track.language }
    return firstOrNull { it == track } ?: sameLanguage.firstOrNull { it.label == track.label } ?: sameLanguage.firstOrNull()
}

/** The panel of the [tracks] of one kind of the line of [state], on the one [playing]; none without a track. The subtitles start with none of them. */
fun <C : Any> openTracks(state: LiveState<C>, of: BannerItem, tracks: List<PlaybackTrack>, playing: PlaybackTrack?): LivePanel<C>? =
    openTracks(state.channel, of, tracks, playing)

/** The same for the [line] that plays, whatever it is. */
internal fun <C : Any> openTracks(line: C, of: BannerItem, tracks: List<PlaybackTrack>, playing: PlaybackTrack?): LivePanel<C>? {
    if (tracks.isEmpty()) return null
    return LivePanel(line, (tracks.indexOf(playing) + of.linesBefore).coerceAtLeast(0), of, tracks)
}

/** The lines of the panel before its first track. */
private val BannerItem.linesBefore: Int get() = if (this == BannerItem.SUBTITLES) 1 else 0

/** How many lines a panel of tracks has. */
internal val LivePanel<*>.trackLines: Int get() = tracks.size + of.linesBefore

/** The track on the line at [index], null for the one that turns the subtitles off. */
internal fun LivePanel<*>.trackAt(index: Int): PlaybackTrack? = tracks.getOrNull(index - of.linesBefore)

/** [track] told by its language, by its name without one, else by its place among [tracks]. */
@Composable
internal fun trackName(track: PlaybackTrack, tracks: List<PlaybackTrack>): String =
    track.language?.let { trackLanguageName(it) } ?: track.label ?: stringResource(Res.string.live_track, tracks.indexOf(track) + 1)

/** [panel] over the picture: each track with its number, its language and its name, the one [playing] said so. */
@Composable
internal fun TracksPanelView(panel: LivePanel<*>, playing: PlaybackTrack?, level: RenderLevel, modifier: Modifier) {
    val playingText = stringResource(Res.string.live_quality_playing)
    val choose = stringResource(Res.string.live_choose_hint)
    val off = stringResource(Res.string.settings_subtitles_off)
    val lines = List(panel.trackLines) { index ->
        val track = panel.trackAt(index)
        val name = track?.let { trackName(it, panel.tracks) } ?: off
        PanelLine(
            aside = track?.let { (panel.tracks.indexOf(it) + 1).toString() }.orEmpty(),
            title = name,
            detail = listOfNotNull(track?.label?.takeIf { it != name }, playingText.takeIf { track == playing }).joinToString(BANNER_SEPARATOR).ifEmpty { null },
            action = choose,
        )
    }
    val title = stringResource(if (panel.of == BannerItem.SUBTITLES) Res.string.remote_do_subtitles else Res.string.remote_do_audio_track)
    val scale = LocalDensity.current.fontScale.coerceIn(1f, MAX_FONT_SCALE)
    PanelLines(
        title, lines.size, { lines.getOrNull(it) }, none = "", panel.selected, level, scale, asideWidth = 44.dp,
        modifier.width(TRACKS_WIDTH).testTag(QUALITIES_TAG), TALL_LINE_HEIGHT,
    )
    // The focus stays on the picture. The sign between two details is for the eye: a voice may name it.
    lines.getOrNull(panel.selected)?.let { ToldLine(title, it.spoken().replace(BANNER_SEPARATOR, ", ")) }
}

internal val TRACKS_WIDTH = 420.dp
