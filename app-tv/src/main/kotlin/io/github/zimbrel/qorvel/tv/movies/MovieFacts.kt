package io.github.zimbrel.qorvel.tv.movies

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.sources.MovieDetails
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.guide_minutes
import io.github.zimbrel.qorvel.resources.movies_hours
import io.github.zimbrel.qorvel.resources.movies_hours_minutes
import io.github.zimbrel.qorvel.resources.movies_summary_leave
import io.github.zimbrel.qorvel.tv.guide.MoreSign
import io.github.zimbrel.qorvel.tv.guide.SEPARATOR
import io.github.zimbrel.qorvel.tv.ui.OK_KEYS
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import kotlin.time.Duration
import org.jetbrains.compose.resources.stringResource

/**
 * A summary longer than its room, which takes the remote to be read, by whole lines: two for a press, one for each repeat of a key held down.
 * It is at its top whenever the remote is elsewhere.
 */
@Stable
internal class SummaryReading {
    val state = ScrollState(0)
    val focus = FocusRequester()

    /** The remote is on it. */
    var isRead by mutableStateOf(false)

    /** The height of a line, in pixels. */
    var line = 0

    /** Whether the summary goes beyond its room, where a line of it shows at least. The state tells the largest number before anything is laid out. */
    val isScrollable: Boolean get() = state.viewportSize > 0 && state.maxValue in 1 until Int.MAX_VALUE

    fun by(down: Boolean, isHeld: Boolean) {
        state.dispatchRawDelta((if (isHeld) line else line * 2) * if (down) 1f else -1f)
    }

    fun toItsTop() {
        state.dispatchRawDelta(-state.value.toFloat())
    }
}

/** On the last button above the summary, or on one that is with it where [isLast] says so: Down takes the remote to it, and reads on. */
internal fun Modifier.readsOn(summary: SummaryReading, isLast: () -> Boolean = { true }) = onPreviewKeyEvent { event ->
    (event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown && summary.isScrollable && isLast()).also {
        if (it) {
            summary.focus.requestFocus()
            summary.by(down = true, event.isHeld)
        }
    }
}

/**
 * Up past the first word, and OK, leave the summary by [onLeave]: neither plays anything. OK does as it comes up, for the button that has the
 * remote then to see nothing of it. Not a clickable, which has no focus once the screen was touched.
 */
private fun Modifier.read(summary: SummaryReading, label: String, onLeave: () -> Unit) = onPreviewKeyEvent { event ->
    when (event.key) {
        Key.DirectionDown, Key.DirectionUp -> (event.type == KeyEventType.KeyDown).also {
            if (it) {
                summary.by(event.key == Key.DirectionDown, event.isHeld)
                if (event.key == Key.DirectionUp && summary.state.value == 0) onLeave()
            }
        }
        in OK_KEYS -> true.also { if (event.type == KeyEventType.KeyUp) onLeave() }
        else -> false
    }
}.focusRequester(summary.focus).onFocusChanged { if (!it.isFocused) summary.toItsTop() }.focusable().semantics(mergeDescendants = true) {
    onClick(label) { onLeave(); true }
}

private val KeyEvent.isHeld: Boolean get() = nativeKeyEvent.repeatCount > 0

/**
 * What the provider tells of a movie: its year and its length on a line, then its summary, as it is written, on the whole lines that the room
 * left to it holds. [reading] reads the rest, until the remote leaves it by [onLeave]. It is read aloud as it comes.
 */
@Composable
internal fun MovieFacts(details: MovieDetails, reading: SummaryReading, onLeave: () -> Unit, modifier: Modifier) = WithBoundedText {
    val aloud = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    val style = cadranText(14.sp).copy(lineHeight = 1.4.em)
    val line = lineHeight(style)
    Column(modifier.testTag(MOVIES_FACTS_TAG), Arrangement.spacedBy(FACTS_GAP)) {
        val facts = listOfNotNull(details.year?.toString(), details.duration?.let { shownLength(it) }).joinToString(SEPARATOR)
        if (facts.isNotEmpty()) Text(facts, aloud.then(if (details.summary != null) Modifier.leavesRoomFor(line) else Modifier), color = CadranColors.Text, style = cadranText(14.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        val summary = details.summary ?: return@Column
        SideEffect { reading.line = line }
        // One that loses its last line under the remote keeps it, until it is left.
        val remote = if (reading.isScrollable || reading.isRead) Modifier.read(reading, stringResource(Res.string.movies_summary_leave), onLeave) else Modifier
        Box(Modifier.onFocusChanged { reading.isRead = it.hasFocus }.then(remote).wholeLines(line)) {
            // The signs have their own room, whether there is more to read or not: the text does not move for them.
            Text(
                summary, aloud.verticalScroll(reading.state).padding(end = 18.dp).testTag(MOVIES_SUMMARY_TAG),
                color = if (reading.isRead) CadranColors.Text else CadranColors.TextSecondary, style = style,
            )
            val sign = if (reading.isRead) MaterialTheme.colorScheme.primary else CadranColors.TextSecondary
            val behind = MaterialTheme.colorScheme.background
            if (reading.isScrollable && reading.state.canScrollBackward) MoreSign(isUp = true, Modifier.align(Alignment.TopEnd), behind, sign)
            if (reading.isScrollable && reading.state.canScrollForward) MoreSign(isUp = false, Modifier.align(Alignment.BottomEnd), behind, sign)
        }
    }
}

/** Goes where the room holds a [line] of the summary without it, and none with it. */
private fun Modifier.leavesRoomFor(line: Int) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val needed = FACTS_GAP.roundToPx() + line
    if (constraints.hasBoundedHeight && constraints.maxHeight in needed until needed + placeable.height) layout(0, 0) {}
    else layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

private val FACTS_GAP = 4.dp

/** As laid out: one that lacks a pixel would be cut. */
@Composable
internal fun lineHeight(style: TextStyle): Int {
    val measurer = rememberTextMeasurer(cacheSize = 1)
    val density = LocalDensity.current
    return remember(measurer, style, density) { measurer.measure("X", style, density = density).size.height }
}

internal fun Modifier.wholeLines(line: Int) = layout { measurable, constraints ->
    val room = if (constraints.hasBoundedHeight) constraints.maxHeight / line * line else constraints.maxHeight
    val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = room))
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

@Composable
internal fun shownLength(length: Duration): String {
    val hours = length.inWholeHours
    val minutes = length.inWholeMinutes % 60
    return when {
        hours == 0L -> stringResource(Res.string.guide_minutes, minutes)
        minutes == 0L -> stringResource(Res.string.movies_hours, hours)
        else -> stringResource(Res.string.movies_hours_minutes, hours, minutes)
    }
}

internal const val MOVIES_FACTS_TAG = "movies-facts"
internal const val MOVIES_SUMMARY_TAG = "movies-summary"
