package io.github.zimbrel.qorvel.tv.live

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.live_number_unknown
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import org.jetbrains.compose.resources.stringResource

/** What a number typed over the live shows: its digits and the name of the channel they lead to, if any. */
@Composable
internal fun NumberEntryLabel(digits: String, name: String?, modifier: Modifier = Modifier) = Label(modifier, MaterialTheme.colorScheme.primary) {
    Text(digits, color = CadranColors.Text, style = cadranTitle(28.sp), maxLines = 1, softWrap = false)
    if (name != null) Text(name, color = CadranColors.TextSecondary, style = cadranText(13.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** That the number typed leads to no channel the list shows. */
@Composable
internal fun NumberRefusal(number: Int, modifier: Modifier = Modifier) = Label(modifier, MaterialTheme.colorScheme.error) {
    Text(stringResource(Res.string.live_number_unknown, number), color = CadranColors.Text, style = cadranText(13.sp))
}

/** Read by TalkBack as it changes. */
@Composable
private fun Label(modifier: Modifier, border: Color, content: @Composable () -> Unit) = WithBoundedText {
    val shape = RoundedCornerShape(LABEL_RADIUS)
    Column(
        modifier
            .widthIn(max = 360.dp)
            .background(CadranColors.Night.copy(alpha = LABEL_OPACITY), shape)
            .border(1.dp, border, shape)
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag(NUMBER_ENTRY_TAG)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.End,
    ) { content() }
}

internal const val NUMBER_ENTRY_TAG = "number-entry"

private val LABEL_RADIUS = 16.dp
private const val LABEL_OPACITY = 0.85f
