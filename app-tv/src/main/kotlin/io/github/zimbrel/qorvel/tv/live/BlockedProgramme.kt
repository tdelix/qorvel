package io.github.zimbrel.qorvel.tv.live

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.live_blocked
import io.github.zimbrel.qorvel.resources.live_blocked_age
import io.github.zimbrel.qorvel.resources.live_blocked_awaited
import io.github.zimbrel.qorvel.resources.live_blocked_hint
import io.github.zimbrel.qorvel.resources.live_blocked_unrated
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import org.jetbrains.compose.resources.stringResource

/**
 * In the place of the picture, all of it: the programme is above the cap of the profile, or its guide is awaited to tell.
 *
 * @param raisedBy what the banner takes at the bottom.
 * @param isInset there is only room to say that it is locked, and the keys are another screen's.
 */
@Composable
internal fun BlockedProgramme(blocked: LivePlayback.Blocked, isInset: Boolean, raisedBy: Dp, modifier: Modifier = Modifier) = WithBoundedText {
    Box(
        modifier.background(MaterialTheme.colorScheme.background).padding(bottom = raisedBy).testTag(BLOCKED_TAG).semantics { liveRegion = LiveRegionMode.Polite },
        Alignment.Center,
    ) {
        Column(
            Modifier.padding(if (isInset) 8.dp else 35.dp).widthIn(max = 620.dp),
            Arrangement.spacedBy(if (isInset) 6.dp else 14.dp),
            Alignment.CenterHorizontally,
        ) {
            LockSign(MaterialTheme.colorScheme.primary, if (isInset) 18.dp else 44.dp)
            val title = stringResource(if (blocked.isAwaited) Res.string.live_blocked_awaited else Res.string.live_blocked)
            if (isInset) {
                Text(title, color = CadranColors.Text, style = cadranText(12.sp), textAlign = TextAlign.Center, maxLines = 2)
            } else {
                Text(title, color = CadranColors.Text, style = cadranText(28.sp), textAlign = TextAlign.Center)
                val reason = blocked.age?.let { stringResource(Res.string.live_blocked_age, it) } ?: stringResource(Res.string.live_blocked_unrated)
                if (!blocked.isAwaited) Text(reason, color = CadranColors.TextSecondary, style = cadranText(18.sp), textAlign = TextAlign.Center)
                Text(stringResource(Res.string.live_blocked_hint), color = MaterialTheme.colorScheme.primary, style = cadranText(16.sp), textAlign = TextAlign.Center)
            }
        }
    }
}

/** A padlock [height] high. */
@Composable
private fun LockSign(color: Color, height: Dp) = Spacer(
    Modifier.size(width = height * 0.8f, height = height).drawBehind {
        val body = Size(size.width, size.height * 0.56f)
        val line = size.width * 0.13f
        val shackle = Size(size.width * 0.6f, size.height * 0.72f)
        drawRoundRect(color, Offset((size.width - shackle.width) / 2, line / 2), shackle, CornerRadius(shackle.width / 2), Stroke(line))
        drawRoundRect(color, Offset(0f, size.height - body.height), body, CornerRadius(size.width * 0.12f))
    },
)

internal const val BLOCKED_TAG = "blocked"
