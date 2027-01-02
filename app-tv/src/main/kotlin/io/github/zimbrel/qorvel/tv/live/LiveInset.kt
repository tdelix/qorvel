package io.github.zimbrel.qorvel.tv.live

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.inset_watch_again
import io.github.zimbrel.qorvel.resources.inset_watch_here
import io.github.zimbrel.qorvel.tv.channels.shownNumber
import io.github.zimbrel.qorvel.tv.channels.shownTitle
import io.github.zimbrel.qorvel.tv.logo.ChannelLogo
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.ui.ReplaySign
import io.github.zimbrel.qorvel.tv.ui.progress
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.CadranRadius
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import kotlin.time.Duration
import kotlin.time.Instant
import org.jetbrains.compose.resources.stringResource

/**
 * Where the picture is while another screen has the rest of the space: in the top corner of the end, 16:9. That screen is over
 * the live one and leaves this place unpainted.
 */
@Immutable
class LiveInset(val top: Dp, val end: Dp, val width: Dp) {
    val height: Dp get() = width * 9 / 16
    val bottom: Dp get() = top + height
}

/** The edge of an inset, in no colour of the remote, which is never there. Its corners are painted over the picture, which a surface cannot clip; they are square on the lightest [level]. */
@Composable
internal fun InsetFrame(level: RenderLevel, modifier: Modifier) {
    val around = MaterialTheme.colorScheme.background
    val radius = if (level == RenderLevel.LIGHT) 0.dp else CadranRadius.Card
    val corners = if (radius == 0.dp) Modifier else Modifier.drawWithCache {
        val path = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(size.toRect())
            addRoundRect(RoundRect(size.toRect(), CornerRadius(radius.toPx())))
        }
        onDrawBehind { drawPath(path, around) }
    }
    Spacer(modifier.testTag(INSET_TAG).then(corners).border(1.dp, CadranColors.HairlineStrong, RoundedCornerShape(radius)))
}

/** What plays in an inset: its channel, its programme, that of the [replay] if it is one, and how much of it has gone, which is read when it draws. */
@Composable
internal fun InsetLabel(content: LiveBannerContent, replay: LiveReplay?, now: State<Instant>, level: RenderLevel, modifier: Modifier, played: () -> Duration) = Box(modifier, Alignment.BottomStart) {
    val title = if (replay == null) content.onAir?.current?.title else replay.title
    WithBoundedText {
        val veil = if (level == RenderLevel.LIGHT) Modifier.background(FLAT_VEIL) else Modifier.background(Brush.verticalGradient(listOf(Color.Transparent, VEIL)))
        Column(veil.fillMaxWidth().padding(start = 10.dp, top = 14.dp, end = 10.dp, bottom = 7.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                if (replay == null) Spacer(Modifier.size(7.dp).background(CadranColors.OnAir, CircleShape)) else ReplaySign(MaterialTheme.colorScheme.primary, size = 9.dp)
                Text(
                    content.channel.shownTitle(content.showsNumbers, " · "),
                    color = Color.White,
                    style = cadranText(13.sp).copy(fontWeight = FontWeight.Bold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (title != null) Text(title, color = CadranColors.TagText, style = cadranText(11.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    val accent = MaterialTheme.colorScheme.primary
    Spacer(
        Modifier.fillMaxWidth().height(3.dp).drawBehind {
            val progress = (if (replay == null) content.onAir?.current?.progress(now.value) else replay.progress(played())) ?: return@drawBehind
            drawRect(TRACK)
            val width = size.width * progress
            drawRect(accent, topLeft = Offset(if (layoutDirection == LayoutDirection.Ltr) 0f else size.width - width, 0f), size = Size(width, size.height))
        },
    )
}

/**
 * The window of [inset] while nothing plays in it: the channel the remote is on ([details], null on no channel), its logo, the [title] of
 * what OK plays there, and that it does: again if [isAgain]. It is drawn from what the screen under it already read: nothing is asked for it.
 */
@Composable
internal fun InsetPlaceholder(
    inset: LiveInset,
    details: EffectiveChannel?,
    title: String?,
    logo: String?,
    loader: LogoLoader?,
    level: RenderLevel,
    showsNumbers: Boolean,
    canWatch: Boolean = true,
    isAgain: Boolean = false,
) = Box(Modifier.fillMaxSize()) {
    val place = Modifier.align(Alignment.TopEnd).padding(top = inset.top, end = inset.end).size(inset.width, inset.height)
    Box(place.background(CadranColors.DialFace).testTag(INSET_PLACEHOLDER_TAG), Alignment.Center) {
        WithBoundedText {
            Column(Modifier.padding(horizontal = 14.dp), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
                if (details != null) {
                    ChannelLogo(logo, details.name, details.shownNumber(showsNumbers), loader, size = 44.dp)
                    Text(
                        details.shownTitle(showsNumbers, " · "),
                        color = CadranColors.Text,
                        style = cadranText(13.sp).copy(fontWeight = FontWeight.Bold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    title?.let { Text(it, color = CadranColors.TagText, style = cadranText(11.sp), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                if (canWatch) Text(stringResource(if (isAgain) Res.string.inset_watch_again else Res.string.inset_watch_here), color = MaterialTheme.colorScheme.primary, style = cadranText(11.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    InsetFrame(level, place)
}

/**
 * The background of a screen with [inset] in its corner, null for none: everywhere but there, where what plays under it shows. Whatever
 * is under the screen, nothing else of it shows.
 */
@Composable
internal fun Modifier.backgroundAround(inset: LiveInset?): Modifier {
    val color = MaterialTheme.colorScheme.background
    if (inset == null) return background(color)
    return drawBehind {
        val width = inset.width.toPx()
        val top = inset.top.toPx()
        val left = if (layoutDirection == LayoutDirection.Ltr) size.width - inset.end.toPx() - width else inset.end.toPx()
        clipRect(left, top, left + width, top + inset.height.toPx(), ClipOp.Difference) { drawRect(color) }
    }
}

internal const val INSET_TAG = "inset"

internal const val INSET_PLACEHOLDER_TAG = "inset-placeholder"

private val VEIL = Color.Black.copy(alpha = 0.75f)
private val FLAT_VEIL = Color.Black.copy(alpha = 0.7f)
private val TRACK = Color.White.copy(alpha = 0.2f)
