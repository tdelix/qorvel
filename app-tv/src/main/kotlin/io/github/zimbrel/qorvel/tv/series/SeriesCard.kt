package io.github.zimbrel.qorvel.tv.series

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.series.EpisodeOrder
import io.github.zimbrel.qorvel.core.series.SeriesEpisodes
import io.github.zimbrel.qorvel.core.sources.EpisodeEntry
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.movies_begun
import io.github.zimbrel.qorvel.resources.movies_retry
import io.github.zimbrel.qorvel.resources.series_card_back_help
import io.github.zimbrel.qorvel.resources.series_card_from_start_help
import io.github.zimbrel.qorvel.resources.series_card_play_help
import io.github.zimbrel.qorvel.resources.series_card_retry_help
import io.github.zimbrel.qorvel.resources.series_card_seasons_help
import io.github.zimbrel.qorvel.resources.series_card_to_seasons_help
import io.github.zimbrel.qorvel.resources.series_episodes_count
import io.github.zimbrel.qorvel.resources.series_episodes_failed
import io.github.zimbrel.qorvel.resources.series_episodes_loading
import io.github.zimbrel.qorvel.resources.series_episodes_none
import io.github.zimbrel.qorvel.resources.series_episodes_stale
import io.github.zimbrel.qorvel.resources.series_episodes_wait
import io.github.zimbrel.qorvel.resources.series_over
import io.github.zimbrel.qorvel.resources.series_seasons_count
import io.github.zimbrel.qorvel.resources.series_to_start
import io.github.zimbrel.qorvel.resources.series_to_watch
import io.github.zimbrel.qorvel.tv.device.inFront
import io.github.zimbrel.qorvel.tv.guide.SEPARATOR
import io.github.zimbrel.qorvel.tv.movies.MovieCategory
import io.github.zimbrel.qorvel.tv.movies.MoviePosters
import io.github.zimbrel.qorvel.tv.movies.Poster
import io.github.zimbrel.qorvel.tv.movies.PosterReads
import io.github.zimbrel.qorvel.tv.movies.SeenPosters
import io.github.zimbrel.qorvel.tv.movies.WALL_POSTER
import io.github.zimbrel.qorvel.tv.movies.WIDTH_SHARE
import io.github.zimbrel.qorvel.tv.movies.hasLasted
import io.github.zimbrel.qorvel.tv.movies.share
import io.github.zimbrel.qorvel.tv.movies.title
import io.github.zimbrel.qorvel.tv.ui.helpWithArrows
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import kotlinx.coroutines.flow.collectLatest
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * One series on the whole screen: its poster with the episode to watch under it, its seasons, and the episodes of the one the remote is on
 * or was on last. The remote comes on the one it [left] just now, else on the episode to watch: the one watched last, or the one that follows
 * it once it is seen, as [EpisodeOrder.toWatch] says. OK plays an episode from where it stopped, a long OK from its start.
 *
 * Its episodes are asked for as it opens. When they cannot be had it says so, and only the viewer asks again, once for a while.
 */
@Composable
internal fun SeriesCard(series: MovieEntry, source: SeriesTitles, category: MovieCategory?, posters: PosterReads, level: RenderLevel, left: String?, onPlay: (ChosenEpisode) -> Unit) = key(series.key) {
    var attempt by remember { mutableIntStateOf(0) }
    val known = episodesOf(series, source, attempt)
    val resumes by remember(source) { source.resumes(series) }.collectAsState(null)
    val everSeen by remember(source) { source.seen(series) }.collectAsState(null)
    // In a box: to be read, and to be none, are not the same. Read again with the rest: what is kept of the episode that was left may come after it.
    val last by produceState<Last?>(null, source, resumes, everSeen) { value = Last(source.last(series)) }
    val episodes = known?.episodes.orEmpty()
    // Not read yet, it is not known where an episode stopped: none is to be played from its start for that.
    val watched = watchedOf(last, resumes, everSeen)
    val place = if (episodes.isEmpty() || watched == null) null else remember { SeriesPlace(left?.takeIf { key -> episodes.any { it.key == key } } ?: watched.next(episodes)?.key) }
    val images = remember(posters, source) {
        PosterReads(posters.loader, MoviePosters(source.posters.loader) { source.imageOf(series, it.key) }.apply { retryAfter = source.posters.retryAfter }, SeenPosters(), posters.rest)
    }
    Box(Modifier.fillMaxSize().testTag(SERIES_CARD_TAG)) {
        Column(Modifier.padding(start = 36.dp, top = 48.dp).width(CARD_POSTER * WIDTH_SHARE), Arrangement.spacedBy(15.dp)) {
            Poster(series, posters, CARD_POSTER, share = null, level, smaller = WALL_POSTER)
            if (place != null && watched != null) ToWatch(series, episodes, watched)
        }
        Column(Modifier.fillMaxSize().padding(start = TEXTS_START, top = 40.dp, end = 40.dp, bottom = 42.dp)) {
            WithBoundedText {
                Text(remember(series) { series.title }, Modifier.testTag(SERIES_TITLE_TAG), style = cadranTitle(24.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(factsOf(episodes, category), color = CadranColors.TextSecondary, style = cadranText(12.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (known?.hasFailed == true && episodes.isNotEmpty()) Text(
                    stringResource(Res.string.series_episodes_stale), Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag(SERIES_STALE_TAG),
                    color = CadranColors.TextSecondary, style = cadranText(12.sp), maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            when {
                place != null && watched != null -> SeasonsAndEpisodes(series, episodes, watched.marks, images, level, place) { episode, isFromStart ->
                    onPlay(ChosenEpisode(series, episode, if (isFromStart) 0 else watched.marks.resumes[episode.key]?.positionMs ?: 0, episodes))
                }
                known == null || known.isReading || episodes.isNotEmpty() -> Sentence(if (hasLasted()) stringResource(Res.string.series_episodes_loading) else "", SERIES_LOADING_TAG)
                known.mustWait -> Sentence(stringResource(Res.string.series_episodes_wait), SERIES_WAIT_TAG)
                known.canRetry() -> Sentence(stringResource(Res.string.series_episodes_failed), SERIES_FAILED_TAG, onRetry = { attempt++ })
                else -> Sentence(stringResource(Res.string.series_episodes_none), SERIES_NONE_TAG)
            }
        }
        WithBoundedText {
            Text(
                // OK is told of only where it does something.
                when {
                    place != null && watched != null ->
                        if (place.isAmongEpisodes) episodesHelp(isBegun = place.episode in watched.marks.resumes, hasSeasons = remember(episodes) { episodes.distinctBy { it.season }.size > 1 })
                        else helpWithArrows(Res.string.series_card_seasons_help)
                    known?.canRetry() == true -> stringResource(Res.string.series_card_retry_help)
                    else -> stringResource(Res.string.series_card_back_help)
                }, Modifier.align(Alignment.BottomStart).padding(start = TEXTS_START, end = 32.dp, bottom = 14.dp),
                color = CadranColors.TextSecondary, style = cadranText(11.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** On an episode: a long OK is told of where it does not do as OK, the seasons where there are several. */
@Composable
private fun episodesHelp(isBegun: Boolean, hasSeasons: Boolean): String = listOfNotNull(
    stringResource(Res.string.series_card_play_help),
    if (isBegun) stringResource(Res.string.series_card_from_start_help) else null,
    if (hasSeasons) helpWithArrows(Res.string.series_card_to_seasons_help) else null,
    stringResource(Res.string.series_card_back_help),
).joinToString(SEPARATOR)

/** How many seasons and episodes it has, once they are known, and its category; the specials are of no season. */
@Composable
private fun factsOf(episodes: List<EpisodeEntry>, category: MovieCategory?): String {
    val seasons = remember(episodes) { episodes.distinctBy { it.season }.count { it.season != EpisodeOrder.SPECIALS } }
    return listOfNotNull(
        if (seasons > 0) pluralStringResource(Res.plurals.series_seasons_count, seasons, seasons) else null,
        if (episodes.isNotEmpty()) pluralStringResource(Res.plurals.series_episodes_count, episodes.size, episodes.size) else null,
        category?.name,
    ).joinToString(SEPARATOR)
}

/** Under the poster, the episode to go on with and why; that there is none after the last one of all was seen. */
@Composable
private fun ToWatch(series: MovieEntry, episodes: List<EpisodeEntry>, watched: Watched) {
    val next = remember(episodes, watched) { watched.next(episodes) } ?: return
    val resume = watched.marks.resumes[next.key]
    val accent = MaterialTheme.colorScheme.primary
    WithBoundedText {
        // A special that was seen is not where the series is.
        val hasLast = episodes.any { it.key == watched.last && (it.season != EpisodeOrder.SPECIALS || it.key !in watched.marks.seen) }
        // Seen, and still the one to go on with: nothing follows it.
        if (next.key in watched.marks.seen && (next.key == watched.last || !hasLast)) {
            if (next.season != EpisodeOrder.SPECIALS) Text(stringResource(Res.string.series_over), Modifier.testTag(SERIES_TO_WATCH_TAG), color = accent, style = cadranTitle(13.sp))
            return@WithBoundedText
        }
        Column(Modifier.testTag(SERIES_TO_WATCH_TAG).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(2.dp)) {
            val why = if (resume != null) Res.string.movies_begun else if (hasLast || episodes.any { it.season != EpisodeOrder.SPECIALS && it.key in watched.marks.seen }) Res.string.series_to_watch else Res.string.series_to_start
            Text(stringResource(why), color = CadranColors.TextSecondary, style = cadranText(11.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(next.place + SEPARATOR + nameOf(next, series), color = accent, style = cadranTitle(13.sp), maxLines = 3, overflow = TextOverflow.Ellipsis)
            resume?.share?.let { ShareLine(it, Modifier.padding(top = 5.dp).fillMaxWidth(), accent) }
        }
    }
}

/** What the profile in use did with a series: the key of the episode it watched [last], null for none, and its [marks]. */
private class Watched(val last: String?, val marks: EpisodeMarks) {
    /** The one of [episodes] to go on with. */
    fun next(episodes: List<EpisodeEntry>): EpisodeEntry? = EpisodeOrder.toWatch(episodes, last, marks.seen, marks.resumes)
}

private class Last(val key: String?)

/** Null until all of it is read. */
@Composable
private fun watchedOf(last: Last?, resumes: Map<String, MovieResume>?, everSeen: Set<String>?): Watched? = remember(last, resumes, everSeen) {
    if (last == null || resumes == null || everSeen == null) null else Watched(last.key, EpisodeMarks(resumes, everSeen))
}

/** Whether a key of the viewer asks again: a list that is there, though not the latest, has no button for it. */
private fun SeriesEpisodes.Known.canRetry() = hasFailed && !mustWait && !isReading && episodes.isNullOrEmpty()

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

private val CARD_POSTER = 195.dp

/** Where the texts beside the poster start. */
private val TEXTS_START = 190.dp

internal const val SERIES_CARD_TAG = "series-card"
internal const val SERIES_TITLE_TAG = "series-title"
internal const val SERIES_TO_WATCH_TAG = "series-to-watch"
internal const val SERIES_LOADING_TAG = "series-episodes-loading"
internal const val SERIES_FAILED_TAG = "series-episodes-failed"
internal const val SERIES_WAIT_TAG = "series-episodes-wait"
internal const val SERIES_NONE_TAG = "series-episodes-none"
internal const val SERIES_STALE_TAG = "series-episodes-stale"
