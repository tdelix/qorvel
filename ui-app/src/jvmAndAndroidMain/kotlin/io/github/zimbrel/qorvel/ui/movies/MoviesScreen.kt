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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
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
import io.github.zimbrel.qorvel.resources.categories_all_hidden
import io.github.zimbrel.qorvel.resources.hidden_items_title
import io.github.zimbrel.qorvel.resources.movies_begun
import io.github.zimbrel.qorvel.resources.movies_retry
import io.github.zimbrel.qorvel.resources.movies_uncategorised
import io.github.zimbrel.qorvel.resources.organize_failed
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.BackLabel
import io.github.zimbrel.qorvel.ui.BackStep
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.ScreenAction
import io.github.zimbrel.qorvel.ui.ScreenBody
import io.github.zimbrel.qorvel.ui.Sign
import io.github.zimbrel.qorvel.ui.SignImage
import io.github.zimbrel.qorvel.ui.WidthClass
import io.github.zimbrel.qorvel.ui.keys.MousePress
import io.github.zimbrel.qorvel.ui.live.ListEditing
import io.github.zimbrel.qorvel.ui.live.MainEntry
import io.github.zimbrel.qorvel.ui.live.MenuButton
import io.github.zimbrel.qorvel.ui.live.menuLabel
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.live.touched
import io.github.zimbrel.qorvel.ui.providerName
import io.github.zimbrel.qorvel.ui.rememberWindowSizeClass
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
 * @param editing shows again the categories that were hidden, null where that is not offered.
 */
@Composable
fun MoviesScreen(source: MoviesSource, held: HeldMovies, playing: MoviePlaying, onAddSource: () -> Unit, modifier: Modifier = Modifier, tabs: TitlesTabs? = null, editing: ListEditing? = null) {
    LaunchedEffect(source, held) { held.enter() }
    LeaveGone(source, held, held::closeSheet)
    val press = remember { MousePress() }
    val gestures = rememberTitleGestures(source, held, press)
    CatalogueSteps(held)
    BackStep(held.sheet != null) { held.closeSheet() }
    // The one that plays has the screen, wherever the viewer was as it was opened.
    val movie = playing.session?.movie?.takeIf { it.seriesKey == null } ?: held.sheet
    WithGestures(gestures, held, press, isToldShown = playing.session == null, modifier) { m ->
        if (movie != null) key(movie) { MovieSheet(source, movie, playing, onClose = held::closeSheet, gestures, m) }
        else Catalogue(source, held, gestures, editing, onAddSource, m, tabs)
    }
}

/** What the viewer does with the titles of [source], in what [held] keeps of the screen. */
@Composable
internal fun rememberTitleGestures(source: MoviesSource, held: HeldMovies, press: MousePress): TitleGestures = rememberTitleGestures(
    source.lists, source.leaveBegun, held.told, press, onEnded = held::endGestures, onComing = held::showWhatComesAbove, onMade = held::openOwn, onDeparture = held::endArranging,
)

/** Back goes out of what is over the rows, the last opened first. */
@Composable
internal fun CatalogueSteps(held: HeldMovies) {
    BackStep(held.category != null) { held.closeCategory() }
    BackStep(held.ownLine != null) { held.closeOwn() }
    BackStep(held.isArranging) { if (held.move != null) held.move = null else held.leaving.leave { held.ticks = null } }
    BackStep(held.showsHidden) { held.showsHidden = false }
}

/** [content] over what came of the last gesture, and under what the [gestures] ask. It is not told under what plays. */
@Composable
internal fun WithGestures(gestures: TitleGestures, held: HeldMovies, press: MousePress, isToldShown: Boolean, modifier: Modifier, content: @Composable (Modifier) -> Unit) {
    Column(press.noted(modifier.fillMaxSize())) {
        content(Modifier.weight(1f))
        Told(held.told, gestures, isToldShown)
    }
    gestures.Content()
}

/** The sheet, the category and what is arranged of a source that is there no more close, the sheet by [onClose]. */
@Composable
internal fun LeaveGone(source: MoviesSource, held: HeldMovies, onClose: () -> Unit) {
    val close by rememberUpdatedState(onClose)
    LaunchedEffect(source, held.sheet, held.category, held.isArranging) {
        source.sources.collect { kept ->
            if (held.category?.let { it.sourceId !in kept } == true) held.closeCategory()
            if (held.arrangesNoneOf(kept)) held.endArranging()
            if (held.sheet?.let { it.sourceId !in kept } == true) close()
        }
    }
}

/** What a [source] has, whose titles open their sheet in [held]. */
@Composable
internal fun Catalogue(source: MoviesSource, held: HeldMovies, gestures: TitleGestures, editing: ListEditing?, onAddSource: () -> Unit, modifier: Modifier, tabs: TitlesTabs?) = Column(modifier.fillMaxSize()) {
    var tries by remember { mutableIntStateOf(0) }
    val shown by produceState(held.shown, source, tries) {
        source.shown.collect {
            if (value?.notice == null && it.notice != null) held.showWhatComesAbove()
            value = it
            held.shown = it
        }
    }
    LaunchedEffect(source, held) { source.sorting?.shown?.collect(held::follow) }
    val sort = held.sort.takeIf { source.sorting != null }
    val names by source.names.collectAsState(emptyMap())
    val categories = remember(source, held, gestures, editing != null) { CategoryGestures(source, held, gestures, hasHidden = editing != null) }
    val own = held.ownLine
    val category = held.category
    when {
        editing != null && held.showsHidden && gestures.isOffered -> HiddenCategories(editing, names) { held.showsHidden = false }
        held.isArranging && gestures.isOffered -> Arranging(held, categories, gestures, shown?.categories.orEmpty())
        own != null -> OwnPage(held, own, gestures, names)
        category != null -> Whole(source, held, category, sort, shown?.replaced ?: 0, gestures)
        else -> {
            Rows(source, held, shown, sort, gestures, categories, onHidden = { held.showsHidden = true }.takeIf { editing != null }, onRetry = { tries++ }, onAddSource, tabs)
            categories.Content(shown?.categories.orEmpty())
        }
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
    source.sorting?.let { SortButton(sort, it, held::sortBy, onFailed = { held.told.value = TitleTold { stringResource(Res.string.organize_failed) } }, modifier) }
}

/** Tells [held] whether the keys are on something in it. */
@Composable
private fun Modifier.tellingFocus(held: HeldMovies): Modifier {
    DisposableEffect(held) { onDispose { held.hasFocus = false } }
    return onFocusChanged { held.hasFocus = it.hasFocus }
}

/** In the middle of the room there is, under the finger where the texts are larger than it. */
@Composable
internal fun Message(content: @Composable () -> Unit) = Box(Modifier.fillMaxSize(), Alignment.Center) {
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 16.dp).semantics { liveRegion = LiveRegionMode.Polite },
        Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally,
    ) { content() }
}

@Composable
private fun Rows(
    source: MoviesSource, held: HeldMovies, shown: MoviesShown?, sort: ShownSort?, gestures: TitleGestures, categories: CategoryGestures, onHidden: (() -> Unit)?, onRetry: () -> Unit, onAddSource: () -> Unit,
    tabs: TitlesTabs?,
) {
    val begun by produceState(emptyList<BegunTitle>(), source) {
        source.begun.collect {
            if (value.isEmpty() && it.isNotEmpty()) held.showWhatComesAbove()
            value = it
        }
    }
    Above(source, held, tabs, sort.takeIf { shown?.categories?.isNotEmpty() == true })
    val read = shown ?: return Message { ScreenBody(stringResource(LocalTitleWords.current.loading)) }
    // Asked of every source once the lists are read: a viewer who has none hides nothing.
    val isEmpty = read.categories.isEmpty() && (read.notice == null || read.notice == MoviesNotice.EMPTY)
    val isAllHidden by key(source, read, gestures.isOffered) {
        produceState(if (isEmpty && gestures.isOffered) null else false) { if (value == null) value = source.hidesSome() }
    }
    if (isEmpty && isAllHidden == null) return Message { ScreenBody(stringResource(LocalTitleWords.current.loading)) }
    if (read.categories.isEmpty() && isAllHidden != true) return Message {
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
    LazyColumn(Modifier.fillMaxSize().tellingFocus(held), held.rows, PaddingValues(bottom = 16.dp)) {
        read.notice?.takeIf { it != MoviesNotice.EMPTY }?.let { notice ->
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
            Shelf(held, BEGUN, begun, { it.movie }, { it.resume }, reads, onMenu = { gestures.menuOf(it, isBegun = true) })
        }
        gestures.own?.let { own -> item("own") { OwnRow(held, own, gestures) } }
        if (read.categories.isEmpty()) item("hidden") { AllHidden(onHidden) }
        items(read.categories, key = { "${it.sourceId}/${it.key}" }) { category -> CategoryRow(source, held, category, read, sort?.inUse, reads, gestures, categories.menuOf(category)) }
    }
}

/** The viewer hid every category: it says so, and leads to them where that can be. */
@Composable
private fun AllHidden(onHidden: (() -> Unit)?) = Column(
    Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 24.dp).semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally,
) {
    val hidden = stringResource(Res.string.hidden_items_title)
    ScreenBody(stringResource(Res.string.categories_all_hidden, hidden))
    onHidden?.let { ScreenAction(hidden, it) }
}

@Composable
private fun CategoryRow(source: MoviesSource, held: HeldMovies, category: MovieCategory, shown: MoviesShown, sort: TitleSort?, reads: PosterReads, gestures: TitleGestures, onMenu: (() -> Unit)?) {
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
        RowTitle(category.shownName(), category.source, onAll = { held.openCategory(category) }, onMenu)
        if (its == null) Box(Modifier.heightIn(min = cardWidth() * 1.5f)) else Shelf(held, category, its, { it }, { null }, reads, onMenu = { gestures.menuOf(it) })
    }
}

@Composable
private fun <T> Shelf(
    held: HeldMovies, key: Any, all: List<T>, movieOf: (T) -> MovieTitle, resumeOf: (T) -> MovieResume?, reads: PosterReads, onMenu: (MovieTitle) -> (() -> Unit)?,
) {
    val scroll = held.row(key)
    val width = cardWidth()
    LazyRow(state = scroll, contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(all, key = { movieOf(it).let { movie -> "${movie.sourceId}/${movie.entry.key}" } }) { one ->
            MovieCard(movieOf(one), width, reads, { held.open(movieOf(one)) }, Modifier.width(width), resumeOf(one), scroll, onMenu(movieOf(one)))
        }
    }
}

@Composable
private fun MovieCategory.shownName(): String = name?.let { providerName(it) } ?: stringResource(Res.string.movies_uncategorised)

/** The name of a row, which leads to all of it by [onAll], and has the menu [onMenu] opens. */
@Composable
private fun RowTitle(name: String, source: String?, onAll: (() -> Unit)?, onMenu: (() -> Unit)? = null) {
    val all = stringResource(LocalTitleWords.current.show)
    // What opens the menu is as high as the row by itself.
    val around = if (onMenu == null) 6.dp else 0.dp
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).then(if (onAll == null) Modifier else Modifier.touched(onMenu, onMenu?.let { menuLabel(name) }, all, onAll))
            .semantics(mergeDescendants = true) { heading() }.padding(start = 16.dp, top = around, end = if (onMenu == null) 16.dp else 4.dp, bottom = around),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 6.dp - around)) {
            BasicText(name, style = text(16, CadranColors.Text, FontWeight.ExtraBold), maxLines = 2, overflow = TextOverflow.Ellipsis)
            source?.let { BasicText(providerName(it), style = text(12, CadranColors.TextSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        if (onAll != null) SignImage(Sign.NEXT, LocalUiAppColors.current.accent, 20.sp)
        onMenu?.let { MenuButton(menuLabel(name), it) }
    }
}

/** A category whole, under its name and the way back. */
@Composable
private fun Whole(source: MoviesSource, held: HeldMovies, category: MovieCategory, sort: ShownSort?, replaced: Int, gestures: TitleGestures) {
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
    MovieGrid(all, held.grid, held::open, Modifier.tellingFocus(held), onMenu = { gestures.menuOf(it) })
}

/** All the [movies], each with the name of its source where [names] has it. */
@Composable
internal fun MovieGrid(
    movies: List<MovieTitle>, scroll: LazyGridState, onOpen: (MovieTitle) -> Unit, modifier: Modifier = Modifier, onMenu: (MovieTitle) -> (() -> Unit)?, names: Map<String, String> = emptyMap(),
) {
    val reads = rememberPosterReads(scroll)
    val least = SMALLEST_CARD * textRoom()
    LazyVerticalGrid(
        GridCells.Adaptive(least), modifier.fillMaxSize(), scroll, PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(movies, key = { "${it.sourceId}/${it.entry.key}" }) { movie -> MovieCard(movie, cardWidth(), reads, { onOpen(movie) }, onMenu = onMenu(movie), source = names[movie.sourceId]) }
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
