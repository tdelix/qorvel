package io.github.zimbrel.qorvel.tv.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/** A clock, before what was done already. Drawn, as the magnifier. */
@Composable
internal fun ClockSign(color: Color) = Spacer(
    Modifier.size(15.dp).drawBehind {
        val width = 1.3.dp.toPx()
        fun at(x: Float, y: Float) = Offset(size.width * x, size.height * y)
        drawCircle(color, size.width * 0.4f, style = Stroke(width))
        drawLine(color, at(0.5f, 0.28f), at(0.5f, 0.52f), width)
        drawLine(color, at(0.5f, 0.52f), at(0.66f, 0.6f), width)
    },
)

/** A magnifier. Drawn: few devices have one in their fonts. */
@Composable
internal fun SearchSign(color: Color) = Spacer(
    Modifier.size(14.dp).drawBehind {
        val width = 1.6.dp.toPx()
        val radius = size.width * 0.36f
        val center = Offset(radius + width / 2, radius + width / 2)
        drawCircle(color, radius, center, style = Stroke(width))
        val edge = center + Offset(radius, radius) * 0.75f
        drawLine(color, edge, Offset(size.width, size.height), width)
    },
)
