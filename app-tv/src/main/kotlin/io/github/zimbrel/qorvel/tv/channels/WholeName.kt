package io.github.zimbrel.qorvel.tv.channels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.tv.material3.Text
import kotlin.math.ceil

/** How a name is written whole: [text], and whether the number that goes with it is under it rather than beside it. In all, [height] pixels. */
internal class WholeName(val text: String, val isNumberUnder: Boolean, val height: Int)

/**
 * How [name] is written in [room] pixels with [number], [spacing] pixels from it. Its words stay whole: the number goes under it where the
 * longest one would not fit beside, and a word too wide is cut after its hyphens. Only one wider than the room is cut elsewhere.
 */
internal fun TextMeasurer.wholeName(name: String, number: String, style: TextStyle, room: Int, spacing: Int): WholeName {
    val beside = room - spacing - measure(number, style, maxLines = 1).size.width
    // The hyphens are no place to cut for Android, which would cut anywhere else.
    val cut = name.replace(HYPHEN, "-\u200B")
    val isNumberUnder = longestWord(cut, style) > beside
    val width = (if (isNumberUnder) room else beside).coerceAtLeast(0)
    val text = if (name.split(' ').maxOf { measure(it, style, maxLines = 1).size.width } > width) cut else name
    val height = measure(text, style, maxLines = NAME_LINES, constraints = Constraints(maxWidth = width)).size.height
    return WholeName(text, isNumberUnder, height + if (isNumberUnder) measure(number, style, maxLines = 1).size.height else 0)
}

private fun TextMeasurer.longestWord(text: String, style: TextStyle) = ceil(measure(text, style).multiParagraph.minIntrinsicWidth).toInt()

/** The whole [name] with its [number], as [wholeName] has them. */
@Composable
internal fun WholeNameLine(name: String, number: String, color: Color, numberColor: Color, style: TextStyle, spacing: Dp, modifier: Modifier) = BoxWithConstraints(modifier) {
    val measurer = rememberTextMeasurer()
    val between = with(LocalDensity.current) { spacing.roundToPx() }
    val whole = remember(measurer, name, number, style, constraints.maxWidth, between) { measurer.wholeName(name, number, style, constraints.maxWidth, between) }
    val text = @Composable { its: Modifier -> Text(whole.text, its, color = color, style = style, maxLines = NAME_LINES, overflow = TextOverflow.Ellipsis) }
    val count = @Composable { its: Modifier -> Text(number, its, color = numberColor, style = style, maxLines = 1) }
    if (whole.isNumberUnder) {
        Column {
            text(Modifier.fillMaxWidth())
            count(Modifier.align(Alignment.End))
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(spacing), verticalAlignment = Alignment.CenterVertically) {
            text(Modifier.weight(1f))
            count(Modifier)
        }
    }
}

/** Enough for the longest name a playlist may have; one of a provider may be longer. */
private const val NAME_LINES = 6

private val HYPHEN = Regex("-(?=\\p{L})")
