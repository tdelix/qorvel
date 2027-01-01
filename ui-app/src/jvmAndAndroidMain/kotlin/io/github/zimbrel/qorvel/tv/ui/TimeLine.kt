package io.github.zimbrel.qorvel.tv.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors

/** How far the line of the time goes on each side of its middle, in pixels. */
fun Density.timeLineReach(): Int = (WIDTH.roundToPx() + 1) / 2 + EDGE.roundToPx()

/**
 * The line of the time of a guide, from [top] to the bottom, its [middle] on a whole pixel: what draws a part of it, a programme or the grid,
 * draws the same pixels. Dark on both sides, it shows over the chosen programme too, which has its colour.
 */
fun DrawScope.drawTimeLine(middle: Float, accent: Color, top: Float = 0f) {
    val line = WIDTH.roundToPx()
    val edge = EDGE.roundToPx()
    val left = middle - line / 2
    drawRect(EDGE_COLOUR, Offset(left - edge, top), Size((line + 2 * edge).toFloat(), size.height - top))
    drawRect(accent, Offset(left, top), Size(line.toFloat(), size.height - top))
}

/**
 * The text a guide writes over the line of the time, as it was laid out.
 *
 * @param isOfItsColour whether the text has the colour of the line: what is dark around its letters is then all that tells them from it.
 */
class TextOnTimeLine(private val isOfItsColour: Boolean = false) {
    private var layout: TextLayoutResult? = null

    /** What it takes along the line, in pixels. */
    val width: Int get() = layout?.size?.width ?: 0

    fun onLayout(result: TextLayoutResult) {
        layout = result
    }

    /** Where the line crosses it, its letters are outlined in [colour], for them to be read on that of the line. To be drawn before them. */
    internal fun DrawScope.drawOutline(middle: Float, colour: Color) {
        val text = layout ?: return
        val reach = timeLineReach()
        if (middle < -reach || middle > size.width + reach) return
        clipRect(left = middle - reach, right = middle + reach) { drawText(text, colour, drawStyle = Stroke((if (isOfItsColour) OUTLINE * 2 else OUTLINE).toPx(), join = StrokeJoin.Round)) }
    }
}

/** For the text [laid] out there, over the line of the time whose [middle] is told from the left of it, null where there is none. All is read as it draws. */
fun Modifier.outlinedOnTimeLine(laid: TextOnTimeLine, colour: () -> Color, middle: DrawScope.() -> Float?): Modifier = drawBehind {
    middle()?.let { with(laid) { drawOutline(it, colour()) } }
}

private val WIDTH = 2.dp
private val EDGE = 1.dp
private val EDGE_COLOUR = CadranColors.Night.copy(alpha = 0.75f)

/** Half of it is under the letters. */
private val OUTLINE = 1.5.dp
