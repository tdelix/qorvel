package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.live_audio_only
import io.github.zimbrel.qorvel.resources.live_replay
import io.github.zimbrel.qorvel.resources.live_replay_days
import io.github.zimbrel.qorvel.tv.live.Definition
import io.github.zimbrel.qorvel.tv.player.StreamInfo
import io.github.zimbrel.qorvel.tv.player.VideoSize
import io.github.zimbrel.qorvel.tv.settings.channelsName
import io.github.zimbrel.qorvel.tv.ui.HdrSign
import io.github.zimbrel.qorvel.tv.ui.ReplaySign
import io.github.zimbrel.qorvel.tv.ui.SoundSign
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.LiveChannel
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import org.jetbrains.compose.resources.stringResource

/** What the stream that plays carries, as it was measured, and the replay of its provider; what is not known is not said. */
data class StreamFacts(
    /** Of the picture, null for sound alone and as long as no picture came. */
    val definition: Definition? = null,
    val isSoundAlone: Boolean = false,
    val isHdr: Boolean = false,
    /** How many channels its sound has. */
    val audioChannels: Int? = null,
    val hasReplay: Boolean = false,
    /** How many days back, null where the provider does not tell. */
    val replayDays: Int? = null,
)

/** What the engine tells of [stream] and of its [picture], and the list of its [line]. */
internal fun streamFacts(stream: StreamInfo?, picture: VideoSize?, line: LiveChannel?): StreamFacts {
    val isSoundAlone = stream?.hasPicture == false
    return StreamFacts(
        picture?.takeUnless { isSoundAlone }?.let { Definition.of(it) }, isSoundAlone, isHdr = stream?.hdr == true && !isSoundAlone, stream?.audioChannels,
        line?.hasReplay == true, line?.replayDays?.takeIf { line.hasReplay && it > 0 },
    )
}

/**
 * [name], and the signs of [facts] after it, as many of them as there is room left for: neither is the name cut for them, nor is the line any
 * higher.
 */
@Composable
internal fun NameAndSigns(facts: StreamFacts, name: @Composable () -> Unit) = Layout({ Box { name() }; StreamSigns(facts) }) { parts, room ->
    val named = parts.first().measure(room.copy(minWidth = 0))
    val placed = mutableListOf<Pair<Placeable, Int>>()
    var end = named.width
    for (part in parts.drop(1)) {
        val sign = part.measure(Constraints())
        val start = end + (if (placed.isEmpty()) AFTER_NAME else BETWEEN).roundToPx()
        if (start + sign.width > room.maxWidth || sign.height > named.height) break
        placed += sign to start
        end = start + sign.width
    }
    layout(end.coerceAtLeast(room.minWidth), named.height) {
        named.placeRelative(0, 0)
        placed.forEach { (sign, start) -> sign.placeRelative(start, (named.height - sign.height) / 2) }
    }
}

/** All the signs of [facts], on as many lines as they take; nothing where nothing is known. */
@Composable
internal fun AllStreamSigns(facts: StreamFacts, modifier: Modifier = Modifier) {
    if (facts != StreamFacts()) FlowRow(modifier, Arrangement.spacedBy(BETWEEN), Arrangement.spacedBy(BETWEEN)) { StreamSigns(facts) }
}

/** One after the other, those of the TV: the definition on a plate, or that it is sound alone; the high dynamic range; the sound; the replay. */
@Composable
private fun StreamSigns(facts: StreamFacts) {
    val accent = LocalUiAppColors.current.accent
    when {
        facts.isSoundAlone -> Bordered(stringResource(Res.string.live_audio_only))
        facts.definition != null -> Row(Modifier.background(accent, SHAPE).padding(horizontal = 5.dp, vertical = 1.dp)) { Word(facts.definition.label, CadranColors.OnAccent, FontWeight.ExtraBold) }
    }
    if (facts.isHdr) Bordered(HDR, accent, accent) { HdrSign(accent, it) }
    channelsName(facts.audioChannels)?.let { Bordered(it) { size -> SoundSign(CadranColors.TagText, size, waves = if (facts.audioChannels == 1) 0 else 2) } }
    if (facts.hasReplay) Bordered(facts.replayDays?.let { stringResource(Res.string.live_replay_days, it) } ?: stringResource(Res.string.live_replay)) { ReplaySign(CadranColors.TagText, it * 0.8f) }
}

@Composable
private fun Bordered(said: String, color: Color = CadranColors.TagText, border: Color = CadranColors.TagBorder, glyph: @Composable (Dp) -> Unit = {}) = Row(
    Modifier.border(1.dp, border, SHAPE).padding(horizontal = 5.dp, vertical = 1.dp), Arrangement.spacedBy(3.dp), Alignment.CenterVertically,
) {
    glyph(with(LocalDensity.current) { GLYPH.toDp() })
    Word(said, color, FontWeight.Bold)
}

@Composable
private fun Word(said: String, color: Color, weight: FontWeight) = BasicText(said, style = text(11, color, weight).copy(lineHeight = 1.2.em), maxLines = 1, softWrap = false)

private val SHAPE = RoundedCornerShape(3.dp)
private val AFTER_NAME = 8.dp
private val BETWEEN = 4.dp
private val GLYPH = 10.sp

/** The same in every language. */
private const val HDR = "HDR"
