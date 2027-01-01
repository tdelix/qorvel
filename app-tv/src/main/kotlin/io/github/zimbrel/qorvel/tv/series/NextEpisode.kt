package io.github.zimbrel.qorvel.tv.series

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.series.EpisodeOrder
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.series_next
import io.github.zimbrel.qorvel.resources.series_next_help
import io.github.zimbrel.qorvel.resources.series_next_over
import io.github.zimbrel.qorvel.resources.series_next_play
import io.github.zimbrel.qorvel.tv.guide.SEPARATOR
import io.github.zimbrel.qorvel.tv.movies.title
import io.github.zimbrel.qorvel.tv.ui.inScreenMargin
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.HELP_SIZE
import io.github.zimbrel.qorvel.tv.ui.theme.CadranRadius
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import io.github.zimbrel.qorvel.tv.ui.toTheEdges
import io.github.zimbrel.qorvel.ui.movies.resumeLabel
import io.github.zimbrel.qorvel.ui.series.nameOf
import io.github.zimbrel.qorvel.ui.series.place
import org.jetbrains.compose.resources.stringResource

/** The one to propose after this one, nothing being known of where it was stopped; null after the last one of all. */
internal fun ChosenEpisode.next(): ChosenEpisode? = EpisodeOrder.after(episodes, episode.key)?.let { ChosenEpisode(series, it, startMs = null, episodes) }

/**
 * [over] has ended, and [next] is proposed: it never starts by itself. In the place of the player, whose engine is gone and its connection
 * with it: nothing is open while the viewer makes up their mind, however long that takes.
 *
 * @param resumeOf where the profile in use stopped [next], null when it did not: it plays from there.
 * @param onBack Back: to the page of the series.
 */
@Composable
internal fun NextEpisode(over: ChosenEpisode, next: ChosenEpisode, resumeOf: suspend (ChosenEpisode) -> MovieResume?, onBack: () -> Unit, onPlay: (ChosenEpisode) -> Unit) {
    BackHandler(onBack = onBack)
    val from by produceState<MovieResume?>(null, next) { value = resumeOf(next) ?: MovieResume(0, null, 0) }
    val own = remember { FocusRequester() }
    // The OK that is down as the episode ends is let go here: it is no answer.
    val pressed = remember { booleanArrayOf(false) }
    Box(Modifier.toTheEdges().fillMaxSize().background(Color.Black).inScreenMargin().testTag(NEXT_EPISODE_TAG)) {
        WithBoundedText {
            Column(Modifier.align(Alignment.BottomStart).padding(start = 60.dp, bottom = 40.dp).width(470.dp), Arrangement.spacedBy(2.dp)) {
                Text(remember(over) { over.series.title }, color = CadranColors.TextSecondary, style = cadranText(13.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(over.shownName(), color = CadranColors.Text, style = cadranTitle(22.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Column(
                Modifier.align(Alignment.BottomEnd).padding(end = 30.dp, bottom = 40.dp).width(370.dp)
                    .background(CadranColors.Surface, RoundedCornerShape(CadranRadius.Card))
                    .border(1.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(CadranRadius.Card))
                    .padding(20.dp),
                Arrangement.spacedBy(4.dp),
            ) {
                Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(Res.string.series_next), color = CadranColors.TextSecondary, style = cadranText(12.sp))
                    Text(next.shownName(), color = CadranColors.Text, style = cadranTitle(17.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(Res.string.series_next_over), Modifier.padding(top = 8.dp), color = CadranColors.TextSecondary, style = cadranText(13.sp))
                }
                from?.let { start ->
                    Button(
                        onClick = { onPlay(ChosenEpisode(next.series, next.episode, start.positionMs.takeIf { it > 0 }, next.episodes)) },
                        // The room it grows into.
                        Modifier.padding(start = 10.dp, top = 8.dp, bottom = 8.dp).focusRequester(own).onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) pressed[0] = true
                            !pressed[0]
                        },
                        colors = cadranButtonColors(),
                    ) { Text(if (start.positionMs > 0) resumeLabel(start) else stringResource(Res.string.series_next_play)) }
                    LaunchedEffect(own) { own.requestFocus() }
                }
                Text(stringResource(Res.string.series_next_help), color = CadranColors.TextSecondary, style = cadranText(HELP_SIZE), maxLines = 1)
            }
        }
    }
}

@Composable
private fun ChosenEpisode.shownName(): String = episode.place + SEPARATOR + nameOf(episode, series.name)

internal const val NEXT_EPISODE_TAG = "next-episode"
