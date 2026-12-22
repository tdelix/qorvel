package io.github.zimbrel.qorvel.tv.movies

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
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
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.movies_count
import io.github.zimbrel.qorvel.resources.movies_help
import io.github.zimbrel.qorvel.resources.movies_list_empty
import io.github.zimbrel.qorvel.resources.movies_list_help
import io.github.zimbrel.qorvel.resources.movies_loading
import io.github.zimbrel.qorvel.resources.movies_more_arrived
import io.github.zimbrel.qorvel.resources.movies_more_coming
import io.github.zimbrel.qorvel.resources.movies_not_found
import io.github.zimbrel.qorvel.resources.movies_rest_failed
import io.github.zimbrel.qorvel.resources.movies_results
import io.github.zimbrel.qorvel.resources.movies_search
import io.github.zimbrel.qorvel.resources.movies_show
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.ui.LINES_TOP
import io.github.zimbrel.qorvel.tv.ui.RemoteTextField
import io.github.zimbrel.qorvel.tv.ui.ScreenLine
import io.github.zimbrel.qorvel.tv.ui.helpWithArrows
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** The categories, and beside them the movies of the one the remote is on, or the card of one movie. */
@Composable
internal fun Browsing(
    categories: List<MovieCategory>,
    catalogue: CatalogueState,
    source: MoviesSource,
    level: RenderLevel,
    place: MoviesPlace,
    hasRemote: Boolean,
    onPlay: (MovieEntry, Long) -> Unit,
) {
    val text = remember { TextFieldState() }
    val inCategories = remember { FocusRequester() }
    val inMovies = remember { FocusRequester() }
    val onCard = remember { FocusRequester() }
    val onSearch = remember { FocusRequester() }
    // Read before the rail goes: with its focus gone, the remote may be put anywhere for an instant.
    val isBackOnSearch = remember(hasRemote, place.level) { place.isOnSearch }
    val backOn = remember(hasRemote, place.level, categories) { categories.indexOf(place.line).coerceAtLeast(0) }
    LaunchedEffect(place, categories) { if (place.asked == null) place.asked = Asked.Category(categories[backOn]) }
    ReadMovies(source, place)

    val loader by produceState<LogoLoader?>(null, source, level) { value = source.posters.loader() }
    val posters = remember(loader, source, place) { PosterReads(loader, source.posters, place.seenPosters, place.rest) }

    val categoryLines = rememberLazyListState((backOn - LINES_ABOVE).coerceAtLeast(0))
    val shown = place.shown
    val wall = remember(shown?.of) { Snapshot.withoutReadObservation { place.wallOf(shown) } }
    // Read as the remote is to come in, and not as it goes from one to the next.
    val entry = remember(shown, place.level, hasRemote) { Snapshot.withoutReadObservation { shown.indexOf(place.movie) } }
    // The remote goes where the level says; the line it left is the one it comes back to.
    LaunchedEffect(place.level, shown?.of.takeIf { place.level == MoviesLevel.MOVIES && shown?.movies?.isNotEmpty() == true }, hasRemote) {
        if (!hasRemote) {
            place.isArrowDown = false
            place.rest.release()
            return@LaunchedEffect
        }
        when (place.level) {
            MoviesLevel.CATEGORIES -> if (isBackOnSearch) onSearch.requestFocus() else inCategories.requestOn(categoryLines, backOn)
            MoviesLevel.MOVIES -> if (shown?.movies?.isNotEmpty() == true) inMovies.requestOn(wall, entry)
            MoviesLevel.CARD -> Unit
        }
    }
    val movie = if (place.level == MoviesLevel.CARD) place.movie else null
    if (movie != null) {
        Card(movie, source, categories.firstOrNull { !it.isBegun && it.key == movie.categoryKey }, posters, level, onCard, onPlay)
        return
    }
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.padding(start = 18.dp, top = LINES_TOP).width(250.dp).fillMaxHeight().leftBySidesAlone(), Arrangement.spacedBy(6.dp)) {
            RemoteTextField(
                text, stringResource(Res.string.movies_search), onUp = { true }, onDown = { false },
                onAction = {
                    val asked = text.text.toString().trim()
                    if (asked.isNotEmpty()) place.enter(Asked.Search(asked))
                },
                keyboard = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
                modifier = Modifier.focusRequester(onSearch).onFocusChanged { if (it.isFocused) place.isOnSearch = true },
            )
            CategoryLines(categories, categoryLines, place, level, hasRemote, inCategories, backOn) { category ->
                text.edit { replace(0, length, "") }
                place.enter(Asked.Category(category))
            }
        }
        Movies(catalogue, place, wall, posters, level, hasRemote, entry, inMovies, Modifier.weight(1f).padding(start = 25.dp)) {
            place.movie = it
            place.level = MoviesLevel.CARD
        }
    }
}

/** The focus goes to the line [index] of [lines], which is there first. */
private suspend fun FocusRequester.requestOn(lines: LazyListState, index: Int) {
    fun isThere() = lines.layoutInfo.visibleItemsInfo.any { it.index == index }
    // Not laid out yet, it comes with it.
    snapshotFlow { lines.layoutInfo.totalItemsCount }.first { it > index }
    if (!isThere()) lines.scrollToItem((index - LINES_ABOVE).coerceAtLeast(0))
    snapshotFlow { isThere() }.first { it }
    requestFocus()
}

/**
 * Reads what [place] asks for. Beside the categories, once the remote rests on one: nothing is read for those that go by, and the movies of
 * a catalogue that fills are looked at again from time to time, the first ones alone. In the list, all of them, once: it does not move under
 * the remote.
 */
@Composable
private fun ReadMovies(source: MoviesSource, place: MoviesPlace) {
    val isIn = place.level != MoviesLevel.CATEGORIES
    val asked = place.asked ?: return
    LaunchedEffect(source, place, asked, isIn) {
        suspend fun read(onlyFirst: Boolean) {
            val stored = place.catalogue?.stored ?: 0
            when {
                asked is Asked.Category && asked.category.isBegun -> place.list = MovieList(asked, place.begun.orEmpty().take(BEGUN_SHOWN).map { it.movie }, isWhole = true, stored)
                asked is Asked.Category -> source.inCategory(asked.category.key, onlyFirst).collect { place.list = MovieList(asked, it.movies, it.isWhole, stored) }
                asked is Asked.Search -> place.list = MovieList(asked, source.search(asked.text), isWhole = true, stored)
            }
        }
        if (isIn) {
            if (place.isStill) return@LaunchedEffect
            // Nothing to go in yet: as soon as there is, if more is to come.
            snapshotFlow { place.catalogue?.stored to place.isFilling }.conflate().first { (stored, isFilling) ->
                if (place.shown?.let { it.isWhole && it.stored == stored } != true) read(onlyFirst = false)
                val isOver = !isFilling || place.shown?.movies?.isNotEmpty() == true
                if (!isOver) place.awaitMore()
                isOver
            }
            place.isStill = true
            if (asked is Asked.Category && place.shown?.movies.isNullOrEmpty()) place.up()
            return@LaunchedEffect
        }
        // The first ones to show, as the movies open, are not waited for.
        if (place.hasMoved && place.shown == null) {
            delay(RESTS_AFTER)
            snapshotFlow { place.isArrowDown }.first { !it }
        }
        if (asked is Asked.Category && asked.category.isBegun) {
            snapshotFlow { place.begun }.collect { read(onlyFirst = false) }
            return@LaunchedEffect
        }
        snapshotFlow { place.catalogue?.stored to place.isFilling }.conflate().collect { (stored, isFilling) ->
            val there = place.shown
            if (there != null && there.stored == stored && (there.isWhole || isFilling)) return@collect
            read(onlyFirst = isFilling)
            if (isFilling) place.awaitMore()
        }
    }
}

/** The remote leaves it by its sides alone. */
private fun Modifier.leftBySidesAlone(): Modifier =
    focusProperties { onExit = { if (requestedFocusDirection == FocusDirection.Up || requestedFocusDirection == FocusDirection.Down) cancelFocusChange() } }.focusGroup()

@Composable
private fun CategoryLines(
    categories: List<MovieCategory>,
    lines: LazyListState,
    place: MoviesPlace,
    level: RenderLevel,
    hasRemote: Boolean,
    focus: FocusRequester,
    backOn: Int,
    onEnter: (MovieCategory) -> Unit,
) {
    val further = if (LocalLayoutDirection.current == LayoutDirection.Ltr) Key.DirectionRight else Key.DirectionLeft
    val isTheirs by rememberUpdatedState(hasRemote)
    val show = stringResource(Res.string.movies_show)
    LazyColumn(
        Modifier.fillMaxSize().onPreviewKeyEvent { event ->
            when (event.key) {
                Key.DirectionUp, Key.DirectionDown -> {
                    place.hasMoved = true
                    place.isArrowDown = event.type == KeyEventType.KeyDown
                    // It goes on before the movies it went for are read: it is among the categories still.
                    if (place.level == MoviesLevel.MOVIES && event.type == KeyEventType.KeyDown) place.level = MoviesLevel.CATEGORIES
                    false
                }
                else -> false
            }
        },
        lines,
        contentPadding = PaddingValues(bottom = 34.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        itemsIndexed(categories, key = { _, category -> if (category.isBegun) BEGUN else category.key ?: NO_CATEGORY }) { index, category ->
            val own = Asked.Category(category)
            ScreenLine(
                level, isSelected = place.asked == own,
                onClick = { onEnter(category) },
                Modifier
                    .then(if (index == backOn) Modifier.focusRequester(focus) else Modifier)
                    .semantics { onClick(show, action = null) }
                    .onPreviewKeyEvent { event ->
                        if (event.key != further) return@onPreviewKeyEvent false
                        if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) onEnter(category)
                        true
                    }
                    .onFocusChanged {
                        if (it.isFocused && isTheirs && place.level == MoviesLevel.CATEGORIES) {
                            place.isOnSearch = false
                            place.line = category
                            place.asked = own
                        }
                    },
                category.name,
            )
        }
    }
}

/** The movies of a category, or the results of a search, as a wall; what is to be known of them above, the title of the chosen one and the keys under them. */
@Composable
private fun Movies(
    catalogue: CatalogueState, place: MoviesPlace, wall: LazyGridState, posters: PosterReads, level: RenderLevel, hasRemote: Boolean,
    entry: Int, focus: FocusRequester, modifier: Modifier, onOpen: (MovieEntry) -> Unit,
) {
    val asked = place.asked ?: return
    val shown = place.shown
    var isGoingBy by remember(asked, place.level, hasRemote) { mutableStateOf(false) }
    Box(modifier.fillMaxHeight().whileRowsGoBy { isGoingBy = it && place.level == MoviesLevel.MOVIES }) {
        Column {
            Header(asked, catalogue, place, shown, Modifier.height(WALL_TOP).padding(start = CELL_EDGE, end = 32.dp, bottom = 12.dp))
            when {
                shown != null && shown.movies.isNotEmpty() -> {
                    MoviesWall(shown, place, wall, posters, level, entry, focus, onOpen)
                    ChosenTitle(place, Modifier.padding(start = CELL_EDGE, top = 4.dp, end = 32.dp))
                }
                // The line above says that they are on their way.
                place.isFilling -> Unit
                shown == null -> if (hasLasted()) Hint(stringResource(Res.string.movies_loading))
                else -> Hint(stringResource(if (asked is Asked.Search) Res.string.movies_not_found else Res.string.movies_list_empty))
            }
        }
        // Those begun are by date.
        if (isGoingBy && (asked as? Asked.Category)?.category?.isBegun != true) PassingLetter(place, Modifier.align(Alignment.TopEnd).padding(top = 18.dp, end = 32.dp))
        WithBoundedText {
            val help = if (place.level == MoviesLevel.CATEGORIES) Res.string.movies_help else Res.string.movies_list_help
            // The rail over it has its own.
            if (hasRemote) Text(
                helpWithArrows(help), Modifier.align(Alignment.BottomStart).padding(start = CELL_EDGE, bottom = 18.dp, end = 32.dp),
                color = CadranColors.TextSecondary, style = cadranText(11.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** What the movies are those of, and what is to be known of them: how many they are once they are all there, or why they are not. */
@Composable
private fun Header(asked: Asked, catalogue: CatalogueState, place: MoviesPlace, shown: MovieList?, modifier: Modifier) = Row(modifier, Arrangement.spacedBy(14.dp), Alignment.Bottom) {
    val title = when (asked) {
        is Asked.Category -> asked.category.name
        is Asked.Search -> stringResource(Res.string.movies_results, asked.text)
    }
    WithBoundedText {
        Text(title, Modifier.weight(1f, fill = false).testTag(MOVIES_TITLE_TAG).alignByBaseline(), style = cadranTitle(20.sp).copy(lineHeight = 1.25.em), maxLines = 1, overflow = TextOverflow.Ellipsis)
        val status = status(catalogue, place, shown)
        val count = shown?.movies?.size?.takeIf { asked is Asked.Category && shown.isWhole && it > 0 }
        if (status != null) {
            Text(
                status, Modifier.weight(1.5f, fill = false).semantics { liveRegion = LiveRegionMode.Polite }.testTag(MOVIES_STATUS_TAG),
                color = CadranColors.TextSecondary, style = cadranText(12.sp).copy(lineHeight = 1.25.em), maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        } else if (count != null) {
            Text(
                pluralStringResource(Res.plurals.movies_count, count, LocalFormats.current.number(count)), Modifier.testTag(MOVIES_COUNT_TAG).alignByBaseline(),
                color = CadranColors.TextSecondary, style = cadranText(14.sp), maxLines = 1,
            )
        }
    }
}

/** What is still to come of the movies shown, null for a whole catalogue: one that is read again behind them changes nothing here. */
@Composable
private fun status(catalogue: CatalogueState, place: MoviesPlace, shown: MovieList?): String? = when {
    // Those begun are there, whatever the catalogue does.
    (shown?.of as? Asked.Category)?.category?.isBegun == true -> null
    place.isFilling -> stringResource(if (shown?.movies.isNullOrEmpty()) Res.string.movies_loading else Res.string.movies_more_coming)
    catalogue.end == MoviesLoad.FAILED && catalogue.held is MoviesHeld.Part -> stringResource(Res.string.movies_rest_failed)
    shown != null && shown.stored != catalogue.stored && place.isStill -> stringResource(Res.string.movies_more_arrived)
    else -> null
}

@Composable
private fun Hint(text: String) {
    WithBoundedText {
        Text(
            text, Modifier.padding(start = CELL_EDGE, top = 32.dp, end = 40.dp).semantics { liveRegion = LiveRegionMode.Polite },
            color = CadranColors.TextSecondary, style = cadranText(14.sp),
        )
    }
}

/** Longer than between two repeats of a key held down. */
private val RESTS_AFTER = 150.milliseconds

/** Those kept in sight above the line the remote comes back to. */
private const val LINES_ABOVE = 3

/** The key of the line of the movies without a category, in the list: a provider's holds no such character. */
private const val NO_CATEGORY = "\u0000"

/** That of the movies the profile began. */
private const val BEGUN = "\u0001"

/** The movies begun that show, the last ones. */
private const val BEGUN_SHOWN = 100

/** Where the wall starts: under the title, two rows and what is under them fill the screen. */
private val WALL_TOP = 59.dp
