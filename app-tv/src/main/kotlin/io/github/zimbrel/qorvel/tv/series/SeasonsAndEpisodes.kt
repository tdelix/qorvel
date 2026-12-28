package io.github.zimbrel.qorvel.tv.series

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.series.EpisodeOrder
import io.github.zimbrel.qorvel.core.sources.EpisodeEntry
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.series_season
import io.github.zimbrel.qorvel.resources.series_specials
import io.github.zimbrel.qorvel.tv.guide.MoreSign
import io.github.zimbrel.qorvel.tv.movies.PosterReads
import io.github.zimbrel.qorvel.tv.movies.leftBySidesAlone
import io.github.zimbrel.qorvel.tv.movies.requestOn
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import io.github.zimbrel.qorvel.ui.series.EpisodeMarks
import io.github.zimbrel.qorvel.ui.series.seasonsOf
import org.jetbrains.compose.resources.stringResource

/** Where the remote is in the page of a series; it comes on the episode [start], the first one when that one is not there. */
@Stable
internal class SeriesPlace(val start: String?) {
    /** On an episode, and not on a season. */
    var isAmongEpisodes by mutableStateOf(true)

    /** The key of the episode it is on, or was on last. */
    var episode by mutableStateOf(start)
}

/**
 * The seasons, and beside them the episodes of one. The arrow to the start goes from the episodes to their season, then out; at once from
 * those of a series of one season, which is not listed.
 *
 * @param onPlay an episode, from its start when the viewer asks for that.
 */
@Composable
internal fun SeasonsAndEpisodes(
    series: MovieEntry, episodes: List<EpisodeEntry>, marks: EpisodeMarks, images: PosterReads, level: RenderLevel, place: SeriesPlace,
    onPlay: (episode: EpisodeEntry, isFromStart: Boolean) -> Unit,
) {
    val seasons = remember(episodes) { episodes.groupBy { it.season } }
    val numbers = remember(episodes) { seasonsOf(episodes) }
    var chosen by remember { mutableIntStateOf(episodes.firstOrNull { it.key == place.start }?.season ?: numbers.first()) }
    // The list may be another one since: a season may have left it.
    val season = if (chosen in seasons) chosen else numbers.first()
    val shown = seasons.getValue(season)
    val entryAt = shown.indexOfFirst { it.key == place.episode }.coerceAtLeast(0)
    val entry = shown[entryAt].key
    val inSeasons = remember { FocusRequester() }
    val inEpisodes = remember { FocusRequester() }
    val seasonLines = rememberLazyListState((numbers.indexOf(season) - LINES_ABOVE).coerceAtLeast(0))
    val episodeLines = remember(season) { LazyListState((entryAt - LINES_ABOVE).coerceAtLeast(0)) }
    LaunchedEffect(Unit) { inEpisodes.requestOn(episodeLines, entryAt) }
    val hasSeasons = numbers.size > 1
    // One that left the list under the remote takes it away: it comes on the first one. So do the seasons, when a single one is left.
    val isGone = shown.none { it.key == place.episode }
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val towardsStart = if (isLtr) Key.DirectionLeft else Key.DirectionRight
    val further = if (isLtr) Key.DirectionRight else Key.DirectionLeft
    // Read now: as its line goes, the remote may be put on a season.
    val wasAmongEpisodes = place.isAmongEpisodes
    LaunchedEffect(isGone, hasSeasons) {
        if (hasSeasons && (!isGone || !wasAmongEpisodes) || !hasSeasons && !isGone && wasAmongEpisodes) return@LaunchedEffect
        // Those laid out are still the ones before. As the line it was on goes, the remote is put on any of them: the episode it was on, if it is still there, is named again.
        withFrameNanos {}
        if (!isGone) {
            place.episode = entry
            withFrameNanos {}
        }
        inEpisodes.requestOn(episodeLines, entryAt)
    }
    Row(Modifier.fillMaxSize().padding(top = 12.dp), Arrangement.spacedBy(14.dp)) {
        if (hasSeasons) LazyColumn(
            Modifier.width(166.dp).fillMaxHeight().testTag(SERIES_SEASONS_TAG).leftBySidesAlone().onPreviewKeyEvent { event ->
                if (event.key != further) return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) inEpisodes.requestFocus()
                true
            },
            seasonLines, PaddingValues(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            itemsIndexed(numbers, key = { _, number -> number }) { _, number ->
                SeasonLine(
                    number, count = seasons.getValue(number).size, isSelected = number == season, level,
                    Modifier.then(if (number == season) Modifier.focusRequester(inSeasons) else Modifier).onFocusChanged {
                        if (!it.isFocused) return@onFocusChanged
                        place.isAmongEpisodes = false
                        chosen = number
                    },
                ) { inEpisodes.requestFocus() }
            }
        }
        Box(Modifier.weight(1f).fillMaxHeight()) {
            LazyColumn(
                Modifier.fillMaxSize().testTag(SERIES_EPISODES_TAG).leftBySidesAlone().onPreviewKeyEvent { event ->
                    if (event.key != towardsStart || !hasSeasons) return@onPreviewKeyEvent event.key == further
                    // Held, it stops at the season: the rest of the press is not that of the next screen.
                    if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) inSeasons.requestFocus()
                    event.type == KeyEventType.KeyDown
                },
                episodeLines, PaddingValues(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                itemsIndexed(shown, key = { _, episode -> episode.key }) { index, episode ->
                    EpisodeLine(
                        episode, series, marks, images, level,
                        Modifier.then(if (index == entryAt) Modifier.focusRequester(inEpisodes) else Modifier).onFocusChanged {
                            if (!it.isFocused) return@onFocusChanged
                            place.isAmongEpisodes = true
                            place.episode = episode.key
                        },
                        onHeld = if (episode.key in marks.resumes) ({ onPlay(episode, true) }) else null,
                        isInSight = { episodeLines.layoutInfo.visibleItemsInfo.any { it.index == index } },
                    ) { onPlay(episode, false) }
                }
            }
            if (episodeLines.canScrollBackward) MoreSign(isUp = true, Modifier.align(Alignment.TopCenter).offset(y = (-12).dp), behind = Color.Transparent)
            if (episodeLines.canScrollForward) MoreSign(isUp = false, Modifier.align(Alignment.BottomCenter).offset(y = 12.dp), behind = Color.Transparent)
        }
    }
}

/** A season and how many episodes it has. Its name is whole wherever the remote is: no line moves as it goes from one to the next. */
@Composable
private fun SeasonLine(number: Int, count: Int, isSelected: Boolean, level: RenderLevel, modifier: Modifier, onClick: () -> Unit) =
    SeriesLine(level, isSelected, onClick, modifier.semantics { selected = isSelected }) { isFocused ->
        val color = if (isSelected && !isFocused) MaterialTheme.colorScheme.primary else LocalContentColor.current
        Row(Modifier.fillMaxWidth().heightIn(min = 27.dp).padding(horizontal = 10.dp, vertical = 4.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Text(
                if (number == EpisodeOrder.SPECIALS) stringResource(Res.string.series_specials) else stringResource(Res.string.series_season, number),
                Modifier.weight(1f), color = color, style = cadranTitle(12.5.sp), maxLines = 3, overflow = TextOverflow.Ellipsis,
            )
            Text("$count", color = if (isFocused) color else CadranColors.TextSecondary, style = cadranText(11.5.sp), maxLines = 1)
        }
    }

/** Those kept in sight above the line the remote comes on. */
private const val LINES_ABOVE = 2

internal const val SERIES_SEASONS_TAG = "series-seasons"
internal const val SERIES_EPISODES_TAG = "series-episodes"
