package io.github.zimbrel.qorvel.tv.live

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.live_audio_only
import io.github.zimbrel.qorvel.resources.live_qualities_sign
import io.github.zimbrel.qorvel.resources.live_replay
import io.github.zimbrel.qorvel.resources.live_replay_days
import io.github.zimbrel.qorvel.resources.live_sound_line
import io.github.zimbrel.qorvel.resources.live_sound_mono
import io.github.zimbrel.qorvel.resources.live_sound_stereo
import io.github.zimbrel.qorvel.resources.live_subtitles_line
import io.github.zimbrel.qorvel.resources.remote_do_audio_track
import io.github.zimbrel.qorvel.resources.remote_do_subtitles
import io.github.zimbrel.qorvel.resources.settings_subtitles_off
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.tv.ui.HdrSign
import io.github.zimbrel.qorvel.tv.ui.ReplaySign
import io.github.zimbrel.qorvel.tv.ui.SoundSign
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import org.jetbrains.compose.resources.stringResource

/**
 * What the stream of [content] carries, one sign above the other, at their end: its definition as measured, on a plate, or that it is
 * sound alone; its high dynamic range; its sound; the replay of its provider. Beside the plate, a line of several qualities says so,
 * and a line alone the mark that tells it from another of its name. The sound is a button where it is of [row], as the subtitles are, which
 * show there alone: side by side, as the remote goes from one to the other, [onItem] being what they do. Their height is multiplied by
 * [scale], as their text is.
 */
@Composable
internal fun StreamPictograms(content: LiveBannerContent, scale: Float, row: BannerRow<BannerItem>, onItem: (BannerItem) -> Unit, modifier: Modifier = Modifier) {
    val stream = content.stream
    val audioOnly = stream?.hasPicture == false
    val definition = content.picture?.takeUnless { audioOnly }?.let { Definition.of(it).label }
    val several = content.channel.variants.size > 1 && content.replay == null
    // A mark that says what the plate does already is not said twice.
    val mark = content.channel.mark?.takeUnless { content.channel.variants.size > 1 || it == definition }
    val sound = when (stream?.audioChannels) {
        1 -> stringResource(Res.string.live_sound_mono)
        2 -> stringResource(Res.string.live_sound_stereo)
        6 -> SURROUND_5_1
        8 -> SURROUND_7_1
        // Its channels are not known, and what acts is to be seen.
        else -> if (BannerItem.SOUND in row.items) stringResource(Res.string.remote_do_audio_track) else null
    }
    val replay = content.channel.takeIf { it.hasReplay }?.replayDays?.takeIf { it > 0 }
        ?.let { stringResource(Res.string.live_replay_days, it) } ?: stringResource(Res.string.live_replay).takeIf { content.channel.hasReplay }
    val first = audioOnly || definition != null || several || mark != null
    if (!first && stream?.hdr != true && sound == null && BannerItem.SUBTITLES !in row.items && replay == null) return
    val height = PICTOGRAM_HEIGHT * scale
    Column(modifier, Arrangement.spacedBy(PICTOGRAM_GAP), Alignment.End) {
        if (first) {
            Row(horizontalArrangement = Arrangement.spacedBy(PICTOGRAM_GAP)) {
                when {
                    audioOnly -> Pictogram(stringResource(Res.string.live_audio_only), Look.PLAIN, height)
                    definition != null -> Pictogram(definition, Look.PLATE, height)
                }
                mark?.let { Pictogram(it, Look.PLAIN, height) }
                if (several) SeveralSign(stringResource(Res.string.live_qualities_sign), height)
            }
        }
        if (stream?.hdr == true && !audioOnly) Pictogram(HDR, Look.GOLD, height) { HdrSign(it, GLYPH) }
        if (sound != null || BannerItem.SUBTITLES in row.items) Row(horizontalArrangement = Arrangement.spacedBy(PICTOGRAM_GAP)) {
            sound?.let {
                Pictogram(it, Look.PLAIN, height, row.button(BannerItem.SOUND, content, onItem)) { color ->
                    SoundSign(color, GLYPH, waves = if (stream?.audioChannels == 1) 0 else 2)
                }
            }
            row.button(BannerItem.SUBTITLES, content, onItem)?.let { Pictogram(stringResource(Res.string.remote_do_subtitles), Look.PLAIN, height, it) }
        }
        replay?.let { Pictogram(it, Look.PLAIN, height) { color -> ReplaySign(color, REPLAY_GLYPH) } }
    }
}

/** That a line stands for several qualities, read aloud as [said]. */
@Composable
internal fun SeveralSign(said: String, height: Dp) = Box(
    Modifier.size(height).border(BORDER, CadranColors.TagBorder, SHAPE).clearAndSetSemantics { contentDescription = said },
    contentAlignment = Alignment.Center,
) { Text(MORE, color = CadranColors.TagText, style = label(Look.PLAIN), maxLines = 1, softWrap = false) }

/** What makes a sign that acts, [item] of this row, a button under the remote or not, read with the track that plays; null for a sign alone. */
@Composable
private fun BannerRow<BannerItem>.button(item: BannerItem, content: LiveBannerContent, onItem: (BannerItem) -> Unit): ItemButton? {
    if (item !in items) return null
    val kind = if (item == BannerItem.SUBTITLES) TrackKind.SUBTITLE else TrackKind.AUDIO
    val playing = content.playing[kind]?.let { trackName(it, content.tracks.filter { track -> track.kind == kind }) }
    val said = if (item == BannerItem.SUBTITLES) {
        stringResource(Res.string.live_subtitles_line, playing ?: stringResource(Res.string.settings_subtitles_off))
    } else {
        playing?.let { stringResource(Res.string.live_sound_line, it) } ?: stringResource(Res.string.remote_do_audio_track)
    }
    val isFocused = focused == item
    return ItemButton(
        isFocused,
        Modifier.testTag(if (item == BannerItem.SUBTITLES) SUBTITLES_TAG else SOUND_TAG).clearAndSetSemantics {
            contentDescription = said
            button(isFocused) { onItem(item) }
        },
    )
}

internal class ItemButton(val isFocused: Boolean, val modifier: Modifier)

/** A definition plate, a sign bordered in gold, or one bordered in grey. */
internal enum class Look { PLATE, GOLD, PLAIN }

@Composable
internal fun Pictogram(text: String, look: Look, height: Dp, button: ItemButton? = null, glyph: (@Composable (Color) -> Unit)? = null) {
    val accent = MaterialTheme.colorScheme.primary
    val color = if (button != null) CadranColors.Text else when (look) {
        Look.PLATE -> CadranColors.OnAccent
        Look.GOLD -> accent
        Look.PLAIN -> CadranColors.TagText
    }
    val frame = if (button != null) {
        // As the line of the qualities.
        Modifier.background(CadranColors.SurfaceActive, SHAPE).border(BUTTON_BORDER, if (button.isFocused) accent else CadranColors.TagBorder, SHAPE).then(button.modifier)
    } else when (look) {
        Look.PLATE -> Modifier.background(accent, SHAPE)
        Look.GOLD -> Modifier.border(BORDER, accent, SHAPE)
        Look.PLAIN -> Modifier.border(BORDER, CadranColors.TagBorder, SHAPE)
    }
    Row(Modifier.height(height).then(frame).padding(horizontal = 4.5.dp), Arrangement.spacedBy(3.dp), Alignment.CenterVertically) {
        glyph?.invoke(color)
        Text(text, color = color, style = label(look), maxLines = 1, softWrap = false)
    }
}

@Composable
private fun label(look: Look) = cadranText(9.sp).copy(
    fontWeight = if (look == Look.PLATE) FontWeight.ExtraBold else FontWeight.Bold,
    letterSpacing = if (look == Look.PLATE) 0.04.em else 0.em,
    lineHeight = 1.em,
)

internal val PICTOGRAM_HEIGHT = 15.dp
internal val PICTOGRAM_GAP = 3.dp
private val GLYPH = 11.dp
private val REPLAY_GLYPH = 8.dp
private val BORDER = 0.75.dp
private val BUTTON_BORDER = 1.5.dp
private val SHAPE = RoundedCornerShape(3.dp)
private const val HDR = "HDR"
private const val MORE = "+"
private const val SURROUND_5_1 = "5.1"
private const val SURROUND_7_1 = "7.1"
