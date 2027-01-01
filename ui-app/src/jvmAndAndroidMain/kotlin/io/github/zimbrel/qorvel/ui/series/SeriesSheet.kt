package io.github.zimbrel.qorvel.ui.series

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.overlay.ResumeTarget
import io.github.zimbrel.qorvel.core.resume.Missed
import io.github.zimbrel.qorvel.core.resume.isLostTo
import io.github.zimbrel.qorvel.core.series.EpisodeOrder
import io.github.zimbrel.qorvel.core.series.SeriesEpisodes
import io.github.zimbrel.qorvel.core.sources.EpisodeEntry
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.movies_begun
import io.github.zimbrel.qorvel.resources.movies_from_start
import io.github.zimbrel.qorvel.resources.movies_retry
import io.github.zimbrel.qorvel.resources.series_card_play
import io.github.zimbrel.qorvel.resources.series_card_resume
import io.github.zimbrel.qorvel.resources.series_card_resume_on
import io.github.zimbrel.qorvel.resources.series_episodes_count
import io.github.zimbrel.qorvel.resources.series_episodes_failed
import io.github.zimbrel.qorvel.resources.series_episodes_loading
import io.github.zimbrel.qorvel.resources.series_episodes_none
import io.github.zimbrel.qorvel.resources.series_episodes_stale
import io.github.zimbrel.qorvel.resources.series_episodes_too_large
import io.github.zimbrel.qorvel.resources.series_episodes_wait
import io.github.zimbrel.qorvel.resources.series_next
import io.github.zimbrel.qorvel.resources.series_next_over
import io.github.zimbrel.qorvel.resources.series_next_play
import io.github.zimbrel.qorvel.resources.series_over
import io.github.zimbrel.qorvel.resources.series_season
import io.github.zimbrel.qorvel.resources.series_seasons_count
import io.github.zimbrel.qorvel.resources.series_specials
import io.github.zimbrel.qorvel.resources.series_to_start
import io.github.zimbrel.qorvel.resources.series_to_watch
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.HeightClass
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.ScreenAction
import io.github.zimbrel.qorvel.ui.WidthClass
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import io.github.zimbrel.qorvel.ui.live.MenuPanel
import io.github.zimbrel.qorvel.ui.live.MenuSheet
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.movies.MovieControls
import io.github.zimbrel.qorvel.ui.movies.MoviePlaying
import io.github.zimbrel.qorvel.ui.movies.MovieTitle
import io.github.zimbrel.qorvel.ui.movies.OwnButtons
import io.github.zimbrel.qorvel.ui.movies.PlayingFrame
import io.github.zimbrel.qorvel.ui.movies.Poster
import io.github.zimbrel.qorvel.ui.movies.PosterReads
import io.github.zimbrel.qorvel.ui.movies.TitleGestures
import io.github.zimbrel.qorvel.ui.movies.rememberPosterReads
import io.github.zimbrel.qorvel.ui.movies.otherDevice
import io.github.zimbrel.qorvel.ui.movies.resumeLabel
import io.github.zimbrel.qorvel.ui.movies.shownPosition
import io.github.zimbrel.qorvel.ui.providerName
import io.github.zimbrel.qorvel.ui.rememberWindowSizeClass
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** What the page of a series shows, and what it does. */
private class SeriesPage(
    val series: MovieTitle, val place: SeriesPlace, val known: SeriesEpisodes.Known?, val watched: WatchedSeries?, val summary: String?,
    val missed: Missed?,
    /** The key of the episode that plays, null when none does. */
    val playing: String?,
    val gestures: TitleGestures, val onRetry: () -> Unit, val onPlay: (episode: EpisodeEntry, startMs: Long?) -> Unit, val onMenu: (EpisodeEntry) -> Unit,
) {
    /** None before it is known where they were stopped: one would be played from its start for that. */
    val episodes: List<EpisodeEntry> = if (watched == null) emptyList() else known?.episodes.orEmpty()
    val seasons: List<Int> = seasonsOf(episodes)

    /** The one to go on with, or the last one of all once it was seen. */
    val next: EpisodeEntry? = watched?.next(episodes)

    /** The one that another device had stopped, heard of too late, and where: not where going on with [next] leaves nothing of it behind. */
    val late: Pair<EpisodeEntry, MovieResume>? = missed?.let { late ->
        val toWatch = next?.takeUnless { watched?.isOver(it, episodes) == true }
        val key = (late.record.target as? ResumeTarget.Episode)?.key
        val isLeftBehind = key != toWatch?.key || watched?.marks?.resumes?.get(key)?.let(late.resume::isLostTo) == true
        episodes.firstOrNull { it.key == key }?.takeIf { isLeftBehind }?.let { it to late.resume }
    }

    /** The one whose episodes show: the list may be another one since it was chosen. */
    val season: Int? = place.season?.takeIf { it in seasons } ?: next?.season ?: seasons.firstOrNull()
    val shown: List<EpisodeEntry> = episodes.filter { it.season == season }

    fun play(episode: EpisodeEntry) = onPlay(episode, watched?.marks?.resumes?.get(episode.key)?.positionMs)
}

/**
 * All of [series]: the episode to go on with, which plays at once, its seasons and the episodes of one of them, and what its provider tells of
 * it. An episode plays over them as a movie does, and once it is over the next one is proposed: it never starts by itself. Its episodes are
 * asked for as this opens, and not before.
 */
@Composable
internal fun SeriesSheet(source: SeriesTitles, series: MovieTitle, place: SeriesPlace, playing: MoviePlaying, onClose: () -> Unit, gestures: TitleGestures, modifier: Modifier = Modifier) {
    val session = playing.session?.takeIf { it.movie.seriesKey != null }
    var attempt by remember { mutableIntStateOf(0) }
    val told = remember { intArrayOf(0) }
    val known by produceState(place.known, source, series, attempt) {
        // Insisted on once for each time the viewer asks.
        val isAskedAgain = attempt > told[0]
        told[0] = attempt
        source.episodes(series, isAskedAgain).collect { value = it; place.known = it }
    }
    val watched by produceState(place.watched, source, series) { source.watched(series).collect { value = it; place.watched = it } }
    // Shorter in the catalogue than with the episodes, which may come only now.
    val summary by produceState(place.summary, source, series, known?.isReading) { value = source.summaryOf(series).also { place.summary = it } }
    val missed by remember(source, series) { source.missed(series) }.collectAsState(null)
    var asked by remember { mutableStateOf<EpisodeEntry?>(null) }
    val open = { episode: EpisodeEntry, startMs: Long? ->
        place.season = episode.season
        val played = MovieEntry(episode.key, episode.playedName(series.title, series.entry.name), categoryKey = null, episode.extension)
        playing.open(MovieTitle(series.sourceId, played, seriesKey = series.entry.key), startMs)
    }
    val page = SeriesPage(series, place, known, watched, summary, missed, session?.movie?.entry?.key, gestures, onRetry = { attempt++ }, open, onMenu = { asked = it })
    asked?.let { FromStart(it, series, onClose = { asked = null }) { open(it, 0) } }
    val over = playing.ended?.let { ended -> page.episodes.firstOrNull { it.key == ended.movie.entry.key }?.takeIf { it.isOverAt(ended.positionMs, ended.durationMs) } }
    val proposed = over?.let { EpisodeOrder.after(page.episodes, it.key) }
    LaunchedEffect(proposed) { proposed?.let { place.season = it.season } }
    val size = rememberWindowSizeClass()
    val isWide = size.width == WidthClass.EXPANDED || size.height == HeightClass.SHORT
    // Above what plays alone in the window: the list is where it was once that is left.
    val list = rememberEpisodeList(page, isWide)
    val beside = rememberScrollState()
    val ended = playing.ended?.takeIf { proposed != null }
    LaunchedEffect(ended, isWide) {
        if (ended == null) return@LaunchedEffect
        // The proposal is at the top, once for each end: the viewer may go down again. Upright, it was not seen from there.
        if (isWide) beside.scrollTo(0)
        else if (place.proposedFor !== ended) {
            place.proposedFor = ended
            list.requestScrollToItem(0)
        }
    }
    val reads = rememberPosterReads(list)
    PlayingFrame(playing, session, onClose, modifier) { picture, tracks ->
        if (isWide) {
            Row(Modifier.fillMaxSize(), Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(0.45f).fillMaxHeight().verticalScroll(beside).padding(bottom = 16.dp), Arrangement.spacedBy(14.dp)) {
                    if (session != null && picture != null) {
                        Column {
                            picture(Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                            MovieControls(session, tracks)
                        }
                    }
                    if (proposed != null) Proposed(page, proposed)
                    Head(page, reads, isPlaying = session != null, isProposed = proposed != null, Modifier.padding(start = 16.dp))
                    Summary(page, Modifier.padding(start = 16.dp))
                }
                Column(Modifier.weight(0.55f).fillMaxHeight()) {
                    Seasons(page)
                    LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(end = 8.dp, bottom = 16.dp)) { episodes(page, reads) }
                }
            }
        } else {
            if (session != null && picture != null) {
                picture(Modifier.align(Alignment.CenterHorizontally).aspectRatio(16f / 9f))
                MovieControls(session, tracks)
            }
            LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(bottom = 16.dp)) {
                item(HEAD) {
                    Column(Modifier.padding(bottom = 12.dp), Arrangement.spacedBy(14.dp)) {
                        if (proposed != null) Proposed(page, proposed)
                        Head(page, reads, isPlaying = session != null, isProposed = proposed != null, Modifier.padding(horizontal = 16.dp))
                        Summary(page, Modifier.padding(horizontal = 16.dp))
                    }
                }
                if (page.seasons.size > 1) stickyHeader(SEASONS) { Seasons(page) }
                episodes(page, reads)
            }
        }
    }
}

/** Where the list is: where the viewer left it, else, where the episodes are apart, on the one to go on with. */
@Composable
private fun rememberEpisodeList(page: SeriesPage, isWide: Boolean): LazyListState {
    val place = page.place
    val before = if (isWide) 0 else if (page.seasons.size > 1) 2 else 1
    val isThere = page.shown.isNotEmpty()
    val list = remember(isWide, isThere, if (isWide) page.season else null) {
        val at = page.shown.indexOfFirst { it.key == (place.top ?: page.next?.key.takeIf { isWide }) }
        // One above it stays in sight; under the seasons it is behind them.
        LazyListState(if (at < 0) 0 else (before + at - 1).coerceAtLeast(0))
    }
    LaunchedEffect(list) {
        val keys = snapshotFlow { list.layoutInfo.visibleItemsInfo.drop(if (isWide) 0 else 1).firstNotNullOfOrNull { (it.key as? String)?.takeUnless { key -> key == HEAD || key == SEASONS } }.takeIf { list.firstVisibleItemIndex >= before } }
        keys.distinctUntilChanged().drop(1).collect { place.top = it }
    }
    return list
}

/** Whether so little of a window without height is left by large texts that what plays is to be above its edge before the rest is told. */
@Composable
private fun isCramped(): Boolean = rememberWindowSizeClass().height == HeightClass.SHORT && LocalDensity.current.fontScale >= CRAMPED_FROM

/** The poster, the title, and what to go on with: the episode that plays has its place, and the one [isProposed] above says it already. */
@Composable
private fun Head(page: SeriesPage, reads: PosterReads, isPlaying: Boolean, isProposed: Boolean, modifier: Modifier) = Column(modifier, Arrangement.spacedBy(12.dp)) {
    val isCramped = isCramped()
    val poster = if (rememberWindowSizeClass().let { it.width == WidthClass.COMPACT || it.height == HeightClass.SHORT }) 96.dp else 140.dp
    BoxWithConstraints {
        // The title comes first: beside the poster, its words would be cut in the largest texts.
        val hasRoom = maxWidth - poster - POSTER_GAP >= TITLE_ROOM * LocalDensity.current.fontScale
        Row(horizontalArrangement = Arrangement.spacedBy(POSTER_GAP)) {
            if (!isPlaying && hasRoom) Poster(page.series, poster, reads, Modifier.width(poster))
            Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
                BasicText(
                    page.series.title, Modifier.semantics { heading() }, style = text(if (isCramped) 18 else 22, CadranColors.Text, FontWeight.ExtraBold),
                    maxLines = if (isCramped) 2 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis,
                )
                page.episodes.firstOrNull { it.key == page.playing }?.let { BasicText("${it.place} · ${nameOf(it, page.series.title)}", style = text(15, LocalUiAppColors.current.accent, FontWeight.Bold)) }
                if (!isCramped) factsOf(page.episodes).takeIf { it.isNotEmpty() }?.let { BasicText(it, style = text(14, CadranColors.TextSecondary)) }
                if (!isPlaying && !isProposed) ToWatch(page)
            }
        }
    }
    if (!isPlaying && !isProposed) {
        Choices(page)
        OwnButtons(page.series, page.gestures)
    }
}

/** How many seasons and episodes it has, once they are known; the specials are of no season. */
@Composable
private fun factsOf(episodes: List<EpisodeEntry>): String {
    val seasons = remember(episodes) { episodes.distinctBy { it.season }.count { it.season != EpisodeOrder.SPECIALS } }
    return listOfNotNull(
        if (seasons > 0) pluralStringResource(Res.plurals.series_seasons_count, seasons, seasons) else null,
        if (episodes.isNotEmpty()) pluralStringResource(Res.plurals.series_episodes_count, episodes.size, episodes.size) else null,
    ).joinToString(" · ")
}

/** The episode to go on with and why; that there is none after the last one of all was seen. */
@Composable
private fun ToWatch(page: SeriesPage) {
    val watched = page.watched ?: return
    val next = page.next ?: return
    val accent = LocalUiAppColors.current.accent
    if (watched.isOver(next, page.episodes)) {
        if (watched.isSeriesOver(page.episodes)) BasicText(stringResource(Res.string.series_over), style = text(15, accent, FontWeight.Bold))
        return
    }
    val resume = watched.marks.resumes[next.key]
    Column(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(3.dp)) {
        val why = if (resume != null) Res.string.movies_begun else if (watched.isBegun(page.episodes)) Res.string.series_to_watch else Res.string.series_to_start
        // The button says as much.
        if (!isCramped()) BasicText(stringResource(why), style = text(13, CadranColors.TextSecondary))
        BasicText("${next.place} · ${nameOf(next, page.series.title)}", style = text(15, accent, FontWeight.Bold), maxLines = if (isCramped()) 1 else 3, overflow = TextOverflow.Ellipsis)
        Share(resume, Modifier.padding(top = 4.dp).widthIn(max = 220.dp).fillMaxWidth())
    }
}

/** What plays, or why nothing can yet. */
@Composable
private fun Choices(page: SeriesPage) {
    val watched = page.watched
    val next = page.next
    if (watched == null || next == null) return Waiting(page)
    val isOver = watched.isOver(next, page.episodes)
    if (!isOver || page.late != null) {
        val resume = watched.marks.resumes[next.key]
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!isOver) GuideButton(nameOnButton(next, page).let { if (resume == null) stringResource(Res.string.series_card_play, it) else resumeLabel(it, resume) }, isMain = true) { page.play(next) }
            page.late?.let { (episode, at) -> GuideButton(resumeLabel(nameOnButton(episode, page), at), isMain = false) { page.onPlay(episode, at.positionMs) } }
            if (!isOver && resume != null) GuideButton(stringResource(Res.string.movies_from_start), isMain = false) { page.onPlay(next, 0) }
        }
    }
    if (page.known?.hasFailed == true) Said(stringResource(Res.string.series_episodes_stale))
}

@Composable
private fun nameOnButton(episode: EpisodeEntry, page: SeriesPage): String = if (episode.number == null) nameOf(episode, page.series.title) else episode.place

/** What the button that resumes the episode of that [name] says. */
@Composable
private fun resumeLabel(name: String, resume: MovieResume): String {
    val at = shownPosition(resume.positionMs)
    return resume.otherDevice?.let { stringResource(Res.string.series_card_resume_on, name, at, it) } ?: stringResource(Res.string.series_card_resume, name, at)
}

/** Why there is no episode to show: that they are on their way, that they cannot be had, or that there are none. */
@Composable
private fun Waiting(page: SeriesPage) {
    val known = page.known
    val said = when {
        known == null || known.isReading || !known.episodes.isNullOrEmpty() -> Res.string.series_episodes_loading
        known.isTooLarge -> Res.string.series_episodes_too_large
        known.mustWait -> Res.string.series_episodes_wait
        known.hasFailed -> Res.string.series_episodes_failed
        else -> Res.string.series_episodes_none
    }
    Said(stringResource(said))
    if (said == Res.string.series_episodes_failed) ScreenAction(stringResource(Res.string.movies_retry), page.onRetry)
}

@Composable
private fun Said(words: String) = BasicText(words, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = text(14, CadranColors.TextSecondary))

/** What the provider tells, the first lines of it until it is touched: the episodes are under it. */
@Composable
private fun Summary(page: SeriesPage, modifier: Modifier) {
    val summary = page.summary ?: return
    val place = page.place
    var isCut by remember(summary) { mutableStateOf(false) }
    val turn = { place.isTold = !place.isTold }
    // Whether it is whole is said by the screen reader in its own words.
    val touch = if (isCut || place.isTold) Modifier.clickable(role = Role.Button, onClick = turn).semantics { if (place.isTold) collapse { turn(); true } else expand { turn(); true } } else Modifier
    BasicText(
        providerName(summary), modifier.then(touch).heightIn(min = if (isCut || place.isTold) 48.dp else 0.dp), style = text(15, CadranColors.Text),
        maxLines = if (place.isTold) Int.MAX_VALUE else SUMMARY_LINES, overflow = TextOverflow.Ellipsis, onTextLayout = { if (it.hasVisualOverflow) isCut = true },
    )
}

/** The seasons, one of them chosen: nothing for a series of one. */
@Composable
private fun Seasons(page: SeriesPage) {
    val seasons = page.seasons
    if (seasons.size < 2) return
    val at = seasons.indexOf(page.season).coerceAtLeast(0)
    val row = rememberLazyListState(at)
    LaunchedEffect(at) { if (row.layoutInfo.visibleItemsInfo.none { it.index == at }) row.animateScrollToItem(at) }
    val accent = LocalUiAppColors.current.accent
    val shape = RoundedCornerShape(10.dp)
    LazyRow(
        Modifier.fillMaxWidth().background(LocalUiAppColors.current.background).selectableGroup(), row,
        PaddingValues(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(seasons, key = { it }) { season ->
            val isChosen = season == page.season
            val face = if (isChosen) Modifier.background(CadranColors.SurfaceActive, shape).border(1.dp, accent, shape) else Modifier.border(1.dp, CadranColors.HairlineStrong, shape)
            Box(
                Modifier.heightIn(min = 48.dp).then(face).selectable(isChosen, role = Role.Tab) {
                    page.place.season = season
                    page.place.top = null
                }.padding(horizontal = 14.dp),
                Alignment.Center,
            ) {
                val name = if (season == EpisodeOrder.SPECIALS) stringResource(Res.string.series_specials) else stringResource(Res.string.series_season, season)
                BasicText(name, style = text(14, if (isChosen) accent else CadranColors.Text, FontWeight.Bold))
            }
        }
    }
}

private fun LazyListScope.episodes(page: SeriesPage, reads: PosterReads) = items(page.shown, key = { it.key }) { episode ->
    val watched = page.watched ?: return@items
    EpisodeLine(
        page.series, episode, watched.marks, reads, isPlaying = episode.key == page.playing, isToWatch = episode == page.next && !watched.isOver(episode, page.episodes),
        onMenu = if (episode.key in watched.marks.resumes) ({ page.onMenu(episode) }) else null,
    ) { if (episode.key != page.playing) page.play(episode) }
}

/** An episode has ended, [next] follows it: nothing is open while the viewer makes up their mind. */
@Composable
private fun Proposed(page: SeriesPage, next: EpisodeEntry) {
    val resume = page.watched?.marks?.resumes?.get(next.key)
    val focus = remember { FocusRequester() }
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier.padding(horizontal = 16.dp).fillMaxWidth().background(CadranColors.Surface, shape).border(1.dp, LocalUiAppColors.current.accent, shape).padding(16.dp),
        Arrangement.spacedBy(6.dp),
    ) {
        Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(4.dp)) {
            BasicText(stringResource(Res.string.series_next_over), style = text(14, CadranColors.TextSecondary))
            BasicText(stringResource(Res.string.series_next), style = text(13, CadranColors.TextSecondary))
            BasicText("${next.place} · ${nameOf(next, page.series.title)}", style = text(17, CadranColors.Text, FontWeight.Bold), maxLines = if (isCramped()) 1 else 3, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.focusRequester(focus)) {
            GuideButton(if (resume == null) stringResource(Res.string.series_next_play) else resumeLabel(resume), isMain = true) { page.play(next) }
        }
    }
    LaunchedEffect(next.key) { focus.requestFocus() }
}

/** What a long press on an episode that was begun offers. */
@Composable
private fun FromStart(episode: EpisodeEntry, series: MovieTitle, onClose: () -> Unit, onPlay: () -> Unit) = MenuSheet(onClose) { modifier ->
    MenuPanel("${episode.place} · ${nameOf(episode, series.title)}", listOf(stringResource(Res.string.movies_from_start) to { onClose(); onPlay() }), modifier)
}

/** How much of it was seen, nothing where that is not known. */
@Composable
internal fun Share(resume: MovieResume?, modifier: Modifier) {
    val length = resume?.durationMs?.takeIf { it > 0 } ?: return
    Box(modifier.heightIn(min = 3.dp).background(CadranColors.HairlineStrong)) {
        Box(Modifier.fillMaxWidth((resume.positionMs.toFloat() / length).coerceIn(0f, 1f)).heightIn(min = 3.dp).background(LocalUiAppColors.current.accent))
    }
}

private const val HEAD = "\u0000head"
private const val SEASONS = "\u0000seasons"
private val POSTER_GAP = 14.dp
private val TITLE_ROOM = 100.dp
private const val CRAMPED_FROM = 1.3f
private const val SUMMARY_LINES = 3
