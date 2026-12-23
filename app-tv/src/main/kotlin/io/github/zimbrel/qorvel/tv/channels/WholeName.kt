package io.github.zimbrel.qorvel.tv.channels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.tv.material3.Text
import kotlin.math.ceil

/** How a name is written whole: [text], and whether the number that goes with it is under it rather than beside it. In all, [height] pixels. */
internal class WholeName(val text: String, val isNumberUnder: Boolean, val height: Int)

/** Called at each text measured for a name or a line of a panel: what counts the work done as the remote moves. */
internal val LocalMeasured = staticCompositionLocalOf<(() -> Unit)?> { null }

/**
 * How [name] is written in [room] pixels with [number], [spacing] pixels from it. Its words stay whole: the number goes under it where the
 * longest one would not fit beside, and a word too wide is cut after its hyphens. Only one wider than the room is cut elsewhere.
 * A name that is on one line already, by far the most common, is measured once, [onMeasure] being told of each measure.
 */
internal fun TextMeasurer.wholeName(name: String, number: String, style: TextStyle, room: Int, spacing: Int, onMeasure: () -> Unit = {}): WholeName {
    fun measured(text: String, lines: Int, constraints: Constraints = Constraints()): TextLayoutResult {
        onMeasure()
        return measure(text, style, maxLines = lines, constraints = constraints)
    }
    val count = measured(number, 1).size
    val beside = room - spacing - count.width
    val alone = measured(name, 1).size
    if (alone.width <= beside) return WholeName(name, false, alone.height)
    // The hyphens are no place to cut for Android, which would cut anywhere else.
    val cut = name.replace(HYPHEN, "-\u200B")
    val isNumberUnder = ceil(measured(cut, Int.MAX_VALUE).multiParagraph.minIntrinsicWidth).toInt() > beside
    val width = (if (isNumberUnder) room else beside).coerceAtLeast(0)
    val text = if (name.split(' ').maxOf { measured(it, 1).size.width } > width) cut else name
    val height = measured(text, NAME_LINES, Constraints(maxWidth = width)).size.height
    return WholeName(text, isNumberUnder, height + if (isNumberUnder) count.height else 0)
}

/** What was measured for the names of one column: the line the remote is on is asked for by its height, then by its layout, and is measured once. */
internal class WholeNames {
    private val kept = LinkedHashMap<Key, WholeName>()

    private data class Key(val name: String, val number: String, val style: TextStyle, val room: Int, val spacing: Int, val density: Density)

    fun of(measurer: TextMeasurer, name: String, number: String, style: TextStyle, room: Int, spacing: Int, density: Density, onMeasure: () -> Unit): WholeName {
        val key = Key(name, number, style, room, spacing, density)
        kept.remove(key)?.let { kept[key] = it; return it }
        val whole = measurer.wholeName(name, number, style, room, spacing, onMeasure)
        kept[key] = whole
        // The line the remote is on, and the one it has just left.
        if (kept.size > KEPT) kept.remove(kept.keys.first())
        return whole
    }
}

internal val LocalWholeNames = compositionLocalOf<WholeNames?> { null }

private const val KEPT = 4

/** The whole [name] with its [number], as [wholeName] has them. */
@Composable
internal fun WholeNameLine(name: String, number: String, color: Color, numberColor: Color, style: TextStyle, spacing: Dp, modifier: Modifier) = BoxWithConstraints(modifier) {
    val measurer = rememberTextMeasurer()
    val between = with(LocalDensity.current) { spacing.roundToPx() }
    val names = LocalWholeNames.current ?: remember { WholeNames() }
    val whole = names.of(measurer, name, number, style, constraints.maxWidth, between, LocalDensity.current, LocalMeasured.current ?: {})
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
