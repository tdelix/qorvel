package io.github.zimbrel.qorvel.tv.movies

import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.db.MoviePage
import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.movies.TitleOrder
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.categories_all_hidden
import io.github.zimbrel.qorvel.resources.categories_help_moving
import io.github.zimbrel.qorvel.resources.hidden_items_title
import io.github.zimbrel.qorvel.resources.list_help_new_playlist
import io.github.zimbrel.qorvel.resources.menu_help
import io.github.zimbrel.qorvel.resources.menu_new_playlist
import io.github.zimbrel.qorvel.resources.movies_begun_help
import io.github.zimbrel.qorvel.resources.movies_list_help
import io.github.zimbrel.qorvel.resources.movies_playlist_empty_help
import io.github.zimbrel.qorvel.resources.movies_sentence_help
import io.github.zimbrel.qorvel.resources.selection_help
import io.github.zimbrel.qorvel.resources.titles_sort_help
import io.github.zimbrel.qorvel.tv.channels.tickSpoken
import io.github.zimbrel.qorvel.tv.channels.ticked
import io.github.zimbrel.qorvel.tv.channels.EntryLine
import io.github.zimbrel.qorvel.tv.channels.GroupLineSize
import io.github.zimbrel.qorvel.tv.channels.LineMark
import io.github.zimbrel.qorvel.tv.channels.ListGeometry
import io.github.zimbrel.qorvel.tv.channels.PlaylistsEnd
import io.github.zimbrel.qorvel.tv.channels.nameStyle
import io.github.zimbrel.qorvel.tv.channels.withWordsCut
import io.github.zimbrel.qorvel.tv.ui.LINES_TOP
import io.github.zimbrel.qorvel.tv.ui.ScreenBand
import io.github.zimbrel.qorvel.tv.ui.WithBandText
import io.github.zimbrel.qorvel.tv.ui.helpWithArrows
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import io.github.zimbrel.qorvel.tv.ui.theme.helpText
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** The categories in the band of the screen, and beside them the movies of the one the remote is on, or the card of one movie. */
@Composable
internal fun Browsing(
    categories: List<MovieCategory>,
    catalogue: CatalogueState,
    source: TitlesSource,
    level: RenderLevel,
    place: MoviesPlace,
    hasRemote: Boolean,
    menus: TitlesMenus,
    menuOf: TitlesMenusOf,
    sorter: TitlesSorter,
    mover: CategoryMover,
    saveMove: (CategoryMove) -> Unit,
    ticks: CategoryTicks,
    onNewPlaylist: () -> Unit,
    card: @Composable (title: MovieEntry, category: MovieCategory?, posters: PosterReads) -> Unit,
) {
    val inCategories = remember { FocusRequester() }
    val inMovies = remember { FocusRequester() }
    val onSort = remember { FocusRequester() }
    // Read before the rail goes: with its focus gone, the remote may be put anywhere for an instant.
    val backOn = remember(hasRemote, place.level, categories, place.callsBack) { categories.indexOf(place.line).takeIf { it >= 0 } ?: place.firstOf(categories) }
    LaunchedEffect(place, categories) { if (place.asked == null) place.asked = categories[backOn] }
    ReadMovies(source, place)

    val posters = rememberPosters(source, level, place.seenPosters, place.rest)

    val categoryLines = rememberLazyListState((backOn - LINES_ABOVE).coerceAtLeast(0))
    val shown = place.shown
    val wall = remember(shown?.of, shown?.sort) { Snapshot.withoutReadObservation { place.wallOf(shown) } }
    // Read as the remote is to come in, and not as it goes from one to the next.
    val entry = remember(shown, place.level, hasRemote, place.callsBack, place.isOnSort) { Snapshot.withoutReadObservation { shown.indexOf(place.movie) } }
    // The remote goes where the level says; the line it left is the one it comes back to.
    // What shows beside the categories does not call it back to one of them.
    val inList = shown?.takeIf { place.level == MoviesLevel.MOVIES && it.movies.isNotEmpty() }
    LaunchedEffect(place.level, inList?.of, inList?.sort, hasRemote, place.callsBack, place.isOnSort) {
        if (!hasRemote) {
            place.isArrowDown = false
            place.rest.release()
            return@LaunchedEffect
        }
        when (place.level) {
            MoviesLevel.CATEGORIES -> inCategories.requestOn(categoryLines, backOn)
            MoviesLevel.MOVIES -> if (inList != null) { if (place.isOnSort) onSort.requestFocus() else inMovies.requestOn(wall, entry) }
            MoviesLevel.CARD -> Unit
        }
    }
    // The line of those begun, come back above the first one in sight, shows.
    LaunchedEffect(categories.first().isBegun) { if (categoryLines.firstVisibleItemIndex == 1) categoryLines.scrollToItem(0) }
    // Nor is there anything to take back once the remote is elsewhere.
    LaunchedEffect(place.level, hasRemote) {
        if (!hasRemote || place.level != MoviesLevel.CATEGORIES) ticks.end()
        if (hasRemote && place.level != MoviesLevel.CARD) return@LaunchedEffect
        mover.cancel()
        menus.close()
        menus.forget()
    }
    val movie = if (place.level == MoviesLevel.CARD) place.movie else null
    if (movie != null) {
        card(movie, categories.firstOrNull { it.isOfProvider && it.key == movie.categoryKey }, posters)
        return
    }
    // A screen reader asks for it without a key: what the key does before it reaches the line is done here.
    val onOk: (MovieCategory) -> Unit = { category ->
        if (mover.move != null) {
            mover.leave(saveMove)
        } else {
            menus.forget()
            if (ticks.isOn) ticks.toggle(category) else if (category.own == OwnLine.NewPlaylist) onNewPlaylist() else place.enter(category)
        }
    }
    Row(Modifier.fillMaxSize()) {
        CategoryLines(
            categories, categoryLines, place, level, hasRemote, inCategories, backOn, mover.move, ticks, { category -> menuOf.category(category)?.takeIf { mover.move == null }?.let { { menus.open(it) } } }, menus::isOpen, onOk, place::enter,
            Modifier.padding(start = ScreenBand.MARGIN, top = LINES_TOP).width(ScreenBand.WIDTH - ScreenBand.MARGIN * 2).fillMaxHeight().leftBySidesAlone(),
        )
        Movies(catalogue, source, place, wall, posters, level, hasRemote, entry, inMovies, onSort, menus, menuOf, sorter, mover.move != null, ticks.isOn, Modifier.weight(1f).padding(start = ScreenBand.MARGIN + ScreenBand.HELP_GAP - CELL_EDGE)) {
            place.movie = it
            place.level = MoviesLevel.CARD
        }
    }
}

/** The focus goes to the line [index] of [lines], which is there first. */
internal suspend fun FocusRequester.requestOn(lines: LazyListState, index: Int) {
    fun isThere() = lines.layoutInfo.visibleItemsInfo.any { it.index == index }
    // Not laid out yet, it comes with it.
    snapshotFlow { lines.layoutInfo.totalItemsCount }.first { it > index }
    if (!isThere()) lines.scrollToItem((index - LINES_ABOVE).coerceAtLeast(0))
    snapshotFlow { isThere() }.first { it }
    requestFocus()
}

/** The line [index], on its way, stays whole in the column. */
private suspend fun LazyListState.keepInSight(index: Int) {
    // Once it is laid out where it went.
    withFrameNanos { }
    val line = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
    val isWhole = line != null && line.offset >= 0 && line.offset + line.size <= layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding
    if (!isWhole) scrollToItem((index - LINES_ABOVE).coerceAtLeast(0))
}

/**
 * Reads what [place] asks for. Beside the categories, once the remote rests on one: nothing is read for those that go by, and the movies of
 * a catalogue that fills are looked at again from time to time, the first ones alone, as are those of one a newer one took the place of. In the list, all of them, once: it does not move under
 * the remote, unless the viewer has it sorted anew.
 */
@Composable
private fun ReadMovies(source: TitlesSource, place: MoviesPlace) {
    val isIn = place.level != MoviesLevel.CATEGORIES
    val asked = place.asked ?: return
    val sort = place.sort?.inUse
    LaunchedEffect(source, place, asked, isIn, if (isIn) place.sortings else sort) {
        // Read before it is known, they would be read twice.
        if (source.sorting != null && asked.isOfProvider) snapshotFlow { place.sort }.first { it != null }
        fun take(page: MoviePage, onlyFirst: Boolean, stored: Int, replaced: Int) {
            val there = place.shown?.takeIf { it.movies.isNotEmpty() }
            val isSortedAnew = isIn && there != null && there.sort != page.sort
            // From the button, the remote stays there and the list begins again; from a title, it stays on it, wherever it is now: the first ones
            // may be without it, and the rest is on its way. So it is beside the categories, from where the remote may come back to it meanwhile.
            if (there != null && !place.isOnSort && !page.isWhole && !onlyFirst && (there.isWhole || isSortedAnew)) return
            if (isSortedAnew && place.isOnSort) place.movie = page.movies.firstOrNull()
            place.show(MovieList(asked, page.movies, page.isWhole, stored, page.sort, replaced))
        }
        fun isAsAsked(list: MovieList) = !asked.isOfProvider || list.sort == place.sort?.inUse
        suspend fun read(onlyFirst: Boolean) {
            val stored = place.catalogue?.stored ?: 0
            val replaced = place.catalogue?.replaced ?: 0
            when {
                asked.own != null -> place.list = MovieList(asked, place.ownOf(asked)?.titles.orEmpty(), isWhole = true, stored)
                asked.isBegun -> place.list = MovieList(asked, place.begun.orEmpty().take(BEGUN_SHOWN).map { it.movie }, isWhole = true, stored)
                else -> source.inCategory(asked.key, onlyFirst).collect { take(it, onlyFirst, stored, replaced) }
            }
        }
        if (isIn) {
            if (place.isStill) return@LaunchedEffect
            // Nothing to go in yet: as soon as there is, if more is to come.
            snapshotFlow { place.catalogue to place.isFilling }.conflate().first { (catalogue, isFilling) ->
                if (place.shown?.let { it.isWhole && it.isOf(catalogue) && isAsAsked(it) } != true) read(onlyFirst = false)
                val isOver = !isFilling || place.shown?.movies?.isNotEmpty() == true
                if (!isOver) place.awaitMore()
                isOver
            }
            place.isStill = true
            if (place.shown?.movies.isNullOrEmpty()) place.up()
            return@LaunchedEffect
        }
        // The first ones to show, as the movies open, are not waited for.
        if (place.hasMoved && place.shown == null) {
            delay(RESTS_AFTER)
            snapshotFlow { place.isArrowDown }.first { !it }
        }
        if (!asked.isOfProvider) {
            snapshotFlow { place.begun to place.own }.collect { read(onlyFirst = false) }
            return@LaunchedEffect
        }
        snapshotFlow { place.catalogue to place.isFilling }.conflate().collect { (catalogue, isFilling) ->
            val there = place.shown
            if (there != null && there.isOf(catalogue) && isAsAsked(there) && (there.isWhole || isFilling)) return@collect
            read(onlyFirst = isFilling)
            if (isFilling) place.awaitMore()
        }
    }
}

/** The remote leaves it by its sides alone. */
internal fun Modifier.leftBySidesAlone(): Modifier =
    focusProperties { onExit = { if (requestedFocusDirection == FocusDirection.Up || requestedFocusDirection == FocusDirection.Down) cancelFocusChange() } }.focusGroup()

/** Calls [enter] for the arrow to what is beside, once however long it is held. */
@Composable
private fun Modifier.onFurther(enter: () -> Unit): Modifier {
    val further = if (LocalLayoutDirection.current == LayoutDirection.Ltr) Key.DirectionRight else Key.DirectionLeft
    return onPreviewKeyEvent { event ->
        if (event.key != further) return@onPreviewKeyEvent false
        if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) enter()
        true
    }
}

@Composable
private fun CategoryLines(
    categories: List<MovieCategory>,
    lines: LazyListState,
    place: MoviesPlace,
    level: RenderLevel,
    hasRemote: Boolean,
    focus: FocusRequester,
    backOn: Int,
    move: CategoryMove?,
    ticks: CategoryTicks,
    menuOf: (MovieCategory) -> (() -> Unit)?,
    hasMenu: () -> Boolean,
    onOk: (MovieCategory) -> Unit,
    onEnter: (MovieCategory) -> Unit,
    modifier: Modifier,
) {
    val isTheirs by rememberUpdatedState(hasRemote)
    val show = stringResource(LocalCatalogueWords.current.show)
    val make = stringResource(Res.string.menu_new_playlist)
    // Back where it was too, once it is given up.
    var hasMoved by remember { mutableStateOf(false) }
    LaunchedEffect(move) {
        if (move != null) hasMoved = true
        val index = categories.indexOf(place.line)
        if (hasMoved && index >= 0) lines.keepInSight(index)
    }
    val room = ScreenBand.WIDTH - ScreenBand.MARGIN * 2 - GroupLineSize.START - GroupLineSize.END
    WithBandText(remember(categories) { categories.map { it.label } }, nameStyle(isUnderCountry = false), room) { heightScale ->
        LazyColumn(
            modifier.onPreviewKeyEvent { event ->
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
            verticalArrangement = Arrangement.spacedBy(GroupLineSize.GAP),
        ) {
            itemsIndexed(categories, key = { _, category -> category.lineKey }) { index, category ->
                var isFocused by remember { mutableStateOf(false) }
                val mark = when {
                    move?.category == category -> LineMark.MOVING
                    hasMenu() && place.isOn(category) -> LineMark.ORIGIN
                    isFocused -> LineMark.FOCUSED
                    place.asked == category -> LineMark.SELECTED
                    else -> LineMark.NONE
                }
                val tick = ticks.tickOf(category)
                val title = titleOf(category.label, if (tick == null) room else room - GroupLineSize.TICK)
                EntryLine(
                    title, channels = null, mark, level,
                    Modifier
                        .heightIn(min = GroupLineSize.HEIGHT * heightScale)
                        .then(if (index == backOn) Modifier.focusRequester(focus) else Modifier)
                        .semantics {
                            onClick((if (category.own == OwnLine.NewPlaylist) make else show).takeUnless { ticks.isOn }, action = null)
                            menuOf(category)?.let { open -> onLongClick { open().let { true } } }
                        }
                        .ticked(tick?.let { tickSpoken(it) })
                        .onFurther { if (!ticks.isOn) onEnter(category) }
                        .onFocusChanged {
                            isFocused = it.isFocused
                            if (it.isFocused && isTheirs && place.level == MoviesLevel.CATEGORIES) {
                                place.line = category
                                place.asked = category
                            }
                        }
                        // In touch mode too, as the movies.
                        .focusProperties { canFocus = true }
                        .clickable(interactionSource = null, indication = null) { onOk(category) }
                        .semantics {
                            selected = place.asked == category
                            if (title != category.label) contentDescription = category.label
                        },
                    tick = tick, isPlaylist = category.own is OwnLine.Playlist, wrapsName = true,
                )
                if (category.own == OwnLine.NewPlaylist) PlaylistsEnd()
            }
            // The titles begun are there still: nothing else would say how the categories come back.
            if (place.isAllHidden) item(ALL_HIDDEN) {
                Text(
                    stringResource(Res.string.categories_all_hidden, stringResource(Res.string.hidden_items_title)),
                    Modifier.padding(start = GroupLineSize.START, top = 12.dp, end = GroupLineSize.END), color = CadranColors.TextSecondary, style = cadranText(13.sp),
                )
            }
        }
    }
}

/** What its line is called: that where a playlist is made says it by a sign, as among the channels. */
private val MovieCategory.label: String get() = if (own == OwnLine.NewPlaylist) "+ $name" else name

/** What tells its line from the others in the column. */
private val MovieCategory.lineKey: String get() = when (own) {
    OwnLine.Favourites -> FAVOURITES
    is OwnLine.Playlist -> PLAYLIST + own.id
    OwnLine.NewPlaylist -> NEW_PLAYLIST
    null -> if (isBegun) BEGUN else key ?: NO_CATEGORY
}

/** [name] as the line of its category has it, in [room]. */
@Composable
private fun titleOf(name: String, room: Dp): String {
    val measurer = rememberTextMeasurer()
    val style = nameStyle(isUnderCountry = false)
    val pixels = with(LocalDensity.current) { room.roundToPx() }
    return remember(measurer, name, style, pixels, LocalDensity.current) { measurer.withWordsCut(name, style, pixels) }
}

/** The movies of a category, as a wall; above, what is to be known of them, or of the one that has the remote; the keys under them. */
@Composable
private fun Movies(
    catalogue: CatalogueState, source: TitlesSource, place: MoviesPlace, wall: LazyGridState, posters: PosterReads, level: RenderLevel, hasRemote: Boolean,
    entry: Int, focus: FocusRequester, onSort: FocusRequester, menus: TitlesMenus, menuOf: TitlesMenusOf, sorter: TitlesSorter, isMoving: Boolean, isTicking: Boolean, modifier: Modifier, onOpen: (MovieEntry) -> Unit,
) {
    val asked = place.asked ?: return
    val shown = place.shown
    val words = LocalCatalogueWords.current
    val sort = sorter.shown
    val hasMenus = asked.isBegun || source.lists != null || sort != null
    var sortRoom by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current
    val onMenu: (MovieEntry) -> Unit = { movie -> menuOf.title(movie)?.let(menus::open) }
    val isAway = place.ownOf(asked)?.isAway == true
    var isGoingBy by remember(asked, place.level, hasRemote) { mutableStateOf(false) }
    Box(modifier.fillMaxHeight().whileRowsGoBy { isGoingBy = it && place.level == MoviesLevel.MOVIES }) {
        Column {
            // As high whatever it holds: the wall does not move for it.
            val above = Modifier.height(WALL_TOP).padding(start = CELL_EDGE, end = 32.dp)
            // Not the one of the category before, for the instant the remote takes to come in.
            val on = place.movie?.takeIf { place.level == MoviesLevel.MOVIES && !place.isOnSort && (!asked.isOfProvider || it.categoryKey == asked.key) }
            if (on == null) Box(above) { Header(asked, catalogue, place, shown, Modifier.height(TITLE_ROOM).padding(end = if (sort == null) 0.dp else sortRoom, bottom = 12.dp)) }
            else TitleUnderRemote(
                on, place.categories?.firstOrNull { it.key == on.categoryKey }?.name, toldUnderRemote(on, source, place.rest, canAsk = hasRemote && !menus.isOpen),
                status(catalogue, place, shown), above.padding(top = 18.dp), endRoom = if (sort == null) 0.dp else sortRoom,
            )
            when {
                shown != null && shown.movies.isNotEmpty() -> MoviesWall(
                    shown, place, wall, posters, level, entry, focus,
                    onMenu.takeIf { hasMenus }, onOpen, onAbove = { place.isOnSort = true }.takeIf { sort != null },
                )
                asked.own == OwnLine.NewPlaylist -> Unit
                asked.own != null && !(isAway && place.isFilling) -> if (shown != null) Hint(stringResource(if (isAway) words.ownAway else words.ownEmpty))
                // The line above says that they are on their way.
                place.isFilling -> Unit
                shown == null -> if (hasLasted()) Hint(stringResource(words.loading))
                else -> Hint(stringResource(words.listEmpty))
            }
        }
        Row(Modifier.align(Alignment.TopEnd).padding(top = 18.dp, end = 32.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            // Those of the profile are not by name, nor are those sorted by something else.
            if (isGoingBy && asked.isOfProvider && (sort == null || sort.inUse.order == TitleOrder.NAME)) PassingLetter(place)
            if (sort != null) SortButton(sorter, sort, level, onSort, onDown = place::leaveSort, Modifier.onSizeChanged { sortRoom = with(density) { it.width.toDp() } + 14.dp })
        }
        WithBoundedText {
            val help = when {
                menus.isOpen -> Res.string.menu_help
                isMoving -> Res.string.categories_help_moving
                isTicking -> Res.string.selection_help
                place.level == MoviesLevel.CATEGORIES && asked.own == OwnLine.NewPlaylist -> Res.string.list_help_new_playlist
                // Nothing to go to beside it.
                place.level == MoviesLevel.CATEGORIES && asked.own != null && shown?.movies?.isEmpty() == true ->
                    if (menuOf.category(asked) != null) Res.string.movies_playlist_empty_help else Res.string.movies_sentence_help
                place.level == MoviesLevel.CATEGORIES -> if (menuOf.category(asked) != null) words.categoryHelp else words.help
                place.level == MoviesLevel.MOVIES && place.isOnSort -> Res.string.titles_sort_help
                hasMenus -> Res.string.movies_begun_help
                else -> Res.string.movies_list_help
            }
            // The rail over it has its own.
            if (hasRemote) Text(
                helpWithArrows(help), Modifier.align(Alignment.BottomStart).padding(start = CELL_EDGE, bottom = ListGeometry.HELP_BOTTOM, end = 32.dp).testTag(MOVIES_HELP_TAG),
                color = CadranColors.TextSecondary, style = helpText(), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** What the movies are those of, and what is to be known of them: how many they are once they are all there, or why they are not. */
@Composable
private fun Header(asked: MovieCategory, catalogue: CatalogueState, place: MoviesPlace, shown: MovieList?, modifier: Modifier) = Box(modifier, Alignment.BottomStart) { Row(Modifier, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    WithBoundedText {
        Text(asked.name, Modifier.weight(1f, fill = false).testTag(MOVIES_TITLE_TAG).alignByBaseline(), style = cadranTitle(20.sp).copy(lineHeight = 1.25.em), maxLines = 1, overflow = TextOverflow.Ellipsis)
        val status = status(catalogue, place, shown)
        val count = shown?.movies?.size?.takeIf { shown.isWhole && it > 0 }
        if (status != null) {
            Text(
                status, Modifier.weight(1.5f, fill = false).semantics { liveRegion = LiveRegionMode.Polite }.testTag(MOVIES_STATUS_TAG),
                color = CadranColors.TextSecondary, style = cadranText(12.sp).copy(lineHeight = 1.25.em), maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        } else if (count != null) {
            Text(
                pluralStringResource(LocalCatalogueWords.current.count, count, LocalFormats.current.number(count)), Modifier.testTag(MOVIES_COUNT_TAG).alignByBaseline(),
                color = CadranColors.TextSecondary, style = cadranText(14.sp), maxLines = 1,
            )
        }
    }
} }

/** What is still to come of the movies shown, null for a whole catalogue: one that is read again behind them changes nothing here. */
@Composable
private fun status(catalogue: CatalogueState, place: MoviesPlace, shown: MovieList?): String? = when {
    // Those of the profile are there, whatever the catalogue does.
    shown != null && !shown.of.isOfProvider -> null
    place.isFilling -> if (shown?.movies.isNullOrEmpty() || catalogue.isHeldBack) catalogue.loadingText() else stringResource(LocalCatalogueWords.current.moreComing)
    catalogue.end == MoviesLoad.FAILED && catalogue.held is MoviesHeld.Part -> stringResource(LocalCatalogueWords.current.restFailed)
    shown != null && shown.stored != catalogue.stored && place.isStill -> stringResource(LocalCatalogueWords.current.moreArrived)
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

/** That of the favourites, of the playlists before their identifiers, and of what makes another. */
private const val FAVOURITES = "\u0003"
private const val PLAYLIST = "\u0004"
private const val NEW_PLAYLIST = "\u0005"

/** That of what says how to show the categories again. */
private const val ALL_HIDDEN = "\u0002"

/** The movies begun that show, the last ones. */
internal const val BEGUN_SHOWN = 100

/** Where the wall starts: under what is told of the title that has the remote, its two rows reach the keys. */
private val WALL_TOP = 133.dp

/** The top of it, for the title of a category: at the height of those of the other screens, and of the title that takes its place. */
private val TITLE_ROOM = 59.dp
