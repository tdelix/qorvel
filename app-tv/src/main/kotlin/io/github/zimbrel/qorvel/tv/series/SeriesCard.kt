package io.github.zimbrel.qorvel.tv.series

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.resume.isLostTo
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.series.EpisodeOrder
import io.github.zimbrel.qorvel.core.series.SeriesEpisodes
import io.github.zimbrel.qorvel.core.sources.EpisodeEntry
import io.github.zimbrel.qorvel.core.sources.MovieDetails
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.card_lists_help
import io.github.zimbrel.qorvel.resources.guide_sheet_help_scroll
import io.github.zimbrel.qorvel.resources.load_error_still_open
import io.github.zimbrel.qorvel.resources.menu_help
import io.github.zimbrel.qorvel.resources.movies_begun
import io.github.zimbrel.qorvel.resources.movies_card_help
import io.github.zimbrel.qorvel.resources.movies_retry
import io.github.zimbrel.qorvel.resources.movies_summary_help
import io.github.zimbrel.qorvel.resources.series_card_back_help
import io.github.zimbrel.qorvel.resources.series_card_episodes
import io.github.zimbrel.qorvel.resources.series_card_episodes_help
import io.github.zimbrel.qorvel.resources.series_card_from_start_help
import io.github.zimbrel.qorvel.resources.series_card_play
import io.github.zimbrel.qorvel.resources.series_card_play_help
import io.github.zimbrel.qorvel.resources.series_card_resume
import io.github.zimbrel.qorvel.resources.series_card_resume_on
import io.github.zimbrel.qorvel.resources.series_card_retry_help
import io.github.zimbrel.qorvel.resources.series_card_seasons_help
import io.github.zimbrel.qorvel.resources.series_card_to_seasons_help
import io.github.zimbrel.qorvel.resources.series_episodes_count
import io.github.zimbrel.qorvel.resources.series_episodes_failed
import io.github.zimbrel.qorvel.resources.series_episodes_loading
import io.github.zimbrel.qorvel.resources.series_episodes_none
import io.github.zimbrel.qorvel.resources.series_episodes_stale
import io.github.zimbrel.qorvel.resources.series_episodes_too_large
import io.github.zimbrel.qorvel.resources.series_episodes_wait
import io.github.zimbrel.qorvel.resources.series_over
import io.github.zimbrel.qorvel.resources.series_seasons_count
import io.github.zimbrel.qorvel.resources.series_to_start
import io.github.zimbrel.qorvel.resources.series_to_watch
import io.github.zimbrel.qorvel.tv.device.inFront
import io.github.zimbrel.qorvel.tv.guide.SEPARATOR
import io.github.zimbrel.qorvel.tv.movies.CARD_BUTTON
import io.github.zimbrel.qorvel.tv.movies.CardButton
import io.github.zimbrel.qorvel.tv.movies.CardFrame
import io.github.zimbrel.qorvel.tv.movies.ListButtons
import io.github.zimbrel.qorvel.tv.movies.MovieCategory
import io.github.zimbrel.qorvel.tv.movies.MovieFacts
import io.github.zimbrel.qorvel.tv.movies.MoviePosters
import io.github.zimbrel.qorvel.tv.movies.OwnListGestures
import io.github.zimbrel.qorvel.tv.movies.Poster
import io.github.zimbrel.qorvel.tv.movies.PosterReads
import io.github.zimbrel.qorvel.tv.movies.SeenPosters
import io.github.zimbrel.qorvel.tv.movies.SummaryReading
import io.github.zimbrel.qorvel.tv.movies.WALL_POSTER
import io.github.zimbrel.qorvel.tv.movies.WIDTH_SHARE
import io.github.zimbrel.qorvel.tv.movies.hasLasted
import io.github.zimbrel.qorvel.tv.movies.readsOn
import io.github.zimbrel.qorvel.tv.movies.share
import io.github.zimbrel.qorvel.tv.movies.shownPosition
import io.github.zimbrel.qorvel.tv.movies.title
import io.github.zimbrel.qorvel.tv.ui.helpWithArrows
import io.github.zimbrel.qorvel.tv.ui.rememberStepBack
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.HELP_SIZE
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import io.github.zimbrel.qorvel.ui.movies.otherDevice
import io.github.zimbrel.qorvel.ui.series.EpisodeMarks
import io.github.zimbrel.qorvel.ui.series.WatchedSeries
import io.github.zimbrel.qorvel.ui.series.nameOf
import io.github.zimbrel.qorvel.ui.series.place
import kotlinx.coroutines.flow.collectLatest
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * One series on the whole screen, as a movie is: its poster, the episode to go on with, which plays at once, its episodes, and what its provider
 * tells of it. That episode is the one watched last, or the one that follows it once it is seen, as [EpisodeOrder.toWatch] says.
 *
 * Its episodes are asked for as it opens. When they cannot be had it says so, and only the viewer asks again, once for a while.
 *
 * @param left the episode that was left just now, null for none.
 * @param hasRemote whether the keys are for the series, or for what is beside it.
 * @param lists what is done from here with the lists of the profile.
 * @param isListed its episodes show in its place: they do until Back, or the arrow to the start, and once one of them is over.
 */
@Composable
internal fun SeriesCard(
    series: MovieEntry, source: SeriesTitles, category: MovieCategory?, posters: PosterReads, level: RenderLevel, left: String?, isListed: Boolean, onListed: (Boolean) -> Unit, hasRemote: Boolean, lists: OwnListGestures,
    onPlay: (ChosenEpisode) -> Unit,
) = key(series.key) {
    var attempt by remember { mutableIntStateOf(0) }
    val known = episodesOf(series, source, attempt)
    val resumes by remember(source) { source.resumes(series) }.collectAsState(null)
    val everSeen by remember(source) { source.seen(series) }.collectAsState(null)
    // In a box: to be read, and to be none, are not the same. Read again with the rest: what is kept of the episode that was left may come after it.
    val last by produceState<Last?>(null, source, resumes, everSeen) { value = Last(source.last(series)) }
    // Not read yet, it is not known where an episode stopped: none is to be played from its start for that.
    val shown = Shown(series, known, known?.episodes.orEmpty(), watchedOf(last, resumes, everSeen), category)
    var hasListed by remember { mutableStateOf(false) }
    val play = { episode: EpisodeEntry, isFromStart: Boolean ->
        onPlay(ChosenEpisode(series, episode, if (isFromStart) 0 else shown.watched?.marks?.resumes?.get(episode.key)?.positionMs, shown.episodes))
    }
    val missed by remember(source) { source.missed(series) }.collectAsState(null)
    if (isListed) {
        EpisodesPage(shown, source, posters, level, left, hasRemote, onRetry = { attempt++ }, onBack = { hasListed = true; onListed(false) }, play)
    } else {
        // Shorter in the catalogue than with the episodes, which may come only now.
        val summary by produceState<String?>(null, source, known) { value = source.summaryOf(series) }
        Front(shown, summary, posters, level, isBackFromEpisodes = hasListed, onRetry = { attempt++ }, onEpisodes = { onListed(true) }, missed, lists, play) { episode, startMs -> onPlay(ChosenEpisode(series, episode, startMs, shown.episodes)) }
    }
}

/** What is known of a series, and what was [watched] of it, null until it is read. */
private class Shown(val series: MovieEntry, val known: SeriesEpisodes.Known?, val episodes: List<EpisodeEntry>, val watched: WatchedSeries?, val category: MovieCategory?) {
    val isStale get() = known?.hasFailed == true && episodes.isNotEmpty()
}

@Composable
private fun Front(
    shown: Shown, summary: String?, posters: PosterReads, level: RenderLevel, isBackFromEpisodes: Boolean, onRetry: () -> Unit, onEpisodes: () -> Unit,
    missed: MissedEpisode?, lists: OwnListGestures, onPlay: (episode: EpisodeEntry, isFromStart: Boolean) -> Unit, onPlayMissed: (episode: EpisodeEntry, startMs: Long) -> Unit,
) {
    val reading = remember { SummaryReading() }
    val first = remember { FocusRequester() }
    // The last one that is of the episodes.
    val above = remember { FocusRequester() }
    var isOnEpisodes by remember { mutableStateOf(false) }
    var isOnLists by remember { mutableStateOf(false) }
    val watched = shown.watched.takeIf { shown.episodes.isNotEmpty() }
    val next = remember(shown.episodes, watched) { watched?.next(shown.episodes)?.takeUnless { watched.isOver(it, shown.episodes) } }
    // Of the episode to go on with, only where what was watched here since took its place.
    val late = missed?.takeIf { watched != null && (it.key != next?.key || watched.marks.resumes[it.key]?.let(it.resume::isLostTo) == true) }
        ?.let { of -> shown.episodes.firstOrNull { it.key == of.key }?.to(of.resume) }
    val isLast = { !lists.isOffered }
    if (watched != null) {
        var isPlaced by remember { mutableStateOf(false) }
        // Read before what had the remote goes: with its focus gone, it may be put anywhere for an instant.
        val wasOnLists = remember(next == null) { Snapshot.withoutReadObservation { isOnLists } }
        // As they come, then where the button under the remote went; one that comes later, as another device goes on with the series, takes nothing.
        LaunchedEffect(next == null) {
            if (!reading.isRead && !wasOnLists && (next == null || !isPlaced)) (if (next == null || isBackFromEpisodes) above else first).requestFocus()
            isPlaced = true
        }
    }
    val help = when {
        lists.isMenuOpen -> helpWithArrows(Res.string.menu_help)
        isOnLists -> stringResource(Res.string.card_lists_help)
        reading.isRead -> helpWithArrows(Res.string.movies_summary_help)
        watched != null -> helpWithArrows(if (isOnEpisodes) Res.string.series_card_episodes_help else Res.string.movies_card_help)
        else -> stringResource(if (shown.known?.canRetry() == true) Res.string.series_card_retry_help else Res.string.series_card_back_help)
    }
    val more = stringResource(Res.string.guide_sheet_help_scroll).takeIf { reading.isScrollable && !lists.isMenuOpen }
    Box(Modifier.fillMaxSize().testTag(SERIES_CARD_TAG)) {
        CardFrame(shown.series, factsOf(shown.episodes, shown.category).ifEmpty { null }, watched = null, posters, level, listOfNotNull(help, more).joinToString(SEPARATOR)) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 10.dp), Arrangement.spacedBy(12.dp)) {
                // As high while the episodes are on their way as once they are there: the summary does not move for them.
                Column(Modifier.heightIn(min = 100.dp).widthIn(min = CARD_BUTTON).width(IntrinsicSize.Max), Arrangement.spacedBy(12.dp)) {
                    if (watched != null) {
                        if (next != null) {
                            val label = @Composable { name: String -> playLabel(name, watched.marks.resumes[next.key]) }
                            val name = if (next.number == null) nameOf(next, shown.series.name) else null
                            PlayButton(name, next.place, label, Modifier.fillMaxWidth().focusRequester(first).testTag(SERIES_PLAY_TAG)) { onPlay(next, false) }
                        } else if (watched.isSeriesOver(shown.episodes)) {
                            WithBoundedText { Text(stringResource(Res.string.series_over), color = MaterialTheme.colorScheme.primary, style = cadranTitle(16.sp)) }
                        }
                        late?.let { (episode, at) ->
                            val name = if (episode.number == null) nameOf(episode, shown.series.name) else null
                            PlayButton(name, episode.place, { playLabel(it, at) }, Modifier.fillMaxWidth().testTag(SERIES_MISSED_TAG)) { onPlayMissed(episode, at.positionMs) }
                        }
                        CardButton(
                            stringResource(Res.string.series_card_episodes),
                            Modifier.fillMaxWidth().readsOn(reading, isLast).focusRequester(above).onFocusChanged { isOnEpisodes = it.isFocused }.testTag(SERIES_LIST_TAG), onEpisodes,
                        )
                    } else {
                        Waiting(shown.known, above, Modifier.readsOn(reading, isLast), takesRemote = !reading.isRead && !isOnLists, onRetry)
                    }
                }
                if (lists.isOffered) ListButtons(shown.series, lists, reading) { isOnLists = it }
            }
            if (shown.isStale) WithBoundedText { Stale() }
            summary?.let { MovieFacts(MovieDetails.NONE.copy(summary = it), reading, onLeave = { (if (next == null) above else first).requestFocus() }, Modifier.weight(1f, fill = false)) }
        }
    }
}

/**
 * The episodes of a series: its poster with the episode to watch under it, its seasons, and the episodes of the one the remote is on
 * or was on last. The remote comes on the one it [left] just now, else on the episode to watch. OK plays an episode from where it stopped, a
 * long OK from its start.
 */
@Composable
private fun EpisodesPage(
    shown: Shown, source: SeriesTitles, posters: PosterReads, level: RenderLevel, left: String?, hasRemote: Boolean, onRetry: () -> Unit, onBack: () -> Unit,
    onPlay: (episode: EpisodeEntry, isFromStart: Boolean) -> Unit,
) {
    val series = shown.series
    val known = shown.known
    val episodes = shown.episodes
    val watched = shown.watched
    val place = if (episodes.isEmpty() || watched == null) null else remember { SeriesPlace(left?.takeIf { key -> episodes.any { it.key == key } } ?: watched.next(episodes)?.key) }
    val images = remember(posters, source) {
        PosterReads(posters.loader, MoviePosters(source.posters.loader) { source.imageOf(series, it.key) }.apply { retryAfter = source.posters.retryAfter }, SeenPosters(), posters.rest)
    }
    // From the first frame: the remote is not on the episodes yet, and Back would leave the series under them.
    BackHandler(enabled = hasRemote, onBack)
    val stepBack = rememberStepBack(onBack)
    Box(Modifier.fillMaxSize().testTag(SERIES_PAGE_TAG).onKeyEvent(stepBack::onKey)) {
        Column(Modifier.padding(start = 36.dp, top = 48.dp).width(CARD_POSTER * WIDTH_SHARE), Arrangement.spacedBy(15.dp)) {
            Poster(series, posters, CARD_POSTER, share = null, level, smaller = WALL_POSTER)
            if (place != null && watched != null) ToWatch(series, episodes, watched)
        }
        Column(Modifier.fillMaxSize().padding(start = TEXTS_START, top = 40.dp, end = 40.dp, bottom = 42.dp)) {
            WithBoundedText {
                Text(remember(series) { series.title }, Modifier.testTag(SERIES_TITLE_TAG), style = cadranTitle(24.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(factsOf(episodes, shown.category), color = CadranColors.TextSecondary, style = cadranText(12.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (shown.isStale) Stale()
            }
            if (place != null && watched != null) SeasonsAndEpisodes(series, episodes, watched.marks, images, level, place, onPlay)
            else Waiting(known, remember { FocusRequester() }, Modifier.padding(top = 32.dp), takesRemote = true, onRetry)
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
                color = CadranColors.TextSecondary, style = cadranText(HELP_SIZE), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** The episodes are those of before. */
@Composable
private fun Stale() = Text(
    stringResource(Res.string.series_episodes_stale), Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag(SERIES_STALE_TAG),
    color = CadranColors.TextSecondary, style = cadranText(12.sp), maxLines = 2, overflow = TextOverflow.Ellipsis,
)

/** Why there is no episode to show, with the remote on it if it [takesRemote]: that they are on their way, that they cannot be had, or that there are none. */
@Composable
private fun Waiting(known: SeriesEpisodes.Known?, focus: FocusRequester, modifier: Modifier, takesRemote: Boolean, onRetry: () -> Unit) = when {
    known == null || known.isReading || !known.episodes.isNullOrEmpty() -> Sentence(loadingText(known), SERIES_LOADING_TAG, focus, modifier, takesRemote)
    known.isTooLarge -> Sentence(stringResource(Res.string.series_episodes_too_large), SERIES_TOO_LARGE_TAG, focus, modifier, takesRemote)
    known.mustWait -> Sentence(stringResource(Res.string.series_episodes_wait), SERIES_WAIT_TAG, focus, modifier, takesRemote)
    known.canRetry() -> Sentence(stringResource(Res.string.series_episodes_failed), SERIES_FAILED_TAG, focus, modifier, takesRemote, onRetry)
    else -> Sentence(stringResource(Res.string.series_episodes_none), SERIES_NONE_TAG, focus, modifier, takesRemote)
}

/** What is said while the episodes are on their way, once that lasts: that a stream is still closing, if it is what they wait for. */
@Composable
private fun loadingText(known: SeriesEpisodes.Known?): String {
    val hasLasted = hasLasted()
    return when {
        known?.isHeldBack == true && known.episodes.isNullOrEmpty() -> stringResource(Res.string.load_error_still_open)
        hasLasted -> stringResource(Res.string.series_episodes_loading)
        else -> ""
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
private fun ToWatch(series: MovieEntry, episodes: List<EpisodeEntry>, watched: WatchedSeries) {
    val next = remember(episodes, watched) { watched.next(episodes) } ?: return
    val resume = watched.marks.resumes[next.key]
    val accent = MaterialTheme.colorScheme.primary
    WithBoundedText {
        if (watched.isOver(next, episodes)) {
            if (next.season != EpisodeOrder.SPECIALS) Text(stringResource(Res.string.series_over), Modifier.testTag(SERIES_TO_WATCH_TAG), color = accent, style = cadranTitle(13.sp))
            return@WithBoundedText
        }
        Column(Modifier.testTag(SERIES_TO_WATCH_TAG).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(2.dp)) {
            val why = if (resume != null) Res.string.movies_begun else if (watched.isBegun(episodes)) Res.string.series_to_watch else Res.string.series_to_start
            Text(stringResource(why), color = CadranColors.TextSecondary, style = cadranText(11.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(next.place + SEPARATOR + nameOf(next, series.name), color = accent, style = cadranTitle(13.sp), maxLines = 3, overflow = TextOverflow.Ellipsis)
            resume?.share?.let { ShareLine(it, Modifier.padding(top = 5.dp).fillMaxWidth(), accent) }
        }
    }
}

private class Last(val key: String?)

/** Null until all of it is read. */
@Composable
private fun watchedOf(last: Last?, resumes: Map<String, MovieResume>?, everSeen: Set<String>?): WatchedSeries? = remember(last, resumes, everSeen) {
    if (last == null || resumes == null || everSeen == null) null else WatchedSeries(last.key, EpisodeMarks(resumes, everSeen))
}

/** Whether a key of the viewer asks again: a list that is there, though not the latest, has no button for it. */
private fun SeriesEpisodes.Known.canRetry() = hasFailed && !mustWait && !isTooLarge && !isReading && episodes.isNullOrEmpty()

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

/**
 * In the place of the episodes, with the remote on it as it comes: the arrow to the start and Back lead to the series from there too. Unless it
 * [takesRemote], the remote stays on what it reads.
 */
@Composable
private fun Sentence(text: String, tag: String, focus: FocusRequester, modifier: Modifier, takesRemote: Boolean, onRetry: (() -> Unit)? = null) {
    LaunchedEffect(tag) { if (takesRemote) focus.requestFocus() }
    Column(modifier.then(if (onRetry == null) Modifier.focusRequester(focus).focusable() else Modifier).testTag(tag), Arrangement.spacedBy(18.dp)) {
        WithBoundedText { Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = CadranColors.TextSecondary, style = cadranText(16.sp)) }
        if (onRetry != null) {
            Button(onRetry, Modifier.focusRequester(focus), colors = cadranButtonColors(), scale = ButtonDefaults.scale(focusedScale = 1f)) {
                WithBoundedText { Text(stringResource(Res.string.movies_retry)) }
            }
        }
    }
}

/** What the button of the episode called [name] says: that it plays, or that it resumes there, with the other device that stopped it. */
@Composable
private fun playLabel(name: String, stopped: MovieResume?): String {
    if (stopped == null) return stringResource(Res.string.series_card_play, name)
    val at = shownPosition(stopped.positionMs)
    // With the name of an episode, the time and a large type, a whole name would not leave room for what closes the sentence.
    return (if (LocalDensity.current.fontScale > LARGE_TYPE) stopped.otherDevice(NAME_IN_LARGE_TYPE) else stopped.otherDevice)?.let { stringResource(Res.string.series_card_resume_on, name, at, it) } ?: stringResource(Res.string.series_card_resume, name, at)
}

/**
 * A button that says [label] of [name], or of its [place] when it has none: where the whole does not fit, the end of the name goes, never what
 * comes after it. One button for both: the remote stays on it as the episode changes.
 */
@Composable
private fun PlayButton(name: String?, place: String, label: @Composable (name: String) -> String, modifier: Modifier, onClick: () -> Unit) {
    val whole = label(name ?: place)
    CardButton(modifier.then(if (name != null) Modifier.semantics { contentDescription = whole } else Modifier), onClick) {
        if (name == null) {
            Text(whole, Modifier.weight(1f), textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
            return@CardButton
        }
        val parts = label(NAME)
        // The parts of one sentence: they follow each other as it is written, not as the screen goes.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(Modifier.weight(1f), Arrangement.Center) {
                Text(parts.substringBefore(NAME), maxLines = 1, softWrap = false)
                Text(name, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(parts.substringAfter(NAME), maxLines = 1, softWrap = false)
            }
        }
    }
}

/** In the place of the name in a label, to tell what is before it from what is after it. */
private const val NAME = "\uFFFC"

private const val LARGE_TYPE = 1.3f
private const val NAME_IN_LARGE_TYPE = 16

private val CARD_POSTER = 195.dp

/** Where the texts beside the poster start. */
private val TEXTS_START = 190.dp

internal const val SERIES_CARD_TAG = "series-card"
internal const val SERIES_PLAY_TAG = "series-play"
internal const val SERIES_MISSED_TAG = "series-missed"
internal const val SERIES_LIST_TAG = "series-list"
internal const val SERIES_PAGE_TAG = "series-page"
internal const val SERIES_TITLE_TAG = "series-title"
internal const val SERIES_TO_WATCH_TAG = "series-to-watch"
internal const val SERIES_LOADING_TAG = "series-episodes-loading"
internal const val SERIES_FAILED_TAG = "series-episodes-failed"
internal const val SERIES_TOO_LARGE_TAG = "series-episodes-too-large"
internal const val SERIES_WAIT_TAG = "series-episodes-wait"
internal const val SERIES_NONE_TAG = "series-episodes-none"
internal const val SERIES_STALE_TAG = "series-episodes-stale"
