package io.github.zimbrel.qorvel.tv.live

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.live_replay
import io.github.zimbrel.qorvel.resources.live_replay_aired
import io.github.zimbrel.qorvel.tv.ui.ReplaySign
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.text.countryName
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import org.jetbrains.compose.resources.stringResource

/** The middle of the banner over a programme of the past: what it is, then that it is a replay, when it aired and where. */
@Composable
internal fun ReplayedProgramme(channel: EffectiveChannel, replay: LiveReplay, open: Boolean, row: BannerRow<BannerItem>, modifier: Modifier) = Column(modifier) {
    BannerTitle(replay.title ?: channel.name, lines = if (open) 3 else 1, moves = !open)
    val formats = LocalFormats.current
    val (start, end) = replay.slot
    val aired = stringResource(Res.string.live_replay_aired, formats.time(start), formats.time(end), (end - start).inWholeMinutes.toInt().coerceAtLeast(1))
    Row(Modifier.padding(top = 1.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
        ReplayTag()
        Text(
            listOfNotNull(aired, countryName(channel.place.country)).joinToString(BANNER_SEPARATOR),
            color = CadranColors.TextSecondary,
            style = bannerLineStyle(13.sp),
            maxLines = if (open) 2 else 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (open) OpenHint(row)
}

@Composable
private fun ReplayTag() {
    val color = MaterialTheme.colorScheme.onPrimary
    Row(
        Modifier.background(MaterialTheme.colorScheme.primary, RoundedCornerShape(3.dp)).padding(horizontal = 5.dp),
        Arrangement.spacedBy(3.dp),
        Alignment.CenterVertically,
    ) {
        ReplaySign(color, size = 8.dp)
        Text(stringResource(Res.string.live_replay), color = color, style = bannerLineStyle(11.sp).copy(fontWeight = FontWeight.Bold), maxLines = 1, softWrap = false)
    }
}
