package io.github.zimbrel.qorvel.tv.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.tv.material3.MaterialTheme

/** What is left empty on each side of the screen, for a TV that cuts the edges of the picture: [percent] of its width and of its height. */
@Immutable
internal data class ScreenMargin(val percent: Int, private val screen: IntSize) {
    /** In pixels, as [vertical]. */
    val horizontal: Int get() = screen.width * percent / 100
    val vertical: Int get() = screen.height * percent / 100

    /** What the screens are reduced to, for as much to fit between the margins as without any. */
    val scale: Float get() = 1f - 2 * percent / 100f
}

/** The one the screens are in now, for what goes beyond it and for the windows over them. */
internal val LocalScreenMargin = compositionLocalOf { ScreenMargin(0, IntSize.Zero) }

/** The margin that is looked at before it is chosen, null for the one in use: the screens take it meanwhile, with a frame at its limit. */
@Stable
internal class MarginTrial {
    var percent: Int? by mutableStateOf(null)
}

internal val LocalMarginTrial = staticCompositionLocalOf { MarginTrial() }

/** That of the device, whatever the margin: null outside of [WithinScreenMargin]. */
private val LocalDeviceDensity = staticCompositionLocalOf<Density?> { null }

/**
 * [content] within a margin of [percent] on each side, reduced by as much: it keeps its size in dp and nothing in it has less room. What
 * is to reach the edges all the same says so with [toTheEdges]. A change of the margin keeps the state of the screens.
 */
@Composable
internal fun WithinScreenMargin(percent: Int, content: @Composable () -> Unit) {
    val trial = remember { MarginTrial() }
    val screen = LocalWindowInfo.current.containerSize
    val shown = trial.percent ?: percent
    val margin = remember(shown, screen) { ScreenMargin(shown, screen) }
    CompositionLocalProvider(LocalScreenMargin provides margin, LocalMarginTrial provides trial, LocalDeviceDensity provides LocalDensity.current) {
        val frame = MaterialTheme.colorScheme.primary
        ReducedByMargin {
            Box(Modifier.inScreenMargin().fillMaxSize().drawWithContent { drawContent(); if (trial.percent != null) drawFrame(frame) }, propagateMinConstraints = true) { content() }
        }
    }
}

/** [content] in the density of what is within the margin. A window starts again from that of the device. */
@Composable
internal fun ReducedByMargin(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val scale = LocalScreenMargin.current.scale
    CompositionLocalProvider(LocalDensity provides if (scale == 1f) density else remember(density, scale) { ReducedDensity(density, scale) }, content = content)
}

/**
 * [content] in the density of the device. A window is made again for each density it is asked in, and what it holds starts over: one
 * that is open while margins are tried, or chosen, is asked in this one; [ReducedByMargin] reduces what it holds.
 */
@Composable
internal fun InDeviceDensity(content: @Composable () -> Unit) {
    val device = LocalDeviceDensity.current ?: LocalDensity.current
    CompositionLocalProvider(LocalDensity provides device, content = content)
}

/** [whole] times [scale], the texts as the dimensions: how it enlarges them stays its own. */
private data class ReducedDensity(private val whole: Density, private val scale: Float) : Density {
    override val density: Float get() = whole.density * scale
    override val fontScale: Float get() = whole.fontScale

    override fun TextUnit.toDp(): Dp = with(whole) { toDp() }
    override fun Dp.toSp(): TextUnit = with(whole) { toSp() }
}

/** Keeps what comes next within the margin, where the place it has reaches the edges of the screen. */
@Composable
internal fun Modifier.inScreenMargin(): Modifier = movedBy(LocalScreenMargin.current, inwards = 1)

/** Gives what comes next the whole screen, from a place that is all that is within the margin. */
@Composable
internal fun Modifier.toTheEdges(): Modifier = movedBy(LocalScreenMargin.current, inwards = -1)

private fun Modifier.movedBy(margin: ScreenMargin, inwards: Int): Modifier {
    if (margin.percent == 0) return this
    val x = margin.horizontal * inwards
    val y = margin.vertical * inwards
    return layout { measurable, constraints ->
        val placeable = measurable.measure(constraints.offset(-2 * x, -2 * y))
        layout(constraints.constrainWidth(placeable.width + 2 * x), constraints.constrainHeight(placeable.height + 2 * y)) { placeable.place(x, y) }
    }
}

/** Just inside the limit: without a margin, it is the edge of the screen. */
private fun DrawScope.drawFrame(color: Color) {
    val line = FRAME.toPx()
    drawRect(color, Offset(line / 2, line / 2), Size(size.width - line, size.height - line), style = Stroke(line))
}

private val FRAME = 3.dp
