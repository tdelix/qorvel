package io.github.zimbrel.qorvel.tv.series

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.classify.EpisodeTitles
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.series.SeriesEpisodes
import io.github.zimbrel.qorvel.core.sources.EpisodeEntry
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.movies_retry
import io.github.zimbrel.qorvel.resources.series_card_back_help
import io.github.zimbrel.qorvel.resources.series_card_help
import io.github.zimbrel.qorvel.resources.series_card_retry_help
import io.github.zimbrel.qorvel.resources.series_card_seasons_help
import io.github.zimbrel.qorvel.resources.series_episode
import io.github.zimbrel.qorvel.resources.series_episode_stopped_at
import io.github.zimbrel.qorvel.resources.series_episode_unnamed
import io.github.zimbrel.qorvel.resources.series_episodes_failed
import io.github.zimbrel.qorvel.resources.series_episodes_loading
import io.github.zimbrel.qorvel.resources.series_episodes_none
import io.github.zimbrel.qorvel.resources.series_episodes_stale
import io.github.zimbrel.qorvel.resources.series_episodes_wait
import io.github.zimbrel.qorvel.resources.series_season
import io.github.zimbrel.qorvel.resources.series_specials
import io.github.zimbrel.qorvel.tv.device.inFront
import io.github.zimbrel.qorvel.tv.movies.MovieCategory
import io.github.zimbrel.qorvel.tv.movies.Poster
import io.github.zimbrel.qorvel.tv.movies.PosterReads
import io.github.zimbrel.qorvel.tv.movies.WALL_POSTER
import io.github.zimbrel.qorvel.tv.movies.hasLasted
import io.github.zimbrel.qorvel.tv.movies.leftBySidesAlone
import io.github.zimbrel.qorvel.tv.movies.requestOn
import io.github.zimbrel.qorvel.tv.movies.shownPosition
import io.github.zimbrel.qorvel.tv.movies.title
import io.github.zimbrel.qorvel.tv.ui.ScreenLine
import io.github.zimbrel.qorvel.tv.ui.helpWithArrows
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import kotlinx.coroutines.flow.collectLatest
import org.jetbrains.compose.resources.stringResource

/**
 * One series on the whole screen: its poster, its seasons, and the episodes of the one the remote is on or was on last. The remote comes on
 * the episode [left] just now, else on the one watched last, else on the first one. OK plays an episode from where it stopped.
 *
 * Its episodes are asked for as it opens. When they cannot be had it says so, and only the viewer asks again, once for a while.
 */
@Composable
internal fun SeriesCard(series: MovieEntry, source: SeriesTitles, category: MovieCategory?, posters: PosterReads, level: RenderLevel, left: String?, onPlay: (ChosenEpisode) -> Unit) = key(series.key) {
    var attempt by remember { mutableIntStateOf(0) }
    val known = episodesOf(series, source, attempt)
    val resumes by remember(source) { source.resumes(series) }.collectAsState(null)
    // In a box: to be read, and to be none, are not the same.
    val from by produceState<From?>(null, source) { value = From(left ?: source.last(series)) }
    val episodes = known?.episodes.orEmpty()
    val start = from
    // Not read yet, it is not known where an episode stopped: none is to be played from its start for that.
    val stops = resumes
    var isAmongEpisodes by remember { mutableStateOf(true) }
    Box(Modifier.fillMaxSize().testTag(SERIES_CARD_TAG)) {
        Poster(series, posters, CARD_POSTER, share = null, level, Modifier.padding(start = 32.dp, top = 40.dp), smaller = WALL_POSTER)
        Column(Modifier.fillMaxSize().padding(start = 218.dp, top = 36.dp, end = 32.dp, bottom = 42.dp)) {
            WithBoundedText {
                Text(remember(series) { series.title }, Modifier.testTag(SERIES_TITLE_TAG), style = cadranTitle(24.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                category?.let { Text(it.name, color = CadranColors.TextSecondary, style = cadranText(14.sp), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                if (known?.hasFailed == true && episodes.isNotEmpty()) Text(
                    stringResource(Res.string.series_episodes_stale), Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag(SERIES_STALE_TAG),
                    color = CadranColors.TextSecondary, style = cadranText(12.sp), maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            when {
                episodes.isNotEmpty() && start != null && stops != null -> Seasons(series, episodes, start.episode, stops, level, isAmongEpisodes, onAmongEpisodes = { isAmongEpisodes = it }) { onPlay(ChosenEpisode(series, it, stops[it.key]?.positionMs ?: 0)) }
                known == null || known.isReading || episodes.isNotEmpty() -> Sentence(if (hasLasted()) stringResource(Res.string.series_episodes_loading) else "", SERIES_LOADING_TAG)
                known.mustWait -> Sentence(stringResource(Res.string.series_episodes_wait), SERIES_WAIT_TAG)
                known.canRetry() -> Sentence(stringResource(Res.string.series_episodes_failed), SERIES_FAILED_TAG, onRetry = { attempt++ })
                else -> Sentence(stringResource(Res.string.series_episodes_none), SERIES_NONE_TAG)
            }
        }
        WithBoundedText {
            Text(
                // OK is told of only where it does something.
                helpWithArrows(when {
                    episodes.isNotEmpty() && start != null && stops != null -> if (isAmongEpisodes) Res.string.series_card_help else Res.string.series_card_seasons_help
                    known?.canRetry() == true -> Res.string.series_card_retry_help
                    else -> Res.string.series_card_back_help
                }), Modifier.align(Alignment.BottomStart).padding(start = 218.dp, end = 32.dp, bottom = 18.dp),
                color = CadranColors.TextSecondary, style = cadranText(11.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Whether a key of the viewer asks again: a list that is there, though not the latest, has no button for it. */
private fun SeriesEpisodes.Known.canRetry() = hasFailed && !mustWait && !isReading && episodes.isNullOrEmpty()

/** The [episode] the remote comes on, null for the first one. */
private class From(val episode: String?)

/** What is known of the episodes of [series]: nothing is asked for behind another app, nor again after a failure but at the next [attempt], which insists once: not again as the app comes back in front. */
@Composable
private fun episodesOf(series: MovieEntry, source: SeriesTitles, attempt: Int): SeriesEpisodes.Known? {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val told = remember { intArrayOf(0) }
    return produceState<SeriesEpisodes.Known?>(null, source, lifecycle, attempt) {
        value = null
        lifecycle.inFront().collectLatest { isInFront ->
            if (!isInFront || value?.isReading == false) return@collectLatest
            val isAskedAgain = attempt > told[0]
            told[0] = attempt
            source.episodes(series, isAskedAgain).collect { value = it }
        }
    }.value
}

/** The seasons, and beside them the episodes of one. The arrow to the start goes from the episodes to their season, then out. */
@Composable
private fun Seasons(
    series: MovieEntry, episodes: List<EpisodeEntry>, start: String?, resumes: Map<String, MovieResume>, level: RenderLevel,
    isAmongEpisodes: Boolean, onAmongEpisodes: (Boolean) -> Unit, onPlay: (EpisodeEntry) -> Unit,
) {
    val seasons = remember(episodes) { episodes.groupBy { it.season } }
    val numbers = remember(seasons) { seasons.keys.sortedBy { if (it == SPECIALS) Int.MAX_VALUE else it } }
    var chosen by remember { mutableIntStateOf(episodes.firstOrNull { it.key == start }?.season ?: numbers.first()) }
    // The list may be another one since: a season may have left it.
    val season = if (chosen in seasons) chosen else numbers.first()
    val shown = seasons.getValue(season)
    var entry by remember { mutableStateOf(start) }
    val entryAt = shown.indexOfFirst { it.key == entry }.coerceAtLeast(0)
    val inSeasons = remember { FocusRequester() }
    val inEpisodes = remember { FocusRequester() }
    val seasonLines = rememberLazyListState((numbers.indexOf(season) - LINES_ABOVE).coerceAtLeast(0))
    val episodeLines = remember(season) { LazyListState((entryAt - LINES_ABOVE).coerceAtLeast(0)) }
    LaunchedEffect(Unit) { inEpisodes.requestOn(episodeLines, entryAt) }
    // One that left the list under the remote takes it away: it comes on the first one.
    val isGone = shown.none { it.key == entry }
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val towardsStart = if (isLtr) Key.DirectionLeft else Key.DirectionRight
    val further = if (isLtr) Key.DirectionRight else Key.DirectionLeft
    // Read now: as its line goes, the remote may be put on a season.
    val wasAmongEpisodes = isAmongEpisodes
    LaunchedEffect(isGone) {
        if (!isGone || !wasAmongEpisodes) return@LaunchedEffect
        // Those laid out are still the ones before.
        withFrameNanos {}
        inEpisodes.requestOn(episodeLines, 0)
    }
    Row(Modifier.fillMaxSize().padding(top = 12.dp), Arrangement.spacedBy(18.dp)) {
        LazyColumn(
            Modifier.width(190.dp).fillMaxHeight().testTag(SERIES_SEASONS_TAG).leftBySidesAlone().onPreviewKeyEvent { event ->
                if (event.key != further) return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) inEpisodes.requestFocus()
                true
            },
            seasonLines, PaddingValues(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            itemsIndexed(numbers, key = { _, number -> number }) { _, number ->
                ScreenLine(
                    level, isSelected = number == season, onClick = { inEpisodes.requestFocus() },
                    Modifier.then(if (number == season) Modifier.focusRequester(inSeasons) else Modifier).onFocusChanged {
                        if (!it.isFocused) return@onFocusChanged
                        onAmongEpisodes(false)
                        chosen = number
                    },
                    if (number == SPECIALS) stringResource(Res.string.series_specials) else stringResource(Res.string.series_season, number),
                )
            }
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxHeight().testTag(SERIES_EPISODES_TAG).leftBySidesAlone().onPreviewKeyEvent { event ->
                if (event.key != towardsStart) return@onPreviewKeyEvent event.key == further
                // Held, it stops at the season: the rest of the press is not that of the next screen.
                if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) inSeasons.requestFocus()
                event.type == KeyEventType.KeyDown
            },
            episodeLines, PaddingValues(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            itemsIndexed(shown, key = { _, episode -> episode.key }) { index, episode ->
                ScreenLine(
                    level, isSelected = false, onClick = { onPlay(episode) },
                    Modifier.then(if (index == entryAt) Modifier.focusRequester(inEpisodes) else Modifier).onFocusChanged {
                        if (!it.isFocused) return@onFocusChanged
                        onAmongEpisodes(true)
                        entry = episode.key
                    },
                    nameOf(episode, series),
                    about = resumes[episode.key]?.let { stringResource(Res.string.series_episode_stopped_at, shownPosition(it.positionMs)) },
                    value = episode.durationMs?.let(::shownPosition),
                )
            }
        }
    }
}

/** Its number and its title, or what there is of them. */
@Composable
private fun nameOf(episode: EpisodeEntry, series: MovieEntry): String {
    val title = remember(episode) { EpisodeTitles.shown(episode.title, series.name) }
    val number = episode.number
    return when {
        title.isEmpty() -> if (number == null) stringResource(Res.string.series_episode_unnamed) else stringResource(Res.string.series_episode, number)
        number == null -> title
        else -> "$number. $title"
    }
}

/** In the place of the episodes, with the remote on it: the arrow to the start and Back lead to the series from there too. */
@Composable
private fun Sentence(text: String, tag: String, onRetry: (() -> Unit)? = null) {
    val own = remember(tag) { FocusRequester() }
    LaunchedEffect(own) { own.requestFocus() }
    Column(Modifier.padding(top = 32.dp).then(if (onRetry == null) Modifier.focusRequester(own).focusable() else Modifier).testTag(tag), Arrangement.spacedBy(18.dp)) {
        WithBoundedText { Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = CadranColors.TextSecondary, style = cadranText(16.sp)) }
        // The room it grows into.
        if (onRetry != null) Button(onRetry, Modifier.padding(start = 8.dp).focusRequester(own), colors = cadranButtonColors()) { WithBoundedText { Text(stringResource(Res.string.movies_retry)) } }
    }
}

/** The season of the episodes out of any season. */
private const val SPECIALS = 0

/** Those kept in sight above the line the remote comes on. */
private const val LINES_ABOVE = 2

private val CARD_POSTER = 246.dp

internal const val SERIES_CARD_TAG = "series-card"
internal const val SERIES_TITLE_TAG = "series-title"
internal const val SERIES_SEASONS_TAG = "series-seasons"
internal const val SERIES_EPISODES_TAG = "series-episodes"
internal const val SERIES_LOADING_TAG = "series-episodes-loading"
internal const val SERIES_FAILED_TAG = "series-episodes-failed"
internal const val SERIES_WAIT_TAG = "series-episodes-wait"
internal const val SERIES_NONE_TAG = "series-episodes-none"
internal const val SERIES_STALE_TAG = "series-episodes-stale"
