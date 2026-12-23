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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.movies_card_help
import io.github.zimbrel.qorvel.resources.movies_from_start
import io.github.zimbrel.qorvel.resources.movies_play
import io.github.zimbrel.qorvel.resources.movies_resume
import io.github.zimbrel.qorvel.tv.ui.helpWithArrows
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * One movie: its poster, and what is to be done with it, play it from where it stopped or from its start. On the whole screen, or smaller
 * where [isBesideWindow], a channel being shown in the corner.
 */
@Composable
internal fun Card(movie: MovieEntry, source: MoviesSource, category: MovieCategory?, posters: PosterReads, level: RenderLevel, focus: FocusRequester, isBesideWindow: Boolean = false, onPlay: (MovieEntry, Long) -> Unit) {
    val resumes by produceState<List<MovieResume>?>(null, movie) { value = listOfNotNull(source.resumeOf(movie)) }
    val read = resumes
    LaunchedEffect(read) { if (read != null) focus.requestFocus() }
    val stopped = read?.firstOrNull()
    Box(Modifier.fillMaxSize()) {
        val textStart = if (isBesideWindow) 204.dp else 372.dp
        Poster(movie, posters, if (isBesideWindow) SMALL_CARD_POSTER else CARD_POSTER, stopped?.share, level, Modifier.padding(start = if (isBesideWindow) 32.dp else 80.dp, top = 70.dp), smaller = WALL_POSTER)
        Column(Modifier.fillMaxSize().padding(start = textStart, top = 84.dp, end = if (isBesideWindow) 0.dp else 60.dp, bottom = 52.dp), Arrangement.spacedBy(12.dp)) {
            WithBoundedText {
                val title = remember(movie) { movie.title }
                val isLong = title.length > LONG_NAME
                Text(
                    title, Modifier.testTag(MOVIES_CARD_TAG),
                    style = cadranTitle(if (isLong) 20.sp else 30.sp), maxLines = if (isLong) 6 else 3, overflow = TextOverflow.Ellipsis,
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
                    CardButton(Res.string.movies_from_start, modifier = Modifier.testTag(MOVIES_FROM_START_TAG)) { onPlay(movie, 0) }
                } else {
                    CardButton(Res.string.movies_play, modifier = Modifier.focusRequester(focus).testTag(MOVIES_PLAY_TAG)) { onPlay(movie, 0) }
                }
            }
        }
        WithBoundedText {
            Text(
                helpWithArrows(Res.string.movies_card_help), Modifier.align(Alignment.BottomStart).padding(start = textStart, end = 40.dp, bottom = 22.dp),
                color = CadranColors.TextSecondary, style = cadranText(11.sp),
            )
        }
    }
}

@Composable
private fun CardButton(text: StringResource, position: String = "", modifier: Modifier = Modifier, onClick: () -> Unit) =
    Button(onClick, modifier.width(264.dp).height(44.dp), colors = cadranButtonColors()) {
        WithBoundedText { Text(stringResource(text, position), Modifier.weight(1f), textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }

/** In characters: a longer name is written smaller, to be whole. */
private const val LONG_NAME = 70

private val CARD_POSTER = 369.dp

private val SMALL_CARD_POSTER = 222.dp
