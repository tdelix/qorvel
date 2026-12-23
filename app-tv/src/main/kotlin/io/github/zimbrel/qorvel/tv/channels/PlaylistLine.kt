package io.github.zimbrel.qorvel.tv.channels

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.EffectivePlaylist
import io.github.zimbrel.qorvel.core.overlay.PlaylistChannel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.playlist_provider_number
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import org.jetbrains.compose.resources.stringResource

/** The line of [channel] at the place [index], whose number it takes: a channel being moved goes through those of the others. */
internal fun EffectivePlaylist.lineAt(index: Int, channel: Channel?): PlaylistChannel? =
    channels.firstOrNull { it.channel == channel }?.let { line -> line.copy(number = channels.getOrNull(index)?.number ?: line.number) }

/** The channel with the number it has on [line] of a playlist, its own out of one. */
internal fun EffectiveChannel.numberedAs(line: PlaylistChannel?): EffectiveChannel = if (line == null) this else copy(number = line.number)

/** The name of the provider of [channel], null where every channel of the playlist has the same, or before the names are read. */
internal fun EffectivePlaylist.providerOf(channel: Channel, providers: Map<String, String>): String? = if (isMixed) providers[channel.sourceId] else null

/** Where a channel of a playlist comes from, at the end of its line: the name of its [provider], and its [number] there; null for what is not to be said. */
@Composable
internal fun FromProvider(provider: String?, number: Int?, modifier: Modifier = Modifier) {
    if (provider == null && number == null) return
    Column(modifier.widthIn(max = PROVIDER_WIDTH), Arrangement.spacedBy(3.dp), Alignment.End) {
        provider?.let {
            Text(
                it, Modifier.background(CadranColors.SurfaceSelected, CircleShape).padding(horizontal = 7.dp, vertical = 1.dp),
                color = CadranColors.TagText, style = cadranText(10.sp).copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        number?.let { Text(stringResource(Res.string.playlist_provider_number, "$it"), color = CadranColors.TextSecondary, style = cadranText(10.sp), maxLines = 1, softWrap = false) }
    }
}

/** Tells a playlist from the groups: a dial, its four marks and its needle. Drawn: few devices have such a sign in their fonts. */
@Composable
internal fun PlaylistSign(color: Color, size: Dp, modifier: Modifier = Modifier) = Spacer(
    modifier.size(size).drawBehind {
        // On a square of 24.
        val unit = this.size.width / 24
        fun line(fromX: Float, fromY: Float, toX: Float, toY: Float, width: Float) =
            drawLine(color, Offset(fromX * unit, fromY * unit), Offset(toX * unit, toY * unit), width * unit, StrokeCap.Round)
        drawCircle(color, radius = 9 * unit, style = Stroke(2 * unit))
        line(12f, 12f, 16f, 8f, width = 2f)
        line(12f, 3f, 12f, 5f, width = 1.6f)
        line(21f, 12f, 19f, 12f, width = 1.6f)
        line(12f, 21f, 12f, 19f, width = 1.6f)
        line(3f, 12f, 5f, 12f, width = 1.6f)
    },
)

/** What parts the playlists from the groups under them. */
@Composable
internal fun PlaylistsEnd(modifier: Modifier = Modifier) =
    Spacer(modifier.fillMaxWidth().height(PLAYLISTS_END).padding(vertical = (PLAYLISTS_END - 1.dp) / 2).background(CadranColors.HairlineStrong))

internal val PLAYLISTS_END = 9.dp
private val PROVIDER_WIDTH = 130.dp
