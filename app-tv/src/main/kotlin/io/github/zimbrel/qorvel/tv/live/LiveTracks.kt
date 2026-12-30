package io.github.zimbrel.qorvel.tv.live

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.live_choose_hint
import io.github.zimbrel.qorvel.resources.live_quality_playing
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
import io.github.zimbrel.qorvel.tv.settings.trackLine
import io.github.zimbrel.qorvel.tv.settings.trackName
import io.github.zimbrel.qorvel.tv.ui.ToldLine
import io.github.zimbrel.qorvel.tv.ui.theme.MAX_FONT_SCALE
import org.jetbrains.compose.resources.stringResource

/** The panel of the [tracks] of one kind of the line of [state], on the one [playing]; none without a track. The subtitles start with none of them. */
fun <C : Any> openTracks(state: LiveState<C>, of: BannerItem, tracks: List<PlaybackTrack>, playing: PlaybackTrack?): LivePanel<C>? =
    openTracks(state.channel, of, tracks, playing)

/** The same for the [line] that plays, whatever it is. */
internal fun <C : Any> openTracks(line: C, of: BannerItem, tracks: List<PlaybackTrack>, playing: PlaybackTrack?): LivePanel<C>? {
    if (tracks.isEmpty()) return null
    return LivePanel(line, (tracks.indexOfFirst { it.isSameAs(playing) } + of.linesBefore).coerceAtLeast(0), of, tracks)
}

/** The lines of the panel before its first track. */
private val BannerItem.linesBefore: Int get() = if (this == BannerItem.SUBTITLES) 1 else 0

/** How many lines a panel of tracks has. */
internal val LivePanel<*>.trackLines: Int get() = tracks.size + of.linesBefore

/** It with what is known now of the sound of the tracks it lists, null once they are not those [offered], another one being under the remote. */
internal fun <C : Any> LivePanel<C>.among(offered: List<PlaybackTrack>): LivePanel<C>? {
    val now = offered.filter { it.kind == tracks.firstOrNull()?.kind }
    return if (now.size == tracks.size && tracks.indices.all { now[it].isSameAs(tracks[it]) }) copy(tracks = now) else null
}

/** The track on the line at [index], null for the one that turns the subtitles off. */
internal fun LivePanel<*>.trackAt(index: Int): PlaybackTrack? = tracks.getOrNull(index - of.linesBefore)

@Composable
internal fun trackName(track: PlaybackTrack, tracks: List<PlaybackTrack>): String = trackName(track, tracks, LocalConfiguration.current.locales[0])

/** [panel] over the picture: each track with its number, its language, what its sound is and its name, the one [playing] said so. */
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
            title = track?.let { trackLine(it, name) } ?: name,
            detail = listOfNotNull(track?.label?.takeIf { it != name }, playingText.takeIf { if (track == null) playing == null else track.isSameAs(playing) }).joinToString(BANNER_SEPARATOR).ifEmpty { null },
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
