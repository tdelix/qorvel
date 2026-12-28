package io.github.zimbrel.qorvel.tv.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp

/** A cogwheel. Drawn, as [SearchSign] is. */
@Composable
internal fun SettingsSign(color: Color) = Spacer(
    Modifier.size(14.dp).drawBehind {
        val width = 1.6.dp.toPx()
        val radius = size.width * 0.3f
        drawCircle(color, radius, style = Stroke(width))
        repeat(8) { tooth ->
            rotate(tooth * 45f) { drawLine(color, Offset(center.x, 0f), Offset(center.x, center.y - radius), width) }
        }
    },
)
