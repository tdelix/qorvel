package io.github.zimbrel.qorvel.tv.movies

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.sources.MovieDetails
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.device.inFront
import io.github.zimbrel.qorvel.tv.guide.SEPARATOR
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/**
 * Above the wall, the title the remote is on: its name, its [category] with what else is known of it, then the start of its summary, on the
 * whole lines that are left. What is not told leaves its room empty. [status] is what is to be known of the catalogue, null for nothing;
 * [endRoom] is taken at the end of its first line.
 */
@Composable
internal fun TitleUnderRemote(title: MovieEntry, category: String?, details: MovieDetails?, status: String?, modifier: Modifier, endRoom: Dp = 0.dp) = WithBoundedText {
    Column(modifier) {
        // What has the remote says it aloud. The letter that goes by has the end of its line.
        Text(
            remember(title) { title.title }, Modifier.padding(end = 48.dp + endRoom).clearAndSetSemantics { testTag = MOVIES_UNDER_REMOTE_TAG },
            style = cadranTitle(20.sp).copy(lineHeight = 1.25.em), maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Row(Modifier.padding(bottom = 3.dp), Arrangement.spacedBy(14.dp)) {
            // The category first: what comes later moves nothing.
            val facts = listOfNotNull(category, details?.year?.toString(), details?.duration?.let { shownLength(it) }).joinToString(SEPARATOR)
            Text(facts, Modifier.weight(1f, fill = false).alignByBaseline().testTag(MOVIES_UNDER_REMOTE_FACTS_TAG), color = CadranColors.Text, style = cadranText(13.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (status != null) Text(
                status, Modifier.weight(1.5f, fill = false).alignByBaseline().semantics { liveRegion = LiveRegionMode.Polite }.testTag(MOVIES_STATUS_TAG),
                color = CadranColors.TextSecondary, style = cadranText(12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        val style = cadranText(13.5.sp).copy(lineHeight = 1.4.em)
        val line = lineHeight(style)
        details?.summary?.let {
            Text(
                it, Modifier.weight(1f, fill = false).wholeLines(line).semantics { liveRegion = LiveRegionMode.Polite }.testTag(MOVIES_UNDER_REMOTE_SUMMARY_TAG),
                color = CadranColors.TextSecondary, style = style, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * What is told of [title], null until it is known: nothing is looked for while the remote goes by. What is there already comes as it rests;
 * the rest is asked for only once it stayed for [ASKED_AFTER] in all, if it [canAsk], and in front alone.
 */
@Composable
internal fun toldUnderRemote(title: MovieEntry, source: TitlesSource, rest: RemoteRest, canAsk: Boolean): MovieDetails? = key(title.key) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val told by produceState<MovieDetails?>(null, source, lifecycle, canAsk) {
        lifecycle.inFront().collectLatest { isInFront ->
            if (!isInFront || value != null) return@collectLatest
            rest.await()
            value = source.toldOf(title)
            if (value != null || !canAsk) return@collectLatest
            delay(ASKED_AFTER - RemoteRest.RESTS_AFTER)
            value = source.askedOf(title)
        }
    }
    told
}

/** The remote is on a title for its own sake, and not on its way. */
internal val ASKED_AFTER = 1_000.milliseconds

internal const val MOVIES_UNDER_REMOTE_TAG = "movies-under-remote"
internal const val MOVIES_UNDER_REMOTE_FACTS_TAG = "movies-under-remote-facts"
internal const val MOVIES_UNDER_REMOTE_SUMMARY_TAG = "movies-under-remote-summary"
