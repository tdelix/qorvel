package io.github.zimbrel.qorvel.tv.movies

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.sources.MovieDetails
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.guide_sheet_help_scroll
import io.github.zimbrel.qorvel.resources.movies_card_help
import io.github.zimbrel.qorvel.resources.movies_from_start
import io.github.zimbrel.qorvel.resources.movies_play
import io.github.zimbrel.qorvel.resources.movies_resume
import io.github.zimbrel.qorvel.resources.movies_summary_help
import io.github.zimbrel.qorvel.tv.device.inFront
import io.github.zimbrel.qorvel.tv.guide.SEPARATOR
import io.github.zimbrel.qorvel.tv.ui.helpWithArrows
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import kotlinx.coroutines.flow.collectLatest
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** Where the parts of a card are. */
private class CardPlaces(val posterStart: Dp, val posterTop: Dp, val poster: Dp, val textStart: Dp, val textEnd: Dp, val longName: Int)

/**
 * One movie on the whole screen: its poster, and what is to be done with it, play it from where it stopped or from its start.
 * What its provider tells of it comes under them, once it is known: nothing moves for it.
 *
 * @param isNarrow a channel plays beside it, and it has not the whole width.
 */
@Composable
internal fun Card(movie: MovieEntry, source: MoviesSource, category: MovieCategory?, posters: PosterReads, level: RenderLevel, focus: FocusRequester, isNarrow: Boolean = false, onPlay: (MovieEntry, Long) -> Unit) {
    val resumes by produceState<List<MovieResume>?>(null, movie) { value = listOfNotNull(source.resumeOf(movie)) }
    val details = detailsOf(movie, source)
    val summary = remember(movie) { SummaryReading() }
    val read = resumes
    LaunchedEffect(read) { if (read != null) focus.requestFocus() }
    val stopped = read?.firstOrNull()
    val places = if (isNarrow) NARROW else WIDE
    Box(Modifier.fillMaxSize()) {
        Poster(movie, posters, places.poster, stopped?.share, level, Modifier.padding(start = places.posterStart, top = places.posterTop), smaller = WALL_POSTER)
        Column(Modifier.fillMaxSize().padding(start = places.textStart, top = 84.dp, end = places.textEnd, bottom = 52.dp), Arrangement.spacedBy(12.dp)) {
            WithBoundedText {
                val title = remember(movie) { movie.title }
                val isLong = title.length > places.longName
                Text(
                    title, Modifier.testTag(MOVIES_CARD_TAG),
                    style = cadranTitle(if (isLong) 20.sp else 30.sp), maxLines = if (isLong) 4 else 3, overflow = TextOverflow.Ellipsis,
                )
                category?.let { Text(it.name, color = CadranColors.TextSecondary, style = cadranText(16.sp), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            stopped?.share?.let { share ->
                val accent = MaterialTheme.colorScheme.primary
                Spacer(Modifier.padding(top = 8.dp).size(300.dp, 5.dp).drawBehind { drawShare(share, accent, isRound = true) })
            }
            // The room the focused button grows into: the scroll would cut it.
            if (read != null) Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 10.dp, horizontal = 12.dp), Arrangement.spacedBy(12.dp)) {
                if (stopped != null) {
                    CardButton(Res.string.movies_resume, shownPosition(stopped.positionMs), Modifier.focusRequester(focus).testTag(MOVIES_RESUME_TAG)) { onPlay(movie, stopped.positionMs) }
                    CardButton(Res.string.movies_from_start, modifier = Modifier.readsOn(summary).testTag(MOVIES_FROM_START_TAG)) { onPlay(movie, 0) }
                } else {
                    CardButton(Res.string.movies_play, modifier = Modifier.readsOn(summary).focusRequester(focus).testTag(MOVIES_PLAY_TAG)) { onPlay(movie, 0) }
                }
            }
            // After the buttons, which it would push otherwise.
            if (read != null) details?.takeIf { it != MovieDetails.NONE }?.let { MovieFacts(it, summary, onLeave = { focus.requestFocus() }, Modifier.weight(1f, fill = false)) }
        }
        WithBoundedText {
            Text(
                listOfNotNull(
                    helpWithArrows(if (summary.isRead) Res.string.movies_summary_help else Res.string.movies_card_help),
                    stringResource(Res.string.guide_sheet_help_scroll).takeIf { summary.isScrollable },
                ).joinToString(SEPARATOR),
                // On one line, under the window of a channel too: a second one would be over the summary.
                Modifier.align(Alignment.BottomStart).padding(start = places.textStart, bottom = 22.dp).wrapContentWidth(Alignment.Start, unbounded = true)
                    .widthIn(max = SCREEN_WIDTH - places.textStart - 40.dp).testTag(MOVIES_CARD_HELP_TAG),
                color = CadranColors.TextSecondary, style = cadranText(11.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** What is told of [movie], null until it is known: asked for in front alone, and once more as the app comes back there without it. */
@Composable
private fun detailsOf(movie: MovieEntry, source: MoviesSource): MovieDetails? {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState<MovieDetails?>(null, movie, source, lifecycle) {
        value = null
        lifecycle.inFront().collectLatest { isInFront -> if (isInFront && value == null) value = source.detailsOf(movie) }
    }.value
}

@Composable
private fun CardButton(text: StringResource, position: String = "", modifier: Modifier = Modifier, onClick: () -> Unit) =
    Button(onClick, modifier.width(264.dp).height(44.dp), colors = cadranButtonColors()) {
        WithBoundedText { Text(stringResource(text, position), Modifier.weight(1f), textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }

private val SCREEN_WIDTH = 960.dp

internal const val MOVIES_CARD_HELP_TAG = "movies-card-help"

/** [CardPlaces.longName] is in characters: a longer name is written smaller, to be whole. */
private val WIDE = CardPlaces(posterStart = 80.dp, posterTop = 70.dp, poster = 369.dp, textStart = 372.dp, textEnd = 60.dp, longName = 70)
private val NARROW = CardPlaces(posterStart = 32.dp, posterTop = 84.dp, poster = 240.dp, textStart = 216.dp, textEnd = 0.dp, longName = 45)
