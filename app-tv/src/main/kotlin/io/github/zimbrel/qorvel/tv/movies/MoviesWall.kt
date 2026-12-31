package io.github.zimbrel.qorvel.tv.movies

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.classify.MovieTitles
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.ui.LocalStepBack
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * The movies of [shown] as a wall of posters, [ROWS] rows in sight, the last one without its titles: that of the one that has the remote is above. The remote goes from one to the next; the arrow to the start leaves the
 * wall from its first column alone, once let go.
 *
 * @param entry the one that [focus] is of: the remote comes in there.
 * @param onAbove the arrow up from the first row, pressed there; null where nothing is above.
 * @param onMenu a long OK, for who has no remote to hold; null where it opens nothing.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MoviesWall(shown: MovieList, place: MoviesPlace, wall: LazyGridState, posters: PosterReads, level: RenderLevel, entry: Int, focus: FocusRequester, onMenu: ((MovieEntry) -> Unit)?, onOpen: (MovieEntry) -> Unit, onAbove: (() -> Unit)? = null) {
    // At its start, there is nothing to say: a series whose last episode was seen to its end.
    val begun = remember(place.begun) { place.begun.orEmpty().filter { it.resume.positionMs > 0 }.associate { it.movie.key to it.resume } }
    val inSight = remember(wall) { derivedStateOf { wall.inSight() } }
    val scope = rememberCoroutineScope()
    val remote = remember(wall, scope) { WallRemote(wall, scope) }
    val last = shown.movies.lastIndex
    CompositionLocalProvider(LocalBringIntoViewSpec provides JustEnough) { WithBoundedText {
        val lines = if (LocalDensity.current.fontScale > LARGE) 1 else 2
        val titles = titlesHeight(lines)
        val density = LocalDensity.current
        val cell = with(density) { (CELL_POSTER.roundToPx() + TITLE_TOP.roundToPx() + titles).toDp() }
        // As many pixels as its rows take: one too few, and the wall moves by it at its end.
        val height = with(density) { ((cell.roundToPx() + ROW_GAP.roundToPx()) * ROWS - ROW_GAP.roundToPx()).toDp() }
        val shownHeight = height - TITLE_TOP - with(density) { titles.toDp() }
        LazyVerticalGrid(
            GridCells.Fixed(COLUMNS),
            Modifier.firstOf(shownHeight).size((CELL_WIDTH + COLUMN_GAP) * COLUMNS - COLUMN_GAP, height).testTag(MOVIES_LIST_TAG)
                .semantics { collectionInfo = CollectionInfo(rowOf(shown.movies.lastIndex) + 1, COLUMNS) }
                .focusProperties {
                    // From the left, an arrow would find them while the remote is among the categories.
                    onEnter = { if (place.level == MoviesLevel.CATEGORIES) cancelFocusChange() }
                    onExit = { if (requestedFocusDirection in ARROWS) cancelFocusChange() }
                }
                .focusGroup(),
            wall,
            verticalArrangement = Arrangement.spacedBy(ROW_GAP),
            horizontalArrangement = Arrangement.spacedBy(COLUMN_GAP),
        ) {
            itemsIndexed(shown.movies, key = { _, movie -> movie.key }) { index, movie ->
                WallPoster(
                    movie, index, last, remote, begun[movie.key], posters, level, isInSight = { index in inSight.value },
                    onFocused = {
                        if (place.level == MoviesLevel.MOVIES) {
                            place.movie = movie
                            place.isOnSort = false
                        }
                    },
                    onMenu?.let { { it(movie) } },
                    onOpen = { onOpen(movie) }, onAbove, lines,
                    (if (index == entry) Modifier.focusRequester(focus) else Modifier).size(CELL_WIDTH, cell),
                )
            }
        }
    } }
}

@Composable
private fun WallPoster(
    movie: MovieEntry, index: Int, last: Int, remote: WallRemote, began: MovieResume?, posters: PosterReads, level: RenderLevel,
    isInSight: () -> Boolean, onFocused: () -> Unit, onMenu: (() -> Unit)?, onOpen: () -> Unit, onAbove: (() -> Unit)?, titleLines: Int, modifier: Modifier,
) {
    var isFocused by remember { mutableStateOf(false) }
    val accent = MaterialTheme.colorScheme.primary
    val stepBack = LocalStepBack.current
    val towardsStart = if (LocalLayoutDirection.current == LayoutDirection.Ltr) Key.DirectionLeft else Key.DirectionRight
    val own = remember { FocusRequester() }
    DisposableEffect(remote, index) {
        remote.add(index, own)
        onDispose { remote.remove(index, own) }
    }
    val title = remember(movie) { movie.title }
    val said = began?.let { stringResource(LocalCatalogueWords.current.stoppedAt, shownPosition(it.positionMs)) }
    Column(
        modifier
            .focusRequester(own)
            .onKeyEvent { event ->
                if (event.key == towardsStart && index % COLUMNS == 0) {
                    // A press that began in another column stops here.
                    return@onKeyEvent stepBack?.onKey(event, isAtTheStart = true) == true || event.type == KeyEventType.KeyDown
                }
                val to = when (event.key) {
                    towardsStart -> index - 1
                    Key.DirectionLeft, Key.DirectionRight -> if (index % COLUMNS < COLUMNS - 1) index + 1 else last + 1
                    Key.DirectionUp -> index - COLUMNS
                    Key.DirectionDown -> if (rowOf(index) < rowOf(last)) minOf(index + COLUMNS, last) else last + 1
                    else -> return@onKeyEvent false
                }
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                // Held, it stops at the first row.
                if (to in 0..last) remote.go(to) else if (to < 0 && event.key == Key.DirectionUp && event.nativeKeyEvent.repeatCount == 0) onAbove?.invoke()
                true
            }
            .onFocusChanged {
                isFocused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .drawBehind {
                if (!isFocused) return@drawBehind
                val line = FRAME.toPx()
                val round = if (level == RenderLevel.LIGHT) CornerRadius.Zero else CornerRadius(8.dp.toPx())
                drawRoundRect(accent, Offset(line / 2, line / 2), Size(size.width - line, CELL_POSTER.toPx() - line), round, Stroke(line))
            }
            // In touch mode too, where what can be clicked takes no focus by itself: the remote goes there after a touch.
            .focusProperties { canFocus = true }
            .clickable(interactionSource = null, indication = null, onClick = onOpen)
            .semantics {
                text = AnnotatedString(title)
                if (said != null) stateDescription = said
                if (onMenu != null) onLongClick { onMenu().let { true } }
                collectionItemInfo = CollectionItemInfo(rowOf(index), 1, index % COLUMNS, 1)
            },
    ) {
        Poster(movie, posters, WALL_POSTER, began?.share, level, Modifier.padding(CELL_EDGE), isInSight = isInSight)
        WallTitle(title, titleLines, isChosen = { isFocused })
    }
}

/** The top [height] of what is laid out whole: its rows scroll as if all of it were in sight. */
private fun Modifier.firstOf(height: Dp) = clipToBounds().layout { measurable, constraints ->
    val whole = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
    layout(whole.width, height.roundToPx()) { whole.place(0, 0) }
}

/** Under each poster, on so many [lines] at most; what holds it says it aloud. */
@Composable
private fun WallTitle(title: String, lines: Int, isChosen: () -> Boolean) = Text(
    title, Modifier.padding(start = CELL_EDGE, top = TITLE_TOP).clearAndSetSemantics { testTag = MOVIES_NAME_TAG },
    color = if (isChosen()) CadranColors.Text else CadranColors.TextSecondary,
    style = wallTitle(), maxLines = lines, overflow = TextOverflow.Ellipsis,
)

@Composable
private fun wallTitle() = cadranText(14.sp).copy(lineHeight = 1.2.em)

/** The room of the titles in pixels, as they are laid out: a line that lacks one is not written. A short title leaves some, the rows being all alike. */
@Composable
private fun titlesHeight(lines: Int): Int {
    val measurer = rememberTextMeasurer(cacheSize = 1)
    val style = wallTitle()
    val density = LocalDensity.current
    return remember(measurer, style, density, lines) { measurer.measure(List(lines) { "Xg" }.joinToString("\n"), style, density = density).size.height }
}

/**
 * Takes the remote from one movie of [wall] to another, a row at once: which one is next is not left to where they are drawn, a row to
 * come being drawn as the remote goes to it.
 */
@Stable
internal class WallRemote(private val wall: LazyGridState, private val scope: CoroutineScope) {
    private val there = mutableStateMapOf<Int, FocusRequester>()
    private var going: Job? = null

    fun add(index: Int, own: FocusRequester) {
        there[index] = own
    }

    fun remove(index: Int, own: FocusRequester) {
        if (there[index] === own) there -= index
    }

    fun go(to: Int) {
        going?.cancel()
        val sight = wall.inSight()
        val own = there[to]
        if (own != null && to in sight) {
            own.requestFocus()
            return
        }
        going = scope.launch {
            val row = rowOf(to)
            wall.scrollToItem((if (to > sight.last) row - ROWS + 1 else row).coerceAtLeast(0) * COLUMNS)
            snapshotFlow { there[to] }.filterNotNull().first().requestFocus()
        }
    }
}

/** The first letter of the movie the remote goes by, for whoever holds the arrow. */
@Composable
internal fun PassingLetter(place: MoviesPlace, modifier: Modifier = Modifier) {
    val letter = place.movie?.letter ?: return
    WithBoundedText { Text(letter, modifier.clearAndSetSemantics { testTag = MOVIES_LETTER_TAG }, color = MaterialTheme.colorScheme.primary, style = cadranTitle(34.sp).copy(lineHeight = 1.em)) }
}

/** The first letter or digit this movie is sorted by, null without any. */
internal val MovieEntry.letter: String? get() = MovieTitles.sortKey(name).firstOrNull { it.isLetterOrDigit() }?.uppercase()

/** Tells [isHeld] while Up or Down is held, which goes by the rows. */
internal fun Modifier.whileRowsGoBy(isHeld: (Boolean) -> Unit): Modifier = onPreviewKeyEvent { event ->
    if (event.key == Key.DirectionUp || event.key == Key.DirectionDown) isHeld(event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount > 0)
    false
}

/** The focus goes to the movie [index] of [wall], which is there first. */
internal suspend fun FocusRequester.requestOn(wall: LazyGridState, index: Int) {
    // Back from a card, the wall is laid out again first.
    withFrameNanos {}
    fun isThere() = index in wall.inSight()
    // Not laid out yet, it comes with it.
    snapshotFlow { wall.layoutInfo.totalItemsCount }.first { it > index }
    if (!isThere()) wall.scrollToItem(rowOf(index) * COLUMNS)
    snapshotFlow { isThere() }.first { it }
    requestFocus()
}

/** Those a part of which shows: the wall may have more ready. */
private fun LazyGridState.inSight(): IntRange {
    val layout = layoutInfo
    val seen = layout.visibleItemsInfo.filter { it.offset.y < layout.viewportEndOffset && it.offset.y + it.size.height > layout.viewportStartOffset }
    return if (seen.isEmpty()) IntRange.EMPTY else seen.first().index..seen.last().index
}

internal fun rowOf(index: Int): Int = index / COLUMNS

internal fun MovieList?.indexOf(movie: MovieEntry?): Int = if (this == null || movie == null) 0 else movies.indexOfFirst { it.key == movie.key }.coerceAtLeast(0)

/** Scrolls no further than it takes for a row to be whole: on a TV, it would be put a third of the way down. */
@OptIn(ExperimentalFoundationApi::class)
private object JustEnough : BringIntoViewSpec

private val ARROWS = setOf(FocusDirection.Up, FocusDirection.Down, FocusDirection.Left, FocusDirection.Right)

/** Posters in a row: their size follows from what is left beside the band of the categories. */
internal const val COLUMNS = 6
private const val ROWS = 2

private val FRAME = 4.dp

/** The frame of a poster, and what is left between them. */
internal val CELL_EDGE = 7.dp
private val ROW_GAP = 4.dp
private val COLUMN_GAP = 10.dp
private val CELL_WIDTH = WALL_POSTER * WIDTH_SHARE + CELL_EDGE * 2
private val CELL_POSTER = WALL_POSTER + CELL_EDGE * 2
private val TITLE_TOP = 2.dp

/** Texts any larger leave the titles one line: with two, the last row would be over the keys. */
private const val LARGE = 1.02f
