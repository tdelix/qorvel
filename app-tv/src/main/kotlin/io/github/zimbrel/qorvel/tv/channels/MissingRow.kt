package io.github.zimbrel.qorvel.tv.channels

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.overlay.PlaylistChannel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.playlist_missing
import io.github.zimbrel.qorvel.resources.playlist_missing_remove
import io.github.zimbrel.qorvel.resources.playlist_missing_said
import io.github.zimbrel.qorvel.resources.playlist_missing_unnamed
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import org.jetbrains.compose.resources.stringResource

/** The line of a channel that its playlist keeps while its provider does not deliver it: greyed, where the others have a logo and what is on air. */
@Composable
internal fun MissingRow(line: PlaylistChannel, mark: LineMark, showsNumber: Boolean, level: RenderLevel, height: Dp, heightScale: Float, modifier: Modifier = Modifier, provider: String? = null) {
    val spoken = listOfNotNull(line.spokenMissing(showsNumber), provider).joinToString(", ")
    ListLine(mark, level, height, modifier.semantics { contentDescription = spoken }) {
        if (showsNumber) {
            Text(
                "${line.number}", Modifier.padding(start = 3.dp).width(NUMBER_WIDTH * heightScale).clearAndSetSemantics {},
                color = CadranColors.TextSecondary, style = cadranTitle(11.sp), textAlign = TextAlign.End, maxLines = 1, softWrap = false,
            )
        }
        Column(Modifier.weight(1f).padding(start = 10.dp + CARD_LOGO + 10.dp, end = 12.dp).clearAndSetSemantics {}) {
            Text(
                line.shownName(), color = CadranColors.TextSecondary, style = cadranText(13.5.sp).copy(fontWeight = FontWeight.Bold),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(stringResource(Res.string.playlist_missing), color = CadranColors.TextSecondary, style = cadranText(10.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        FromProvider(provider, number = null, Modifier.padding(end = 10.dp).clearAndSetSemantics {})
    }
}

/** What to read aloud of it, where the remote is. */
@Composable
internal fun PlaylistChannel.spokenMissing(showsNumber: Boolean): String {
    val name = shownName()
    return (if (showsNumber) "$number $name" else name) + ", " + stringResource(Res.string.playlist_missing)
}

/** Its name, or what stands for that of a channel that is gone and was never named. */
@Composable
internal fun PlaylistChannel.shownName(): String = name ?: stringResource(Res.string.playlist_missing_unnamed)

/** What OK says of [line]. */
internal fun missingSaid(line: PlaylistChannel) = Said(Res.string.playlist_missing_said) { listOf(line.shownName()) }

/** The same where it stays written: [isUnderRemote] says how to remove it too, the long OK being for something else anywhere but on its line. */
@Composable
internal fun missingText(line: PlaylistChannel, isUnderRemote: Boolean): String =
    listOfNotNull(stringResource(Res.string.playlist_missing_said, line.shownName()), if (isUnderRemote) stringResource(Res.string.playlist_missing_remove) else null).joinToString(" ")
