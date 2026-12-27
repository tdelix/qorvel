package io.github.zimbrel.qorvel.ui.movies

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.movies.ShownSort
import io.github.zimbrel.qorvel.core.movies.TitleSort
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.app_add_source
import io.github.zimbrel.qorvel.resources.menu_leave_begun
import io.github.zimbrel.qorvel.resources.movies_begun
import io.github.zimbrel.qorvel.resources.movies_retry
import io.github.zimbrel.qorvel.resources.movies_uncategorised
import io.github.zimbrel.qorvel.resources.organize_failed
import io.github.zimbrel.qorvel.resources.organize_group_left
import io.github.zimbrel.qorvel.resources.organize_undone
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.BackLabel
import io.github.zimbrel.qorvel.ui.BackStep
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.ScreenAction
import io.github.zimbrel.qorvel.ui.ScreenBody
import io.github.zimbrel.qorvel.ui.Sign
import io.github.zimbrel.qorvel.ui.SignImage
import io.github.zimbrel.qorvel.ui.WidthClass
import io.github.zimbrel.qorvel.ui.live.ListEdits
import io.github.zimbrel.qorvel.ui.live.MainEntry
import io.github.zimbrel.qorvel.ui.live.MenuPanel
import io.github.zimbrel.qorvel.ui.live.MenuSheet
import io.github.zimbrel.qorvel.ui.live.ToldLine
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.providerName
import io.github.zimbrel.qorvel.ui.rememberWindowSizeClass
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** The movies and the series where they share an entry of the menu: the one [selected], and what goes to the other. */
class TitlesTabs(internal val selected: MainEntry, internal val onSelect: (MainEntry) -> Unit)

/**
 * The movies: those the viewer began, a row for each category, a category whole, and the sheet of a movie over them, where it plays. The
 * search of the app finds them, there is none here.
 *
 * @param playing what plays, and what opens a movie.
 * @param onAddSource where no source has movies.
 * @param tabs null where the series have an entry of their own.
 */
@Composable
fun MoviesScreen(source: MoviesSource, held: HeldMovies, playing: MoviePlaying, onAddSource: () -> Unit, modifier: Modifier = Modifier, tabs: TitlesTabs? = null) {
    LaunchedEffect(source, held) { held.enter() }
    LeaveGone(source, held, held::closeSheet)
    BackStep(held.category != null) { held.closeCategory() }
    BackStep(held.sheet != null) { held.closeSheet() }
    // The one that plays has the screen, wherever the viewer was as it was opened.
    val movie = playing.session?.movie?.takeIf { it.seriesKey == null } ?: held.sheet
    if (movie != null) return key(movie) { MovieSheet(source, movie, playing, onClose = held::closeSheet, modifier) }
    Catalogue(source, held, onAddSource, modifier, tabs)
}

/** The sheet and the category of a source that is there no more close, the sheet by [onClose]. */
@Composable
internal fun LeaveGone(source: MoviesSource, held: HeldMovies, onClose: () -> Unit) {
    val close by rememberUpdatedState(onClose)
    LaunchedEffect(source, held.sheet, held.category) {
        source.sources.collect { kept ->
            if (held.category?.let { it.sourceId !in kept } == true) held.closeCategory()
            if (held.sheet?.let { it.sourceId !in kept } == true) close()
        }
    }
}

/** What a [source] has, whose titles open their sheet in [held]. */
@Composable
internal fun Catalogue(source: MoviesSource, held: HeldMovies, onAddSource: () -> Unit, modifier: Modifier, tabs: TitlesTabs?) = Column(modifier.fillMaxSize()) {
    var tries by remember { mutableIntStateOf(0) }
    val shown by produceState(held.shown, source, tries) { source.shown.collect { value = it; held.shown = it } }
    LaunchedEffect(source, held) { source.sorting?.shown?.collect(held::follow) }
    val sort = held.sort.takeIf { source.sorting != null }
    when (val category = held.category) {
        null -> Rows(source, held, shown, sort, onRetry = { tries++ }, onAddSource, tabs)
        else -> Whole(source, held, category, sort, shown?.replaced ?: 0)
    }
}

@Composable
private fun Tabs(tabs: TitlesTabs) = Row(Modifier.selectableGroup().padding(horizontal = 8.dp)) {
    for (entry in listOf(MainEntry.MOVIES, MainEntry.SERIES)) {
        val isSelected = tabs.selected == entry
        Box(Modifier.heightIn(min = 48.dp).selectable(isSelected, role = Role.Tab) { tabs.onSelect(entry) }.padding(horizontal = 10.dp), Alignment.Center) {
            BasicText(stringResource(entry.label), style = text(18, if (isSelected) LocalUiAppColors.current.accent else CadranColors.TextSecondary, FontWeight.ExtraBold))
        }
    }
}

/** What a list whose sort is [sort] shows waits for it: read before, it would be read twice. */
private fun MoviesSource.isSortKnown(sort: TitleSort?): Boolean = sorting == null || sort != null

/** What goes above the titles: [tabs], and the sort at the end of the line, or under them where there is no room. */
@Composable
private fun Above(source: MoviesSource, held: HeldMovies, tabs: TitlesTabs?, sort: ShownSort?) {
    if (tabs == null && sort == null) return
    FlowRow(Modifier.fillMaxWidth().padding(end = 6.dp), Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
        tabs?.let { Tabs(it) }
        if (sort != null) Sort(source, held, sort, Modifier.padding(start = 6.dp))
    }
}

@Composable
private fun Sort(source: MoviesSource, held: HeldMovies, sort: ShownSort, modifier: Modifier = Modifier) {
    source.sorting?.let { SortButton(sort, it, held::sortBy, onFailed = { held.taken = TakenOut(null, null) }, modifier) }
}

/** Tells [held] whether the keys are on something in it. */
@Composable
private fun Modifier.tellingFocus(held: HeldMovies): Modifier {
    DisposableEffect(held) { onDispose { held.hasFocus = false } }
    return onFocusChanged { held.hasFocus = it.hasFocus }
}

/** In the middle of the room there is, under the finger where the texts are larger than it. */
@Composable
private fun Message(content: @Composable () -> Unit) = Box(Modifier.fillMaxSize(), Alignment.Center) {
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 16.dp).semantics { liveRegion = LiveRegionMode.Polite },
        Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally,
    ) { content() }
}

@Composable
private fun Rows(source: MoviesSource, held: HeldMovies, shown: MoviesShown?, sort: ShownSort?, onRetry: () -> Unit, onAddSource: () -> Unit, tabs: TitlesTabs?) {
    val begun by produceState(emptyList<BegunTitle>(), source) {
        source.begun.collect {
            // Their row comes above those that are there already: the list would stay on the one it shows first, with it out of sight.
            if (value.isEmpty() && it.isNotEmpty() && held.staysAtStart(held.rows)) held.rows.requestScrollToItem(0)
            value = it
        }
    }
    Above(source, held, tabs, sort.takeIf { shown?.categories?.isNotEmpty() == true })
    val read = shown ?: return Message { ScreenBody(stringResource(LocalTitleWords.current.loading)) }
    if (read.categories.isEmpty()) return Message {
        when (read.notice) {
            MoviesNotice.UNSUPPORTED -> {
                ScreenBody(stringResource(LocalTitleWords.current.unsupported))
                ScreenAction(stringResource(Res.string.app_add_source), onAddSource)
            }
            MoviesNotice.FAILED, MoviesNotice.REST_FAILED -> {
                ScreenBody(stringResource(LocalTitleWords.current.failed))
                ScreenAction(stringResource(Res.string.movies_retry), onRetry)
            }
            MoviesNotice.LOADING, MoviesNotice.COMING -> ScreenBody(stringResource(LocalTitleWords.current.loading))
            MoviesNotice.EMPTY, null -> ScreenBody(stringResource(LocalTitleWords.current.empty))
        }
    }
    val reads = rememberPosterReads(held.rows)
    var asked by remember { mutableStateOf<MovieTitle?>(null) }
    val leave = source.leaveBegun
    if (leave != null) LeaveBegun(held, asked, leave) { asked = null }
    Column {
        LazyColumn(Modifier.weight(1f).fillMaxWidth().tellingFocus(held), held.rows, PaddingValues(bottom = 16.dp)) {
            read.notice?.let { notice ->
                item("notice") {
                    val said = LocalTitleWords.current.let { if (notice == MoviesNotice.COMING) it.moreComing else it.restFailed }
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), Arrangement.spacedBy(6.dp)) {
                        BasicText(stringResource(said), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = text(13, CadranColors.TextSecondary))
                        if (notice != MoviesNotice.COMING) ScreenAction(stringResource(Res.string.movies_retry), onRetry)
                    }
                }
            }
            if (begun.isNotEmpty()) item("begun") {
                RowTitle(stringResource(Res.string.movies_begun), source = null, onAll = null)
                Shelf(held, BEGUN, begun, { it.movie }, { it.resume }, reads, onMenu = if (leave == null) null else ({ asked = it }))
            }
            items(read.categories, key = { "${it.sourceId}/${it.key}" }) { category -> CategoryRow(source, held, category, read, sort?.inUse, reads) }
        }
        Taken(held)
    }
}

/** What a long press on a title that was begun offers, for the one [asked] for: to take it out of them by [leave]. */
@Composable
private fun LeaveBegun(held: HeldMovies, asked: MovieTitle?, leave: suspend (MovieTitle) -> TakeBack?, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val title = asked ?: return
    MenuSheet(onClose) { modifier ->
        MenuPanel(title.title, listOf(stringResource(Res.string.menu_leave_begun, stringResource(Res.string.movies_begun)) to {
            onClose()
            scope.launch { held.taken = leave(title).let { putBack -> TakenOut(title.title.takeIf { putBack != null }, putBack) } }
            Unit
        }), modifier)
    }
}

/** What was taken out of those begun, with the way back, for a while. */
@Composable
private fun Taken(held: HeldMovies) {
    val scope = rememberCoroutineScope()
    val taken = held.taken ?: return
    LaunchedEffect(taken) {
        delay(ListEdits.TOLD_FOR)
        held.taken = null
    }
    val words = when {
        taken.isBack -> stringResource(Res.string.organize_undone)
        taken.title == null -> stringResource(Res.string.organize_failed)
        else -> stringResource(Res.string.organize_group_left, stringResource(Res.string.movies_begun), taken.title)
    }
    ToldLine(words, taken.putBack?.let { putBack -> { held.taken = null; scope.launch { held.taken = putBack().let { TakenOut(null, null, isBack = it) } } } })
}

@Composable
private fun CategoryRow(source: MoviesSource, held: HeldMovies, category: MovieCategory, shown: MoviesShown, sort: TitleSort?, reads: PosterReads) {
    val first = remember(source, category) { held.firstOf(category) }
    val movies by produceState(first, source, category, shown.stored, shown.replaced, sort) {
        if (!source.isSortKnown(sort)) return@produceState
        val read = source.inCategory(category, IN_ROW, sort)
        held.keepFirst(category, read)
        // The one in sight went elsewhere: the row is not to follow it there. Nor are those that came before it to be out of sight.
        val row = held.row(category)
        if (held.isSortedAnew(category, sort) || held.staysAtStart(row)) row.requestScrollToItem(0)
        value = read
    }
    val its = movies
    // Nothing of it is shown: neither is its name.
    if (its != null && its.isEmpty()) return
    Column {
        RowTitle(category.shownName(), category.source, onAll = { held.openCategory(category) })
        if (its == null) Box(Modifier.heightIn(min = cardWidth() * 1.5f)) else Shelf(held, category, its, { it }, { null }, reads)
    }
}

@Composable
private fun <T> Shelf(
    held: HeldMovies, key: Any, all: List<T>, movieOf: (T) -> MovieTitle, resumeOf: (T) -> MovieResume?, reads: PosterReads, onMenu: ((MovieTitle) -> Unit)? = null,
) {
    val scroll = held.row(key)
    val width = cardWidth()
    LazyRow(state = scroll, contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(all, key = { movieOf(it).let { movie -> "${movie.sourceId}/${movie.entry.key}" } }) { one ->
            MovieCard(movieOf(one), width, reads, { held.open(movieOf(one)) }, Modifier.width(width), resumeOf(one), scroll, onMenu?.let { menu -> { menu(movieOf(one)) } })
        }
    }
}

@Composable
private fun MovieCategory.shownName(): String = name?.let { providerName(it) } ?: stringResource(Res.string.movies_uncategorised)

/** The name of a row, which leads to all of it by [onAll]. */
@Composable
private fun RowTitle(name: String, source: String?, onAll: (() -> Unit)?) {
    val all = stringResource(LocalTitleWords.current.show)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).then(if (onAll == null) Modifier else Modifier.clickable(onClickLabel = all, role = Role.Button, onClick = onAll))
            .semantics(mergeDescendants = true) { heading() }.padding(horizontal = 16.dp, vertical = 6.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            BasicText(name, style = text(16, CadranColors.Text, FontWeight.ExtraBold), maxLines = 2, overflow = TextOverflow.Ellipsis)
            source?.let { BasicText(providerName(it), style = text(12, CadranColors.TextSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        if (onAll != null) SignImage(Sign.NEXT, LocalUiAppColors.current.accent, 20.sp)
    }
}

/** A category whole, under its name and the way back. */
@Composable
private fun Whole(source: MoviesSource, held: HeldMovies, category: MovieCategory, sort: ShownSort?, replaced: Int) {
    val movies by produceState<List<MovieTitle>?>(null, source, category, sort?.inUse, replaced) {
        if (!source.isSortKnown(sort?.inUse)) return@produceState
        val read = source.inCategory(category, null, sort?.inUse)
        if (held.isSortedAnew(GRID, sort?.inUse) || held.staysAtStart(held.grid)) held.grid.requestScrollToItem(0)
        value = read
    }
    Row(Modifier.fillMaxWidth().padding(end = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { held.closeCategory() }.padding(horizontal = 16.dp), Alignment.Center) { BackLabel() }
        BasicText(category.shownName(), Modifier.weight(1f).semantics { heading() }, style = text(17, CadranColors.Text, FontWeight.ExtraBold), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    if (sort != null && movies?.isEmpty() != true) Sort(source, held, sort, Modifier.padding(horizontal = 6.dp))
    val all = movies ?: return Message { ScreenBody(stringResource(LocalTitleWords.current.loading)) }
    if (all.isEmpty()) return Message { ScreenBody(stringResource(LocalTitleWords.current.listEmpty)) }
    Column {
        MovieGrid(all, held.grid, held::open, Modifier.weight(1f).tellingFocus(held))
        Taken(held)
    }
}

@Composable
private fun MovieGrid(movies: List<MovieTitle>, scroll: LazyGridState, onOpen: (MovieTitle) -> Unit, modifier: Modifier = Modifier) {
    val reads = rememberPosterReads(scroll)
    val least = SMALLEST_CARD * textRoom()
    LazyVerticalGrid(
        GridCells.Adaptive(least), modifier.fillMaxSize(), scroll, PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(movies, key = { "${it.sourceId}/${it.entry.key}" }) { movie -> MovieCard(movie, cardWidth(), reads, { onOpen(movie) }) }
    }
}

/** The larger the texts, the wider the cards: a title keeps its words whole. */
@Composable
private fun textRoom(): Float = LocalDensity.current.fontScale.coerceIn(1f, 1.6f)

@Composable
private fun cardWidth(): Dp = (if (rememberWindowSizeClass().width == WidthClass.COMPACT) 112.dp else 132.dp) * textRoom()

private const val BEGUN = "begun"
private const val GRID = "grid"

/** More than a row shows at once: the others are in the whole category. */
private const val IN_ROW = 20
private val SMALLEST_CARD = 100.dp
