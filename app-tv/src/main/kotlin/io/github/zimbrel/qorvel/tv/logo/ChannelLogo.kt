package io.github.zimbrel.qorvel.tv.logo

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.text.monogram
import io.github.zimbrel.qorvel.tv.ui.LocalScreenMargin
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import kotlin.math.roundToInt

/**
 * The logo of a channel in a square of [size], whole. Its initials stand for it until it is there, for good when it
 * cannot be had; its [number] when its [name] gives none, nothing where no number is to show. To be put beside the name: not read aloud.
 *
 * @param address as the list gives it.
 * @param number null where the profile wants no number shown.
 * @param loader null until the render level of the device is known.
 * @param readSize the size it is read in, the larger one of a logo shown in two sizes: it is then read once.
 */
@Composable
fun ChannelLogo(address: String?, name: String, number: Int?, loader: LogoLoader?, size: Dp, modifier: Modifier = Modifier, readSize: Dp = size, beforeAsking: suspend () -> Unit = {}) =
    ChannelLogo(address, name, number, loader, DpSize(size, size), readSize, modifier, beforeAsking)

/** The same in a [room] that need not be square: a wide logo has all its width. The initials keep a square tile, the largest it holds. */
@Composable
internal fun ChannelLogo(address: String?, name: String, number: Int?, loader: LogoLoader?, room: DpSize, readSize: Dp, modifier: Modifier = Modifier, beforeAsking: suspend () -> Unit = {}) {
    Box(modifier.size(room).semantics { hideFromAccessibility() }, contentAlignment = Alignment.Center) {
        when (val picture = pictureOf(address, loader, readSize, beforeAsking)) {
            null -> LogoFallback(name, number, minOf(room.width, room.height))
            else -> Image(picture, contentDescription = null, Modifier.fillMaxSize().testTag(LOGO_PICTURE_TAG))
        }
    }
}

@Composable
private fun pictureOf(address: String?, loader: LogoLoader?, size: Dp, beforeAsking: suspend () -> Unit): ImageBitmap? {
    val logo = remember(address) { Logo.of(address) }
    if (logo == null || loader == null) return null
    // In the size it has without a margin: a logo is not to be read again at each one that is tried.
    val px = (with(LocalDensity.current) { size.toPx() } / LocalScreenMargin.current.scale).roundToInt()
    // A row used again for another channel starts without the logo of the last one.
    return key(logo, loader, px) {
        val cached = remember { loader.cached(logo, px) }
        val picture by produceState(cached) { if (value == null) value = loader.load(logo, px, beforeAsking) }
        picture
    }
}

/** The tile under the initials, on one colour: the lists give none to a channel. Nothing is on it without them nor a [number]. */
@Composable
internal fun LogoFallback(name: String, number: Int?, size: Dp) {
    val text = remember(name, number) { monogram(name) ?: number?.toString().orEmpty() }
    // Part of a picture: it follows the tile, not the text size of the device.
    val fontSize = with(LocalDensity.current) { (size * (TEXT_SHARE * minOf(1f, FULL_SIZE_LENGTH / text.length.coerceAtLeast(1)))).toSp() }
    Box(
        Modifier.size(size).background(CadranColors.SurfaceActive, RoundedCornerShape(percent = CORNER_PERCENT)),
        contentAlignment = Alignment.Center,
    ) {
        if (text.isNotEmpty()) Text(
            text,
            color = CadranColors.Text,
            style = MaterialTheme.typography.labelLarge.copy(fontSize = fontSize, lineHeight = fontSize, fontWeight = FontWeight.Bold),
            maxLines = 1,
            softWrap = false,
        )
    }
}

internal const val LOGO_PICTURE_TAG = "channel-logo-picture"

private const val TEXT_SHARE = 0.36f
private const val FULL_SIZE_LENGTH = 2.6f
private const val CORNER_PERCENT = 22
