package io.github.zimbrel.qorvel.ui.movies

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.app_add_source
import io.github.zimbrel.qorvel.resources.movies_begun
import io.github.zimbrel.qorvel.resources.movies_empty
import io.github.zimbrel.qorvel.resources.movies_failed
import io.github.zimbrel.qorvel.resources.movies_list_empty
import io.github.zimbrel.qorvel.resources.movies_loading
import io.github.zimbrel.qorvel.resources.movies_more_coming
import io.github.zimbrel.qorvel.resources.movies_rest_failed
import io.github.zimbrel.qorvel.resources.movies_retry
import io.github.zimbrel.qorvel.resources.movies_show
import io.github.zimbrel.qorvel.resources.movies_uncategorised
import io.github.zimbrel.qorvel.resources.movies_unsupported
import io.github.zimbrel.qorvel.resources.nav_later
import io.github.zimbrel.qorvel.resources.rail_movies
import io.github.zimbrel.qorvel.resources.rail_series
import io.github.zimbrel.qorvel.resources.search_label
import io.github.zimbrel.qorvel.resources.search_movies_unread
import io.github.zimbrel.qorvel.resources.search_none
import io.github.zimbrel.qorvel.resources.settings_clear_recent_confirm
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.BackLabel
import io.github.zimbrel.qorvel.ui.BackStep
import io.github.zimbrel.qorvel.ui.HeightClass
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.ScreenAction
import io.github.zimbrel.qorvel.ui.ScreenBody
import io.github.zimbrel.qorvel.ui.ScreenTitle
import io.github.zimbrel.qorvel.ui.Sign
import io.github.zimbrel.qorvel.ui.SignImage
import io.github.zimbrel.qorvel.ui.WidthClass
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.providerName
import io.github.zimbrel.qorvel.ui.rememberWindowSizeClass
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import org.jetbrains.compose.resources.stringResource

/**
 * The movies: those the viewer began, a row for each category, a category whole, what a title finds, and the sheet of a movie over them,
 * where it plays. The series have their place beside them, for later.
 *
 * @param playing what plays, and what opens a movie.
 * @param onAddSource where no source has movies.
 */
@Composable
fun MoviesScreen(source: MoviesSource, held: HeldMovies, playing: MoviePlaying, onAddSource: () -> Unit, modifier: Modifier = Modifier) {
    BackStep(held.category != null) { held.category = null }
    BackStep(held.text.text.isNotEmpty() && held.tab == TitlesTab.MOVIES) { held.text.clearText() }
    BackStep(held.sheet != null) { held.closeSheet() }
    // The one that plays has the screen, wherever the viewer was as it was opened.
    val movie = playing.session?.movie ?: held.sheet
    if (movie != null) return key(movie) { MovieSheet(source, movie, playing, onClose = held::closeSheet, modifier) }
    Column(modifier.fillMaxSize()) {
        when (val category = held.category) {
            null -> {
                val isShort = rememberWindowSizeClass().height == HeightClass.SHORT
                // On its side a phone has no height for both.
                if (isShort) Row(verticalAlignment = Alignment.CenterVertically) {
                    Tabs(held)
                    if (held.tab == TitlesTab.MOVIES) TitleText(held.text, Modifier.weight(1f))
                } else {
                    Tabs(held)
                    if (held.tab == TitlesTab.MOVIES) TitleText(held.text)
                }
                if (held.tab == TitlesTab.SERIES) Later() else Browsed(source, held, onAddSource)
            }
            else -> Whole(source, held, category)
        }
    }
}

@Composable
private fun Tabs(held: HeldMovies) = Row(Modifier.selectableGroup().padding(horizontal = 8.dp)) {
    for ((tab, label) in listOf(TitlesTab.MOVIES to Res.string.rail_movies, TitlesTab.SERIES to Res.string.rail_series)) {
        val isSelected = held.tab == tab
        Box(Modifier.heightIn(min = 48.dp).selectable(isSelected, role = Role.Tab) { held.tab = tab }.padding(horizontal = 10.dp), Alignment.Center) {
            BasicText(stringResource(label), style = text(18, if (isSelected) LocalUiAppColors.current.accent else CadranColors.TextSecondary, FontWeight.ExtraBold))
        }
    }
}

@Composable
private fun Later() = Message {
    ScreenTitle(stringResource(Res.string.rail_series))
    ScreenBody(stringResource(Res.string.nav_later))
}

/** In the middle of the room there is, under the finger where the texts are larger than it. */
@Composable
private fun Message(content: @Composable () -> Unit) = Box(Modifier.fillMaxSize(), Alignment.Center) {
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 16.dp).semantics { liveRegion = LiveRegionMode.Polite },
        Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally,
    ) { content() }
}

/** What the text finds, or the rows. */
@Composable
private fun Browsed(source: MoviesSource, held: HeldMovies, onAddSource: () -> Unit) {
    val find = remember(source) { source.finder() }
    LaunchedEffect(source, held) {
        snapshotFlow { held.text.text.toString() }.collectLatest { typed ->
            val query = SearchQuery.of(typed)?.takeIf { it.words.sumOf(String::length) >= SHORTEST }
            if (query != null) delay(RESTS_AFTER)
            val found = query?.let { find(it, MOST_FOUND) }
            // Back from a sheet, what is found is the same: it stays where it was.
            if (found != held.found) held.finds.requestScrollToItem(0)
            held.found = found
        }
    }
    val found = held.found
    if (found == null || held.text.text.isEmpty()) return Rows(source, held, onAddSource)
    if (found.movies.isEmpty()) return Message { ScreenBody(stringResource(if (found.isRead) Res.string.search_none else Res.string.search_movies_unread)) }
    MovieGrid(found.movies, held.finds, held::open)
}

@Composable
private fun Rows(source: MoviesSource, held: HeldMovies, onAddSource: () -> Unit) {
    var tries by remember { mutableIntStateOf(0) }
    val shown by produceState(held.shown, source, tries) { source.shown.collect { value = it; held.shown = it } }
    val begun by produceState(emptyList<BegunTitle>(), source) { source.begun.collect { value = it } }
    val read = shown ?: return Message { ScreenBody(stringResource(Res.string.movies_loading)) }
    if (read.categories.isEmpty()) return Message {
        when (read.notice) {
            MoviesNotice.UNSUPPORTED -> {
                ScreenBody(stringResource(Res.string.movies_unsupported))
                ScreenAction(stringResource(Res.string.app_add_source), onAddSource)
            }
            MoviesNotice.FAILED, MoviesNotice.REST_FAILED -> {
                ScreenBody(stringResource(Res.string.movies_failed))
                ScreenAction(stringResource(Res.string.movies_retry)) { tries++ }
            }
            MoviesNotice.LOADING, MoviesNotice.COMING -> ScreenBody(stringResource(Res.string.movies_loading))
            MoviesNotice.EMPTY, null -> ScreenBody(stringResource(Res.string.movies_empty))
        }
    }
    val reads = rememberPosterReads(held.rows)
    LazyColumn(Modifier.fillMaxSize(), held.rows, PaddingValues(bottom = 16.dp)) {
        read.notice?.let { notice ->
            item("notice") {
                val said = if (notice == MoviesNotice.COMING) Res.string.movies_more_coming else Res.string.movies_rest_failed
                Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), Arrangement.spacedBy(6.dp)) {
                    BasicText(stringResource(said), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = text(13, CadranColors.TextSecondary))
                    if (notice != MoviesNotice.COMING) ScreenAction(stringResource(Res.string.movies_retry)) { tries++ }
                }
            }
        }
        if (begun.isNotEmpty()) item("begun") {
            RowTitle(stringResource(Res.string.movies_begun), source = null, onAll = null)
            Shelf(held, BEGUN, begun, { it.movie }, { it.resume }, reads)
        }
        items(read.categories, key = { "${it.sourceId}/${it.key}" }) { category -> CategoryRow(source, held, category, read.stored, reads) }
    }
}

@Composable
private fun CategoryRow(source: MoviesSource, held: HeldMovies, category: MovieCategory, stored: Int, reads: PosterReads) {
    val first = remember(source, category) { held.firstOf(category) }
    val movies by produceState(first, source, category, stored) { value = source.inCategory(category, IN_ROW).also { held.keepFirst(category, it) } }
    val its = movies
    // Nothing of it is shown: neither is its name.
    if (its != null && its.isEmpty()) return
    Column {
        RowTitle(category.shownName(), category.source, onAll = { held.openCategory(category) })
        if (its == null) Box(Modifier.heightIn(min = cardWidth() * 1.5f)) else Shelf(held, category, its, { it }, { null }, reads)
    }
}

@Composable
private fun <T> Shelf(held: HeldMovies, key: Any, all: List<T>, movieOf: (T) -> MovieTitle, resumeOf: (T) -> MovieResume?, reads: PosterReads) {
    val scroll = held.row(key)
    val width = cardWidth()
    LazyRow(state = scroll, contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(all, key = { movieOf(it).let { movie -> "${movie.sourceId}/${movie.entry.key}" } }) { one ->
            MovieCard(movieOf(one), width, reads, { held.open(movieOf(one)) }, Modifier.width(width), resumeOf(one), scroll)
        }
    }
}

@Composable
private fun MovieCategory.shownName(): String = name?.let { providerName(it) } ?: stringResource(Res.string.movies_uncategorised)

/** The name of a row, which leads to all of it by [onAll]. */
@Composable
private fun RowTitle(name: String, source: String?, onAll: (() -> Unit)?) {
    val all = stringResource(Res.string.movies_show)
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
private fun Whole(source: MoviesSource, held: HeldMovies, category: MovieCategory) {
    val movies by produceState<List<MovieTitle>?>(null, source, category) { value = source.inCategory(category, null) }
    Row(Modifier.fillMaxWidth().padding(end = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { held.category = null }.padding(horizontal = 16.dp), Alignment.Center) { BackLabel() }
        BasicText(category.shownName(), Modifier.weight(1f).semantics { heading() }, style = text(17, CadranColors.Text, FontWeight.ExtraBold), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    val all = movies ?: return Message { ScreenBody(stringResource(Res.string.movies_loading)) }
    if (all.isEmpty()) return Message { ScreenBody(stringResource(Res.string.movies_list_empty)) }
    MovieGrid(all, held.grid, held::open)
}

@Composable
private fun MovieGrid(movies: List<MovieTitle>, scroll: LazyGridState, onOpen: (MovieTitle) -> Unit) {
    val reads = rememberPosterReads(scroll)
    val least = SMALLEST_CARD * textRoom()
    LazyVerticalGrid(
        GridCells.Adaptive(least), Modifier.fillMaxSize(), scroll, PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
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

/** The title to look for. It asks for no keyboard by itself: the rows are what the viewer comes for. */
@Composable
private fun TitleText(text: TextFieldState, modifier: Modifier = Modifier) {
    val label = stringResource(Res.string.search_label)
    val keyboard = LocalSoftwareKeyboardController.current
    val shape = RoundedCornerShape(12.dp)
    Row(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            state = text,
            modifier = Modifier.weight(1f).semantics { contentDescription = label },
            lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = text(16, CadranColors.Text),
            cursorBrush = SolidColor(LocalUiAppColors.current.accent),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
            onKeyboardAction = { keyboard?.hide() },
            decorator = { field ->
                Box(Modifier.heightIn(min = 48.dp).background(CadranColors.Surface, shape).border(1.dp, CadranColors.HairlineStrong, shape).padding(horizontal = 14.dp), Alignment.CenterStart) {
                    if (text.text.isEmpty()) BasicText(label, Modifier.clearAndSetSemantics {}, style = text(16, CadranColors.TextSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    field()
                }
            },
        )
        if (text.text.isNotEmpty()) {
            val clear = stringResource(Res.string.settings_clear_recent_confirm)
            Box(Modifier.size(48.dp).clickable(role = Role.Button) { text.clearText() }.semantics { contentDescription = clear }, Alignment.Center) {
                SignImage(Sign.CLEAR, CadranColors.TextSecondary, 20.sp)
            }
        }
    }
}

private const val BEGUN = "begun"

/** More than a row shows at once: the others are in the whole category. */
private const val IN_ROW = 20
private const val MOST_FOUND = 60

/** The letters below which everything would answer. */
private const val SHORTEST = 2
private val SMALLEST_CARD = 100.dp

/** Between two letters nothing is looked for. */
private val RESTS_AFTER = 300.milliseconds
