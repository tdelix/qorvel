package io.github.zimbrel.qorvel.tv.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** A television on its foot. Drawn, as [SearchSign] is, and so are those below. */
@Composable
internal fun TvSign(color: Color) = Drawn { width ->
    frame(color, top = 0.1f, bottom = 0.76f, width)
    drawLine(color, Offset(size.width * 0.3f, size.height - width / 2), Offset(size.width * 0.7f, size.height - width / 2), width)
}

/** A film, its holes on both sides. */
@Composable
internal fun FilmSign(color: Color, side: Dp = SCREEN_SIGN_SIZE) = Drawn(side) { width ->
    frame(color, top = 0.06f, bottom = 0.94f, width)
    for (x in listOf(0.3f, 0.7f)) drawLine(color, Offset(size.width * x, size.height * 0.06f), Offset(size.width * x, size.height * 0.94f), width * 0.7f)
    for (x in listOf(0f, 0.7f)) for (y in listOf(0.35f, 0.65f)) {
        drawLine(color, Offset(size.width * x, size.height * y), Offset(size.width * (x + 0.3f), size.height * y), width * 0.7f)
    }
}

/** Pictures one behind the other. */
@Composable
internal fun SeriesSign(color: Color) = Drawn { width ->
    frame(color, top = 0.42f, bottom = 0.96f, width)
    drawLine(color, Offset(size.width * 0.12f, size.height * 0.24f), Offset(size.width * 0.88f, size.height * 0.24f), width)
    drawLine(color, Offset(size.width * 0.24f, size.height * 0.06f), Offset(size.width * 0.76f, size.height * 0.06f), width)
}

/** More opens under it. */
@Composable
internal fun OpenSign(color: Color) = Drawn(12.dp) { width ->
    val bottom = Offset(size.width / 2, size.height * 0.68f)
    drawLine(color, Offset(size.width * 0.18f, size.height * 0.36f), bottom, width * 1.2f, StrokeCap.Round)
    drawLine(color, bottom, Offset(size.width * 0.82f, size.height * 0.36f), width * 1.2f, StrokeCap.Round)
}

/** What is done. */
@Composable
internal fun CheckSign(color: Color, side: Dp = SCREEN_SIGN_SIZE) = Drawn(side) { width ->
    val corner = Offset(size.width * 0.4f, size.height * 0.78f)
    drawLine(color, Offset(size.width * 0.12f, size.height * 0.5f), corner, width, StrokeCap.Round)
    drawLine(color, corner, Offset(size.width * 0.9f, size.height * 0.22f), width, StrokeCap.Round)
}

@Composable
private fun Drawn(side: Dp = SCREEN_SIGN_SIZE, draw: DrawScope.(strokeWidth: Float) -> Unit) = Spacer(Modifier.size(side).drawBehind { draw(1.6.dp.toPx() * (side / SCREEN_SIGN_SIZE)) })

internal val SCREEN_SIGN_SIZE = 14.dp

private fun DrawScope.frame(color: Color, top: Float, bottom: Float, width: Float) = drawRoundRect(
    color, Offset(width / 2, size.height * top), Size(size.width - width, size.height * (bottom - top)), CornerRadius(1.5.dp.toPx()), style = Stroke(width),
)
