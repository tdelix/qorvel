package io.github.zimbrel.qorvel.tv.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp

/*
 * The signs of what a stream carries and of how it plays, drawn by the app on a grid of 14: no mark of a brand, the same on every device and at every
 * render level.
 */

/** A sun on the horizon: a picture of a high dynamic range. */
@Composable
internal fun HdrSign(color: Color, size: Dp, modifier: Modifier = Modifier) = Glyph(size, modifier) {
    drawPath(SUN, color)
    drawPath(RAYS, color, style = LINE)
    drawPath(HORIZON, color, style = LINE)
}

/** A speaker, with [waves] (0, 1 or 2) of sound coming out of it. */
@Composable
internal fun SoundSign(color: Color, size: Dp, waves: Int, modifier: Modifier = Modifier) = Glyph(size, modifier) {
    drawPath(SPEAKER, color)
    if (waves > 0) drawPath(NEAR_WAVE, color, style = LINE)
    if (waves > 1) drawPath(FAR_WAVE, color, style = LINE)
}

/** What a player does with what it plays, as every player draws it. */
internal enum class PlayerSign(data: String) {
    BACK("M7 2.5v9L1 7z M13 2.5v9L7 7z"),
    PLAY("M3 1.8v10.4L12 7z"),
    PAUSE("M3 2.3h2.8v9.4H3z M8.2 2.3H11v9.4H8.2z"),
    FORWARD("M1 2.5v9L7 7z M7 2.5v9L13 7z"),
    ;

    val path = path(data)
}

@Composable
internal fun PlayerSign(sign: PlayerSign, color: Color, size: Dp, modifier: Modifier = Modifier) = Glyph(size, modifier) { drawPath(sign.path, color) }

@Composable
private fun Glyph(size: Dp, modifier: Modifier, draw: DrawScope.() -> Unit) =
    Spacer(modifier.size(size).drawBehind { scale(this.size.width / GRID, pivot = Offset.Zero) { draw() } })

private fun path(data: String): Path = PathParser().parsePathString(data).toPath()

private const val GRID = 14f
private val LINE = Stroke(width = 1.4f, cap = StrokeCap.Round)
private val SUN = path("M2 10 A5 5 0 0 1 12 10 Z")
private val RAYS = path("M7 1.2V3.2 M1.6 4.4 3 5.6 M12.4 4.4 11 5.6")
private val HORIZON = path("M1 12.2H13")
private val SPEAKER = path("M1.5 5h2.6L7.5 2.2v9.6L4.1 9H1.5z")
private val NEAR_WAVE = path("M9.3 4.8a3 3 0 0 1 0 4.4")
private val FAR_WAVE = path("M11.1 3a5.6 5.6 0 0 1 0 8")
