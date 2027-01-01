package io.github.zimbrel.qorvel.tv.live

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.live_error_status
import io.github.zimbrel.qorvel.resources.live_libvlc_ok
import io.github.zimbrel.qorvel.resources.live_loading
import io.github.zimbrel.qorvel.resources.live_paused
import io.github.zimbrel.qorvel.resources.live_not_responding
import io.github.zimbrel.qorvel.resources.live_reconnecting
import io.github.zimbrel.qorvel.resources.live_refresh_given_up
import io.github.zimbrel.qorvel.resources.live_refreshing
import io.github.zimbrel.qorvel.resources.live_retry_hint
import io.github.zimbrel.qorvel.resources.live_retry_ok
import io.github.zimbrel.qorvel.resources.live_switched
import io.github.zimbrel.qorvel.tv.channels.Said
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.seconds

/** How long a channel loads before the screen says so: most zaps end before. */
internal val LOADING_SAID_AFTER = 1.seconds

internal val GIVEN_UP_SAID_FOR = 6.seconds

/**
 * What the picture alone does not tell: the pause, a long loading, a failure. In the corner kept for messages,
 * whether the banner shows or not.
 *
 * @param isReplay a programme of the past is what plays, or does not.
 * @param answersKeys whether the live screen has the keys, the one that tries again among them.
 * @param switchedTo the quality the line just went on with by itself, its quality before having broken off; null for none.
 */
@Composable
fun LiveNotice(
    playback: LivePlayback,
    paused: Boolean,
    modifier: Modifier = Modifier,
    isReplay: Boolean = false,
    answersKeys: Boolean = true,
    switchedTo: String? = null,
) {
    when {
        // It takes the whole screen to say so.
        playback is LivePlayback.Blocked -> Unit
        // Tried again by itself, from time to time: whatever broke off, the channel does not answer.
        playback is LivePlayback.Failed && playback.retrying -> Notice(
            if (isReplay) failureText(playback.cause, isReplay = true) else stringResource(Res.string.live_not_responding),
            modifier,
            border = MaterialTheme.colorScheme.error,
            detail = if (answersKeys) stringResource(Res.string.live_retry_ok) else null,
            isAlone = answersKeys,
        )
        playback is LivePlayback.Failed -> {
            // What the provider answered tells why; its address and the account never.
            val status = playback.cause.httpStatus()?.let { stringResource(Res.string.live_error_status, it) }
            val next = if (answersKeys) stringResource(
                when {
                    playback.offersLibVlc -> Res.string.live_libvlc_ok
                    // Its bar shows, with the remote on play.
                    isReplay -> Res.string.live_retry_ok
                    else -> Res.string.live_retry_hint
                },
            ) else null
            Notice(
                failureText(playback.cause, isReplay),
                modifier,
                border = MaterialTheme.colorScheme.error,
                detail = listOfNotNull(status, next).joinToString(DETAIL_SEPARATOR).ifEmpty { null },
                isAlone = answersKeys,
            )
        }
        // Before the pause: it is why nothing would play.
        playback == LivePlayback.Refreshing -> Notice(stringResource(Res.string.live_refreshing), modifier, border = CadranColors.HairlineStrong)
        // It tells why the picture waits: the reconnection is that of the switch.
        switchedTo != null && !paused -> Notice(stringResource(Res.string.live_switched, switchedTo), modifier, border = CadranColors.HairlineStrong)
        playback == LivePlayback.Reconnecting -> Notice(stringResource(Res.string.live_reconnecting), modifier, border = CadranColors.HairlineStrong)
        paused -> Notice(stringResource(Res.string.live_paused), modifier, border = MaterialTheme.colorScheme.primary, pauseSign = true)
        playback == LivePlayback.Loading -> {
            var long by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                delay(LOADING_SAID_AFTER)
                long = true
            }
            if (long) Notice(stringResource(Res.string.live_loading), modifier, border = CadranColors.HairlineStrong)
        }
    }
}

/** Says for a moment, over any screen and without the remote, that a refresh was [given up][givenUp]. */
@Composable
internal fun GivenUpNotice(givenUp: Flow<Unit>, modifier: Modifier = Modifier) = PassingNotice(remember(givenUp) { givenUp.map { Said(Res.string.live_refresh_given_up) } }, modifier)

/** The same for whatever is [said]. */
@Composable
internal fun PassingNotice(said: Flow<Said>, modifier: Modifier = Modifier) {
    var now by remember { mutableStateOf<Said?>(null) }
    LaunchedEffect(said) {
        said.collectLatest {
            now = it
            delay(GIVEN_UP_SAID_FOR)
            now = null
        }
    }
    now?.let { Notice(it.said(), modifier, border = CadranColors.HairlineStrong) }
}

/** @param isAlone whether it is all there is to see on the whole screen, without a picture: written larger, to be read from afar. */
@Composable
private fun Notice(text: String, modifier: Modifier, border: Color, detail: String? = null, pauseSign: Boolean = false, isAlone: Boolean = false) = WithBoundedText {
    val shape = RoundedCornerShape(NOTICE_RADIUS)
    Row(
        modifier
            .widthIn(max = 560.dp)
            .background(CadranColors.Night.copy(alpha = NOTICE_OPACITY), shape)
            .border(1.dp, border, shape)
            .padding(horizontal = if (isAlone) 18.dp else 14.dp, vertical = if (isAlone) 9.dp else 7.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (pauseSign) PauseSign(MaterialTheme.colorScheme.primary)
        Column {
            val style = MaterialTheme.typography.labelLarge
            Text(text, color = CadranColors.Text, style = if (isAlone) style.copy(fontSize = 16.sp, lineHeight = 21.sp, letterSpacing = 0.sp) else style.copy(fontSize = 13.sp, lineHeight = 17.sp, letterSpacing = 0.sp))
            if (detail != null) {
                Text(
                    detail,
                    color = if (isAlone) CadranColors.Text else CadranColors.TextSecondary,
                    style = style.copy(fontSize = if (isAlone) 13.sp else 11.sp, lineHeight = if (isAlone) 18.sp else 15.sp, letterSpacing = 0.sp, fontWeight = FontWeight.Normal),
                )
            }
        }
    }
}

@Composable
private fun PauseSign(color: Color) = Spacer(
    Modifier.size(width = 9.dp, height = 11.dp).drawBehind {
        val bar = Size(size.width / 3, size.height)
        drawRect(color, size = bar)
        drawRect(color, topLeft = Offset(size.width - bar.width, 0f), size = bar)
    },
)

private const val DETAIL_SEPARATOR = " · "
internal val NOTICE_RADIUS = 20.dp
internal const val NOTICE_OPACITY = 0.85f
