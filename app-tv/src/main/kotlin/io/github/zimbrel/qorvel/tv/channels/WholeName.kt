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

/**
 * How a name is written whole: [text], and whether the number that goes with it is under it rather than beside it. In all, [height] pixels, and
 * [restHeight] where it has [REST_LINES] at most.
 */
internal class WholeName(val text: String, val isNumberUnder: Boolean, val height: Int, val restHeight: Int = height)

/** Called at each text measured for a name or a line of a panel: what counts the work done as the remote moves. */
internal val LocalMeasured = staticCompositionLocalOf<(() -> Unit)?> { null }

/**
 * How [name] is written in [room] pixels with [number], [spacing] pixels from it, or alone where that is empty. Its words stay whole: the number
 * goes under it where the longest one would not fit beside, and a word too wide is cut after its hyphens. Only one wider than the room is cut
 * elsewhere, unless [withWordsCut] did it.
 * A name that is on one line already, by far the most common, is measured once, [onMeasure] being told of each measure.
 */
internal fun TextMeasurer.wholeName(name: String, number: String, style: TextStyle, room: Int, spacing: Int, onMeasure: () -> Unit = {}): WholeName {
    fun measured(text: String, lines: Int, constraints: Constraints = Constraints()): TextLayoutResult {
        onMeasure()
        return measure(text, style, maxLines = lines, constraints = constraints)
    }
    val count = if (number.isEmpty()) null else measured(number, 1).size
    val beside = if (count == null) room else room - spacing - count.width
    val alone = measured(name, 1).size
    if (alone.width <= beside) return WholeName(name, false, alone.height)
    val cut = name.endingAfterHyphens()
    val isNumberUnder = count != null && ceil(measured(cut, Int.MAX_VALUE).multiParagraph.minIntrinsicWidth).toInt() > beside
    val width = (if (isNumberUnder) room else beside).coerceAtLeast(0)
    val text = if (name.split(' ').maxOf { measured(it, 1).size.width } > width) cut else name
    val layout = measured(text, WHOLE_NAME_LINES, Constraints(maxWidth = width))
    val height = layout.size.height
    val restHeight = if (layout.lineCount > REST_LINES) ceil(layout.getLineBottom(REST_LINES - 1)).toInt() else height
    val under = if (isNumberUnder) checkNotNull(count).height else 0
    return WholeName(text, isNumberUnder, height + under, restHeight + under)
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
        // Those of a screen, and the ones the remote has just left.
        if (kept.size > KEPT) kept.remove(kept.keys.first())
        return whole
    }
}

internal val LocalWholeNames = compositionLocalOf<WholeNames?> { null }

private const val KEPT = 64

/** The whole [name] with its [number], as [wholeName] has them; its first [lines] alone where it takes more. */
@Composable
internal fun WholeNameLine(name: String, number: String, color: Color, numberColor: Color, style: TextStyle, spacing: Dp, modifier: Modifier, lines: Int = WHOLE_NAME_LINES) = BoxWithConstraints(modifier) {
    val measurer = rememberTextMeasurer()
    val between = with(LocalDensity.current) { spacing.roundToPx() }
    val names = LocalWholeNames.current ?: remember { WholeNames() }
    val whole = names.of(measurer, name, number, style, constraints.maxWidth, between, LocalDensity.current, LocalMeasured.current ?: {})
    val text = @Composable { its: Modifier -> Text(whole.text, its, color = color, style = style, maxLines = lines, overflow = TextOverflow.Ellipsis) }
    val count = @Composable { its: Modifier -> if (number.isNotEmpty()) Text(number, its, color = numberColor, style = style, maxLines = 1) }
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
internal const val WHOLE_NAME_LINES = 6

/** The most a name takes in the list while the remote is elsewhere. */
internal const val REST_LINES = 2

/**
 * [name] with each word wider than [room] cut where the room ends, which a sign then says: a line would break it anywhere, and say nothing.
 * It is given back as it is where none is, by far the most common.
 */
internal fun TextMeasurer.withWordsCut(name: String, style: TextStyle, room: Int): String {
    fun widest(text: String) = ceil(measure(text, style).multiParagraph.minIntrinsicWidth).toInt()
    if (measure(name, style, maxLines = 1, softWrap = false).size.width <= room) return name
    return name.split(WORD_ENDS).joinToString("") { part ->
        val word = part.trimEnd()
        if (widest(word) <= room) return@joinToString part
        val sign = measure(CUT, style, maxLines = 1).size.width
        val kept = measure(word, style, constraints = Constraints(maxWidth = (room - sign).coerceAtLeast(0))).getLineEnd(0)
        word.take(kept) + CUT + part.drop(word.length)
    }
}

/** Where a line may end, each part keeping what ends it. */
private val WORD_ENDS = Regex("(?<=[\\s/])|(?<=-)(?=\\p{L})")

private const val CUT = "\u2026"

/** With lines that may end after its hyphens: they are no place to cut for Android, which would cut anywhere else. */
internal fun String.endingAfterHyphens(): String = replace(HYPHEN, "-\u200B")

private val HYPHEN = Regex("-(?=\\p{L})")
