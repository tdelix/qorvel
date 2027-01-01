package io.github.zimbrel.qorvel.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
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
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** Where the screens take the logos: [addressOf] a channel as its list gives it, which may bear the account of the viewer, to be asked again as [changes] says, and what loads them. */
@Stable
class ChannelLogos(internal val addressOf: suspend (Channel) -> String?, internal val loader: suspend () -> LogoLoader, internal val changes: StateFlow<Int> = MutableStateFlow(0)) {
    /** Which of the logos seen last are dark on no ground of their own, the oldest one first. Used on the main thread alone. */
    private val dark = LinkedHashMap<Logo, Boolean>()

    internal fun isDark(logo: Logo): Boolean? = dark[logo]

    internal fun remember(logo: Logo, isDark: Boolean) {
        dark[logo] = isDark
        if (dark.size > KEPT) dark.remove(dark.keys.first())
    }

    private companion object {
        const val KEPT = 512
    }
}

/** A logo as it is shown: on a light tile if it [isDark], with no ground of its own to be seen on. */
internal class ShownLogo(val picture: ImageBitmap, val isDark: Boolean)

/**
 * Whether what is seen of a logo, its [pixels] in ARGB, is lost on the dark screens of the app: most of it dark, on no ground of its own. One
 * that has much white in it is left as it is, a light tile would lose that.
 */
internal fun isDarkWithoutGround(pixels: IntArray): Boolean {
    var seen = 0
    var dark = 0
    var light = 0
    for (pixel in pixels) {
        if (pixel ushr 24 < 128) continue
        seen++
        val luminance = 0.2126f * linear(pixel shr 16 and 0xFF) + 0.7152f * linear(pixel shr 8 and 0xFF) + 0.0722f * linear(pixel and 0xFF)
        if (luminance < 0.06f) dark++ else if (luminance > 0.6f) light++
    }
    return seen > 0 && seen < pixels.size * 0.95f && dark * 2 >= seen && light * 4 < seen
}

private fun linear(channel: Int): Float = LINEAR[channel]

/** The light each value of a colour gives, as a screen shows it. */
private val LINEAR = FloatArray(256) { (it / 255f).pow(2.2f) }

/** The logos of the app, null where it has none: the names are alone then. */
val LocalChannelLogos = staticCompositionLocalOf<ChannelLogos?> { null }

/** The one size the logos are read in, for each to be read once whatever the screens that show it. */
internal val LOGO_SIZE: Dp = 40.dp

/**
 * Reads the logos of the lines on the screen once the list rests: through one that runs under the finger, nothing is read nor asked for the
 * lines that are already gone.
 */
@Stable
internal class LogoReads(internal val logos: ChannelLogos, private val scroll: LazyListState) {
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
        combine(hasRested, snapshotFlow { scroll.isScrollInProgress }) { rested, isMoving -> rested && !isMoving }.first { it }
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
    val change by logos.changes.collectAsState()
    val reads = remember(logos, scroll, list, change) { LogoReads(logos, scroll) }
    LaunchedEffect(reads) { reads.run() }
    return reads
}

/** The logo of [channel], null until it is there, for good when it cannot be had. */
@Composable
internal fun LogoReads.picture(channel: Channel): ShownLogo? = key(channel) {
    // Kept as the list is made again: a line does not lose its logo for the time it is read again.
    val address by produceState(cached(channel), this) {
        awaitRest()
        value = read(channel)
    }
    pictureOf(logos, address, loader, ::awaitRest)
}

@Composable
private fun pictureOf(logos: ChannelLogos, address: String?, loader: LogoLoader?, beforeAsking: suspend () -> Unit): ShownLogo? {
    val logo = remember(address) { Logo.of(address) }
    if (logo == null || loader == null) return null
    val picture = logoPicture(logo, loader, with(LocalDensity.current) { LOGO_SIZE.toPx() }.roundToInt(), beforeAsking) ?: return null
    return key(logo) {
        // Shown once it is known what it needs: no tile comes under a logo that is there already.
        val isDark by produceState(logos.isDark(logo), picture) {
            if (value == null) value = withContext(Dispatchers.Default) { isDarkWithoutGround(picture.pixels()) }.also { logos.remember(logo, it) }
        }
        isDark?.let { ShownLogo(picture, it) }
    }
}

private fun ImageBitmap.pixels(): IntArray = IntArray(width * height).also { readPixels(it) }

/** [logo] whole, in the square of [LOGO_SIZE] that [modifier] places. */
@Composable
internal fun LogoImage(logo: ShownLogo, contentDescription: String?, modifier: Modifier = Modifier) {
    val ground = if (logo.isDark) Modifier.background(CadranColors.Text, RoundedCornerShape(percent = 22)).padding(4.dp) else Modifier
    Image(logo.picture, contentDescription, modifier.size(LOGO_SIZE).then(ground))
}

/** The logo of [channel] beside its [name], whole, or the initials that stand for it. Not read aloud: the name is. */
@Composable
internal fun ChannelLogo(channel: Channel, name: String, number: Int, reads: LogoReads, modifier: Modifier = Modifier) {
    Box(modifier.size(LOGO_SIZE).clearAndSetSemantics {}, Alignment.Center) {
        when (val picture = reads.picture(channel)) {
            null -> Initials(name, number)
            else -> LogoImage(picture, contentDescription = null)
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
        val change by logos.changes.collectAsState()
        val address by produceState<String?>(null, logos, change) { value = logos.addressOf(channel) }
        val picture = pictureOf(logos, address, loader) { delay(STAYS_ON) }
        if (picture != null) LogoImage(picture, contentDescription = name)
        picture != null
    }
}

/** Longer than a channel stays on when the viewer goes through them. */
private val STAYS_ON = 400.milliseconds
