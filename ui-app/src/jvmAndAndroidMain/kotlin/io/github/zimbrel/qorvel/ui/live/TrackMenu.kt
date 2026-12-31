package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.remote_do_audio_track
import io.github.zimbrel.qorvel.resources.remote_do_subtitles
import io.github.zimbrel.qorvel.resources.settings_subtitles_off
import io.github.zimbrel.qorvel.tv.live.TrackChoices
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.tv.settings.numberedTrack
import io.github.zimbrel.qorvel.tv.settings.trackLine
import io.github.zimbrel.qorvel.tv.settings.trackName
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.LocalViewerLocale
import io.github.zimbrel.qorvel.ui.Sign
import kotlinx.coroutines.flow.StateFlow
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What plays, a channel or a movie, with the tracks its viewer may choose of it. */
interface HasTracks {
    /** The tracks of the stream that plays, none while there is no stream. */
    val offeredTracks: StateFlow<List<PlaybackTrack>>

    /** The one heard and the one read; no subtitles without one. */
    val playingTracks: StateFlow<Map<TrackKind, PlaybackTrack>>

    /** Chooses among them: the stream goes on. */
    val tracks: TrackChoices
}

/** What there is to choose among the tracks of a stream: another sound than the only one, and any subtitles, which may also be none. */
internal class OfferedTracks(tracks: List<PlaybackTrack>) {
    val sounds = tracks.filter { it.kind == TrackKind.AUDIO }.takeIf { it.size > 1 }.orEmpty()
    val subtitles = tracks.filter { it.kind == TrackKind.SUBTITLE }
    val isEmpty get() = sounds.isEmpty() && subtitles.isEmpty()
}

/** The way to the [menu], named after what is behind it; nothing where there is nothing to choose. */
@Composable
internal fun TracksControl(menu: TracksMenu) {
    val offered = menu.offered
    if (offered.isEmpty) return
    val behind = listOfNotNull(Res.string.remote_do_audio_track.takeIf { offered.sounds.isNotEmpty() }, Res.string.remote_do_subtitles.takeIf { offered.subtitles.isNotEmpty() })
    Control(Sign.TRACKS, behind.map { stringResource(it) }.joinToString(", "), menu.ask)
}

/** What is [offered] now, and [ask], which has the viewer asked which of it is wanted. */
internal class TracksMenu(val offered: OfferedTracks, val ask: () -> Unit)

/**
 * The menu of what [session] plays, null when nothing does; the question it asks is over the window, and outlives the controls it was asked
 * from. It goes away with the [item] it is about, with the tracks it lists, whatever is learnt of their sound, and where the window is not [isReachable] by a finger.
 */
@Composable
internal fun rememberTracksMenu(session: HasTracks?, item: Any?, isReachable: Boolean): TracksMenu {
    val tracks = session?.offeredTracks?.collectAsState()?.value.orEmpty()
    var isAsked by remember(session) { mutableStateOf(false) }
    LaunchedEffect(tracks.map { it.copy(sound = null) }, item, isReachable) { isAsked = false }
    val offered = remember(tracks) { OfferedTracks(tracks) }
    if (session != null && isAsked && isReachable && !offered.isEmpty) TracksAsked(session, offered) { isAsked = false }
    return TracksMenu(offered) { isAsked = true }
}

/** Asks which of the [offered] tracks of what plays are to be heard and read: for that alone, whose stream goes on. */
@Composable
private fun TracksAsked(session: HasTracks, offered: OfferedTracks, onClose: () -> Unit) {
    val playing by session.playingTracks.collectAsState()
    MenuSheet(onClose) { modifier ->
        TracksPanel(offered, playing, modifier) { kind, track ->
            onClose()
            if (track != null) session.tracks.choose(track) else if (kind == TrackKind.SUBTITLE) session.tracks.turnSubtitlesOff()
        }
    }
}

/** The [offered] tracks of each kind, the ones [playing] marked. [onChoose] is told of the subtitles turned off by no track. */
@Composable
internal fun TracksPanel(offered: OfferedTracks, playing: Map<TrackKind, PlaybackTrack>, modifier: Modifier = Modifier, onChoose: (TrackKind, PlaybackTrack?) -> Unit) {
    val aimed = remember { FocusRequester() }
    Column(
        modifier.keysFrom(aimed.takeIf { !offered.isEmpty }).widthIn(max = 480.dp).fillMaxWidth().background(CadranColors.Surface, RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
            .verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
    ) {
        if (offered.sounds.isNotEmpty()) Tracks(Res.string.remote_do_audio_track, offered.sounds, playing[TrackKind.AUDIO], hasNone = false, aimed) { onChoose(TrackKind.AUDIO, it) }
        if (offered.subtitles.isNotEmpty()) Tracks(Res.string.remote_do_subtitles, offered.subtitles, playing[TrackKind.SUBTITLE], hasNone = true, aimed.takeIf { offered.sounds.isEmpty() }) { onChoose(TrackKind.SUBTITLE, it) }
    }
}

/** The [tracks] of one kind under their [title], after none of them where it [hasNone]. The keys go to the one playing by [aimed]. */
@Composable
private fun Tracks(title: StringResource, tracks: List<PlaybackTrack>, playing: PlaybackTrack?, hasNone: Boolean, aimed: FocusRequester?, onChoose: (PlaybackTrack?) -> Unit) {
    val reader = LocalViewerLocale.current
    BasicText(stringResource(title), Modifier.padding(horizontal = 20.dp, vertical = 8.dp).semantics { heading() }, style = text(17, CadranColors.Text, FontWeight.ExtraBold))
    // Where nothing tells which one plays, on the first line.
    val first = tracks.indexOfFirst { it.isSameAs(playing) }.let { if (it < 0 && !hasNone) 0 else it }
    fun keys(index: Int): Modifier = if (index == first && aimed != null) Modifier.focusRequester(aimed) else Modifier
    Column(Modifier.selectableGroup()) {
        if (hasNone) ChoiceLine(stringResource(Res.string.settings_subtitles_off), playing == null, modifier = keys(-1)) { onChoose(null) }
        val lines = tracks.map { track -> trackName(track, tracks, reader).let { name -> trackLine(track, name) to track.label?.takeIf { it != name } } }
        tracks.forEachIndexed { index, track ->
            val (line, detail) = lines[index]
            // Two that say the same are told apart by their place, as on a TV.
            val isAlone = lines.count { it == lines[index] } == 1
            ChoiceLine(if (isAlone) line else numberedTrack(line, index + 1), track.isSameAs(playing), detail, keys(index)) { onChoose(track) }
        }
    }
}
