package io.github.zimbrel.qorvel.tv.movies

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.resume.isLostTo
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.sources.MovieDetails
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.card_lists_help
import io.github.zimbrel.qorvel.resources.guide_sheet_help_scroll
import io.github.zimbrel.qorvel.resources.menu_help
import io.github.zimbrel.qorvel.resources.movies_card_help
import io.github.zimbrel.qorvel.resources.movies_from_start
import io.github.zimbrel.qorvel.resources.movies_play
import io.github.zimbrel.qorvel.resources.movies_summary_help
import io.github.zimbrel.qorvel.tv.device.inFront
import io.github.zimbrel.qorvel.tv.guide.SEPARATOR
import io.github.zimbrel.qorvel.tv.ui.helpWithArrows
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import io.github.zimbrel.qorvel.tv.ui.theme.helpText
import io.github.zimbrel.qorvel.ui.movies.otherDevice
import io.github.zimbrel.qorvel.ui.movies.resumeLabel
import kotlinx.coroutines.flow.collectLatest
import org.jetbrains.compose.resources.stringResource

/** Where the parts of a card are. */
private class CardPlaces(val posterStart: Dp, val posterTop: Dp, val poster: Dp, val textStart: Dp, val textEnd: Dp, val longName: Int)

/**
 * One movie on the whole screen: its poster, and what is to be done with it, play it from where it stopped or from its start.
 * What its provider tells of it comes under them, once it is known: nothing moves for it.
 *
 * Where another device stopped it, heard of only once it had gone on here from an older place, is one more button.
 *
 * @param lists what is done from here with the lists of the profile, null for nothing.
 * @param isNarrow a channel plays beside it, and it has not the whole width.
 */
@Composable
internal fun Card(movie: MovieEntry, source: MoviesSource, category: MovieCategory?, posters: PosterReads, level: RenderLevel, focus: FocusRequester, lists: OwnListGestures? = null, isNarrow: Boolean = false, onPlay: (MovieEntry, Long?) -> Unit) {
    val resumes by produceState<List<MovieResume>?>(null, movie) { source.resumes(movie).collect { value = listOfNotNull(it) } }
    val missed by remember(source, movie) { source.missed(movie) }.collectAsState(null)
    val details = detailsOf(movie, source)
    val summary = remember(movie) { SummaryReading() }
    val read = resumes
    val stopped = read?.firstOrNull()
    val late = missed?.takeIf { stopped != null && it.isLostTo(stopped) }
    // As the card opens, and where the button under the remote went; never for what another device tells meanwhile, the first button staying itself.
    var isOnFromStart by remember { mutableStateOf(false) }
    // Read before that button goes: with its focus gone, the remote may be put anywhere for an instant.
    val wasOnFromStart = remember(stopped == null) { Snapshot.withoutReadObservation { isOnFromStart } }
    var isOnLists by remember { mutableStateOf(false) }
    val ofProfile = lists?.takeIf { it.isOffered }
    LaunchedEffect(read != null) { if (read != null) focus.requestFocus() }
    LaunchedEffect(stopped == null) { if (stopped == null && wasOnFromStart && !summary.isRead) focus.requestFocus() }
    CardFrame(
        movie, category?.name, stopped?.share, posters, level,
        help = listOfNotNull(
            when {
                lists?.isMenuOpen == true -> helpWithArrows(Res.string.menu_help)
                summary.isRead -> helpWithArrows(Res.string.movies_summary_help)
                isOnLists -> stringResource(Res.string.card_lists_help)
                else -> helpWithArrows(Res.string.movies_card_help)
            },
            stringResource(Res.string.guide_sheet_help_scroll).takeIf { summary.isScrollable && lists?.isMenuOpen != true },
        ).joinToString(SEPARATOR),
        isNarrow,
    ) {
        if (read != null) Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 10.dp), Arrangement.spacedBy(12.dp)) {
            val isLast = { ofProfile == null }
            Column(Modifier.asWideAsSaid(stopped?.otherDevice != null || late != null), Arrangement.spacedBy(12.dp)) {
                // One button whatever it says: the remote stays on it as another device stops the movie.
                CardButton(
                    if (stopped != null) resumeLabel(stopped) else stringResource(Res.string.movies_play),
                    Modifier.fillMaxWidth().focusRequester(focus).testTag(if (stopped != null) MOVIES_RESUME_TAG else MOVIES_PLAY_TAG).then(if (stopped == null) Modifier.readsOn(summary, isLast) else Modifier)
                        .onFocusChanged { if (it.isFocused) isOnFromStart = false },
                ) { onPlay(movie, stopped?.positionMs) }
                if (late != null) CardButton(resumeLabel(late), Modifier.fillMaxWidth().testTag(MOVIES_MISSED_TAG)) { onPlay(movie, late.positionMs) }
                if (stopped != null) CardButton(
                    stringResource(Res.string.movies_from_start),
                    Modifier.fillMaxWidth().readsOn(summary, isLast).onFocusChanged { if (it.isFocused) isOnFromStart = true }.testTag(MOVIES_FROM_START_TAG),
                ) { onPlay(movie, 0) }
            }
            if (ofProfile != null) ListButtons(movie, ofProfile, summary) { isFocused ->
                isOnLists = isFocused
                if (isFocused) isOnFromStart = false
            }
        }
        // After the buttons, which it would push otherwise.
        if (read != null) details?.takeIf { it != MovieDetails.NONE }?.let { MovieFacts(it, summary, onLeave = { focus.requestFocus() }, Modifier.weight(1f, fill = false)) }
    }
}

/**
 * A title on the whole screen: its poster, with what was [watched] of it, then its name and a line of [facts], and [content] under them. [help]
 * tells of the keys at the bottom.
 */
@Composable
internal fun CardFrame(title: MovieEntry, facts: String?, watched: Float?, posters: PosterReads, level: RenderLevel, help: String, isNarrow: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val places = if (isNarrow) NARROW else WIDE
    Box(Modifier.fillMaxSize()) {
        Poster(title, posters, places.poster, watched, level, Modifier.padding(start = places.posterStart, top = places.posterTop), smaller = WALL_POSTER)
        Column(Modifier.fillMaxSize().padding(start = places.textStart, top = 84.dp, end = places.textEnd, bottom = 52.dp), Arrangement.spacedBy(12.dp)) {
            WithBoundedText {
                val name = remember(title) { title.title }
                val isLong = name.length > places.longName
                Text(
                    name, Modifier.testTag(MOVIES_CARD_TAG),
                    style = cadranTitle(if (isLong) 20.sp else 30.sp), maxLines = if (isLong) 4 else 3, overflow = TextOverflow.Ellipsis,
                )
                facts?.let { Text(it, color = CadranColors.TextSecondary, style = cadranText(16.sp), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            content()
        }
        WithBoundedText {
            Text(
                // On one line, under the window of a channel too: a second one would be over the summary.
                help, Modifier.align(Alignment.BottomStart).padding(start = places.textStart, bottom = 22.dp).wrapContentWidth(Alignment.Start, unbounded = true)
                    .widthIn(max = SCREEN_WIDTH - places.textStart - 32.dp).testTag(MOVIES_CARD_HELP_TAG),
                color = CadranColors.TextSecondary, style = helpText(), maxLines = 1, overflow = TextOverflow.Ellipsis,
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
internal fun CardButton(text: String, modifier: Modifier, onClick: () -> Unit) =
    CardButton(modifier, onClick) { Text(text, Modifier.weight(1f), textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis) }

@Composable
internal fun CardButton(modifier: Modifier, onClick: () -> Unit, content: @Composable RowScope.() -> Unit) =
    Button(onClick, modifier.height(44.dp), colors = cadranButtonColors(), scale = ButtonDefaults.scale(focusedScale = 1f)) { WithBoundedText { content() } }

internal val CARD_BUTTON = 264.dp
private val SCREEN_WIDTH = 960.dp

internal const val MOVIES_CARD_HELP_TAG = "movies-card-help"

/** [CardPlaces.longName] is in characters: a longer name is written smaller, to be whole. */
private val WIDE = CardPlaces(posterStart = 80.dp, posterTop = 70.dp, poster = 369.dp, textStart = 372.dp, textEnd = 60.dp, longName = 70)
private val NARROW = CardPlaces(posterStart = 32.dp, posterTop = 84.dp, poster = 240.dp, textStart = 216.dp, textEnd = 0.dp, longName = 45)
