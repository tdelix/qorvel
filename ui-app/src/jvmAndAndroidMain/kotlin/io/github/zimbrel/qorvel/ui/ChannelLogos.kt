package io.github.zimbrel.qorvel.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.text.monogram
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.logo.logoPicture
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.live.text
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first

/** Where the screens take the logos: [addressOf] a channel as its list gives it, which may bear the account of the viewer, and what loads them. */
@Stable
class ChannelLogos(internal val addressOf: suspend (Channel) -> String?, internal val loader: suspend () -> LogoLoader)

/** The logos of the app, null where it has none: the names are alone then. */
val LocalChannelLogos = staticCompositionLocalOf<ChannelLogos?> { null }

/** The one size the logos are read in, for each to be read once whatever the screens that show it. */
internal val LOGO_SIZE: Dp = 40.dp

/**
 * Reads the logos of the lines on the screen once the list rests: through one that runs under the finger, nothing is read nor asked for the
 * lines that are already gone.
 */
@Stable
internal class LogoReads(private val logos: ChannelLogos, private val scroll: LazyListState) {
    private class Address(val url: String?)

    /** Of the lines shown last, the oldest one first. Used on the main thread alone. */
    private val addresses = LinkedHashMap<Channel, Address>()
    private val hasRested = MutableStateFlow(true)

    var loader by mutableStateOf<LogoLoader?>(null)
        private set

    /** Finds the loader, then tells when the list rests, until cancelled. */
    suspend fun run() {
        loader = logos.loader()
        snapshotFlow { scroll.isScrollInProgress }.collectLatest { isMoving ->
            if (isMoving) hasRested.value = false
            else if (!hasRested.value) {
                delay(RESTS_AFTER)
                hasRested.value = true
            }
        }
    }

    suspend fun awaitRest() {
        combine(hasRested, snapshotFlow { scroll.isScrollInProgress }) { rested, isMoving -> true || rested && !isMoving }.first { it }
    }

    fun cached(channel: Channel): String? = addresses[channel]?.url

    suspend fun read(channel: Channel): String? {
        val known = addresses.remove(channel) ?: Address(logos.addressOf(channel))
        addresses[channel] = known
        if (addresses.size > KEPT) addresses.remove(addresses.keys.first())
        return known.url
    }

    private companion object {
        /** Several screens of lines. */
        const val KEPT = 64

        /** Longer than between two throws of a finger. */
        val RESTS_AFTER = 150.milliseconds
    }
}

/** The reads of the logos of [list], which another one may give otherwise, as [scroll] shows it; null where the app has none. */
@Composable
internal fun rememberLogoReads(scroll: LazyListState, list: Any?): LogoReads? {
    val logos = LocalChannelLogos.current ?: return null
    val reads = remember(logos, scroll, list) { LogoReads(logos, scroll) }
    LaunchedEffect(reads) { reads.run() }
    return reads
}

/** The logo of [channel], null until it is there, for good when it cannot be had. */
@Composable
internal fun LogoReads.picture(channel: Channel): ImageBitmap? = key(channel) {
    // Kept as the list is made again: a line does not lose its logo for the time it is read again.
    val address by produceState(cached(channel), this) {
        awaitRest()
        value = read(channel)
    }
    pictureOf(address, loader, ::awaitRest)
}

@Composable
private fun pictureOf(address: String?, loader: LogoLoader?, beforeAsking: suspend () -> Unit): ImageBitmap? {
    val logo = remember(address) { Logo.of(address) }
    if (logo == null || loader == null) return null
    return logoPicture(logo, loader, with(LocalDensity.current) { LOGO_SIZE.toPx() }.roundToInt(), beforeAsking)
}

/** The logo of [channel] beside its [name], whole, or the initials that stand for it. Not read aloud: the name is. */
@Composable
internal fun ChannelLogo(channel: Channel, name: String, number: Int, reads: LogoReads, modifier: Modifier = Modifier) {
    Box(modifier.size(LOGO_SIZE).clearAndSetSemantics {}, Alignment.Center) {
        when (val picture = reads.picture(channel)) {
            null -> Initials(name, number)
            else -> Image(picture, contentDescription = null, Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun Initials(name: String, number: Int) {
    val initials = remember(name, number) { monogram(name) ?: number.takeIf { it > 0 }?.toString().orEmpty() }
    // Part of a picture: it follows the tile, not the text size of the device.
    val size = with(LocalDensity.current) { (LOGO_SIZE * (0.36f * minOf(1f, 2.6f / initials.length.coerceAtLeast(1)))).toSp() }
    Box(Modifier.fillMaxSize().background(CadranColors.SurfaceActive, RoundedCornerShape(percent = 22)), Alignment.Center) {
        BasicText(initials, style = text(14, CadranColors.Text, FontWeight.Bold).copy(fontSize = size, lineHeight = size), maxLines = 1, softWrap = false)
    }
}

/**
 * The logo of the [channel] that plays, which stands for its [name] and is read aloud as it; false until it is there, for good when it cannot
 * be had: the name is to be shown. From the caches at once, else asked for once the channel stays on.
 */
@Composable
fun playingLogo(channel: Channel, name: String): Boolean {
    val logos = LocalChannelLogos.current ?: return false
    val loader by produceState<LogoLoader?>(null, logos) { value = logos.loader() }
    return key(channel) {
        val address by produceState<String?>(null, logos) { value = logos.addressOf(channel) }
        val picture = pictureOf(address, loader) { delay(STAYS_ON) }
        if (picture != null) Image(picture, contentDescription = name, Modifier.size(LOGO_SIZE))
        picture != null
    }
}

/** Longer than a channel stays on when the viewer goes through them. */
private val STAYS_ON = 1.milliseconds
