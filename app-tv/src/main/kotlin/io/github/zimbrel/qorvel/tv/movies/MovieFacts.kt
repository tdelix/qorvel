package io.github.zimbrel.qorvel.tv.movies

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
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
import io.github.zimbrel.qorvel.tv.guide.MoreSign
import io.github.zimbrel.qorvel.tv.guide.SEPARATOR
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import kotlin.time.Duration
import org.jetbrains.compose.resources.stringResource

/** Reads on a summary longer than its room, by whole lines: two for a press, one for each repeat of a key held down. */
@Stable
internal class SummaryScroll {
    val state = ScrollState(0)

    /** The height of a line, in pixels. */
    var line = 0

    /** Whether the summary goes beyond its room. The state tells the largest number before anything is laid out. */
    val isScrollable: Boolean get() = state.maxValue in 1 until Int.MAX_VALUE

    /** Down reads on, Up reads back. False when the key is not for the summary, which it left at its top. */
    fun by(down: Boolean, isHeld: Boolean): Boolean {
        if (!isScrollable || !down && !isHeld && state.value == 0) return false
        state.dispatchRawDelta((if (isHeld) line else line * 2) * if (down) 1f else -1f)
        return true
    }
}

/** On the last button above the summary: Up and Down read it before they leave the button. */
internal fun Modifier.readsOn(summary: SummaryScroll) = onPreviewKeyEvent { event ->
    val isDown = event.key == Key.DirectionDown
    event.type == KeyEventType.KeyDown && (isDown || event.key == Key.DirectionUp) && summary.by(isDown, isHeld = event.nativeKeyEvent.repeatCount > 0)
}

/**
 * What the provider tells of a movie: its year and its length on a line, then its summary, as it is written, on the whole lines that the room
 * left to it holds. [scroll] reads the rest. It is read aloud as it comes.
 */
@Composable
internal fun MovieFacts(details: MovieDetails, scroll: SummaryScroll, modifier: Modifier) = WithBoundedText {
    Column(modifier.testTag(MOVIES_FACTS_TAG).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(4.dp)) {
        val facts = listOfNotNull(details.year?.toString(), details.duration?.let { shownLength(it) }).joinToString(SEPARATOR)
        if (facts.isNotEmpty()) Text(facts, color = CadranColors.Text, style = cadranText(14.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        val summary = details.summary ?: return@Column
        val style = cadranText(14.sp).copy(lineHeight = 1.4.em)
        val line = lineHeight(style)
        SideEffect { scroll.line = line }
        Box(Modifier.wholeLines(line)) {
            // The signs have their own room, whether there is more to read or not: the text does not move for them.
            Text(summary, Modifier.verticalScroll(scroll.state).padding(end = 18.dp).testTag(MOVIES_SUMMARY_TAG), color = CadranColors.TextSecondary, style = style)
            val behind = MaterialTheme.colorScheme.background
            if (scroll.state.canScrollBackward) MoreSign(isUp = true, Modifier.align(Alignment.TopEnd), behind)
            if (scroll.state.canScrollForward) MoreSign(isUp = false, Modifier.align(Alignment.BottomEnd), behind)
        }
    }
}

/** As laid out: one that lacks a pixel would be cut. */
@Composable
private fun lineHeight(style: TextStyle): Int {
    val measurer = rememberTextMeasurer(cacheSize = 1)
    val density = LocalDensity.current
    return remember(measurer, style, density) { measurer.measure("X", style, density = density).size.height }
}

private fun Modifier.wholeLines(line: Int) = layout { measurable, constraints ->
    val room = if (constraints.hasBoundedHeight) constraints.maxHeight / line * line else constraints.maxHeight
    val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = room))
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

@Composable
private fun shownLength(length: Duration): String {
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
