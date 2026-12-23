package io.github.zimbrel.qorvel.tv.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.tv.channels.Brand
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors

/**
 * Where a screen that keeps a place for them shows its first level, then the main menu: the same band at its start, always there and of one width
 * whatever it shows and whatever the size of the texts. The screen begins after it, nothing of it is ever covered.
 */
internal object ScreenBand {
    val WIDTH = 168.dp

    /** On each side of its lines. */
    val MARGIN = 8.dp

    /** In a line of the main menu, on each side of what it says, and after its sign. */
    val LINE_PADDING = 8.dp
    val SIGN_GAP = 8.dp

    val BRAND_START = 20.dp

    /** From its edge to the help of the screen, at the bottom. */
    val HELP_GAP = 16.dp
}

/** The band, its edge and the name of the app, above [content] that starts at [LINES_TOP]. */
@Composable
internal fun ScreenBand(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) = Box(modifier.width(ScreenBand.WIDTH).fillMaxHeight().bandEdge()) {
    Brand(Modifier.padding(start = ScreenBand.BRAND_START, top = BRAND_TOP))
    content()
}

/** The line between what is at the start of the screen and the rest of it. */
internal fun Modifier.bandEdge(): Modifier = drawBehind {
    val x = if (layoutDirection == LayoutDirection.Ltr) size.width - 1.dp.toPx() else 0f
    drawRect(CadranColors.HairlineStrong, Offset(x, 0f), Size(1.dp.toPx(), size.height))
}

/**
 * Draws [content] with the largest text, up to that of the screen, that leaves each of [words] whole on its line of [room]: a word is never cut nor
 * broken. Never under the usual size. [content] is given what its heights are to be multiplied by.
 */
@Composable
internal fun WithWholeWords(words: List<String>, style: TextStyle, room: Dp, content: @Composable (heightScale: Float) -> Unit) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val scale = remember(words, style, room, density, measurer) {
        val longest = words.maxOfOrNull { measurer.measure(it, style, maxLines = 1, softWrap = false).size.width } ?: 0
        // One pixel for what is rounded up.
        val fits = with(density) { room.toPx() - 1f }
        if (density.fontScale <= 1f || longest <= fits) density.fontScale else (density.fontScale * fits / longest).coerceAtLeast(1f)
    }
    CompositionLocalProvider(LocalDensity provides Density(density.density, scale)) { content(scale.coerceAtLeast(1f)) }
}

private val BRAND_TOP = 22.dp
