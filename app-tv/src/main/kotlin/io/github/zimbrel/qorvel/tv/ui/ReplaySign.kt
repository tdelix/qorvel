package io.github.zimbrel.qorvel.tv.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Says that a channel or a programme can be replayed. Drawn: few devices have such a sign in their fonts. */
@Composable
internal fun ReplaySign(color: Color, size: Dp, modifier: Modifier = Modifier) = ReplaySign({ color }, size, modifier)

/** [color] is read when it draws: one that changes composes nothing. */
@Composable
internal fun ReplaySign(color: () -> Color, size: Dp, modifier: Modifier = Modifier) =
    Spacer(modifier.size(size).drawBehind { drawReplaySign(color(), 1.dp.toPx() * (size / SIZE).coerceAtMost(MAX_WIDTH)) })

/** A turn back: three quarters of a circle that end in an arrow, at the top left. */
private fun DrawScope.drawReplaySign(color: Color, stroke: Float) {
    val inset = stroke * 1.5f
    val arc = Size(size.width - inset * 2, size.height - inset * 2)
    drawArc(color, startAngle = 225f, sweepAngle = 290f, useCenter = false, Offset(inset, inset), arc, style = Stroke(stroke))
    val tip = size.width * 0.42f
    drawPath(
        Path().apply {
            moveTo(0f, 0f)
            lineTo(tip, tip)
            lineTo(0f, tip)
            close()
        },
        color,
    )
}

/** The size the sign is one dp wide at. */
private val SIZE = 7.dp
private const val MAX_WIDTH = 1.4f
