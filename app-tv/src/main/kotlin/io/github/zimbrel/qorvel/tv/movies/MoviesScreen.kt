package io.github.zimbrel.qorvel.tv.movies

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.classify.MovieTitles
import io.github.zimbrel.qorvel.core.db.BegunMovie
import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.movies_begun
import io.github.zimbrel.qorvel.resources.movies_retry
import io.github.zimbrel.qorvel.tv.channels.Brand
import io.github.zimbrel.qorvel.tv.ui.LocalStepBack
import io.github.zimbrel.qorvel.tv.ui.rememberStepBack
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Where the remote is in the movies, from the categories to one movie. */
internal enum class MoviesLevel { CATEGORIES, MOVIES, CARD }

/**
 * Movies read, those of the category [of] and of nothing else.
 *
 * @param stored that of the [CatalogueState] they were read in.
 */
internal data class MovieList(val of: MovieCategory, val movies: List<MovieEntry>, val isWhole: Boolean, val stored: Int)

/**
 * The category the remote was on last, and the movie that plays, kept while the movies are closed, or made again once the adult channels are
 * locked: it then plays again only if the profile is shown it.
 */
internal class LastCategory(var category: MovieCategory? = null, var playing: MovieEntry? = null)

/** The place in the movies, and what was read of them, kept while a movie plays over them. */
internal class MoviesPlace(val last: LastCategory = LastCategory()) {
    var level by mutableStateOf(MoviesLevel.CATEGORIES)
    var catalogue by mutableStateOf<CatalogueState?>(null)
    var categories by mutableStateOf<List<MovieCategory>?>(null)

    /** The movies the profile began, null until they are read. */
    var begun by mutableStateOf<List<BegunMovie>?>(null)

    /** What the movies beside the categories are to be: those of the category the remote is on. */
    var asked by mutableStateOf<MovieCategory?>(null)
    var list by mutableStateOf<MovieList?>(null)
    var movie by mutableStateOf<MovieEntry?>(null)

    /** What was read of [asked], null until it is. */
    val shown: MovieList? get() = list?.takeIf { it.of == asked }

    /** The remote went in the list, which was read then: it stays as it is until the remote is out of it. */
    var isStill by mutableStateOf(false)

    /** The remote went from one category to another since the movies opened. */
    var hasMoved = false

    /** An arrow is down on the categories: it may be held, and they go by. The first repeat of a key comes long after the key. */
    var isArrowDown by mutableStateOf(false)

    /** Where the remote was last on the left: on the search, or on the line of a category. */
    var isOnSearch by mutableStateOf(false)
    var line: MovieCategory? by last::category

    val rest = RemoteRest()
    val seenPosters = SeenPosters()
    private var wall: Pair<MovieCategory, LazyGridState>? = null

    /** The wall of [list], where it was left if it is that of the last time, else on the movie the remote was on last. */
    fun wallOf(list: MovieList?): LazyGridState {
        wall?.let { (of, state) -> if (of == list?.of) return state }
        return LazyGridState(rowOf(list.indexOf(movie)) * COLUMNS).also { if (list != null) wall = list.of to it }
    }

    /** Asks for the catalogue again, after a failure. */
    var attempt by mutableIntStateOf(0)

    /** The movies of a category are being stored: more is to come. */
    val isFilling: Boolean get() = catalogue?.let { it.isReading && it.held !is MoviesHeld.Whole } ?: true

    /** Before another look at a catalogue that fills: a second at most, or as it is whole; the last look is made whenever it comes. */
    suspend fun awaitMore() {
        withTimeoutOrNull(LOOKS_EVERY) { snapshotFlow { isFilling }.first { !it } }
    }

    fun retry() {
        catalogue = null
        attempt++
    }

    /** In the list of the movies [of], as soon as there is one. */
    fun enter(of: MovieCategory) {
        asked = of
        isStill = false
        level = MoviesLevel.MOVIES
    }

    /** One level up; false from the top, which the screen leaves. */
    fun up(): Boolean = when (level) {
        MoviesLevel.CARD -> true.also { level = MoviesLevel.MOVIES }
        MoviesLevel.MOVIES -> true.also {
            level = MoviesLevel.CATEGORIES
            isOnSearch = false
            isStill = false
        }
        MoviesLevel.CATEGORIES -> false
    }
}

/**
 * The movies of the source, by category: the categories on the left, a wall of the movies of the one the remote is on beside them, then a card
 * where a movie is played, from where it stopped or from its start. What is there of the catalogue shows at once; the provider is asked for the
 * rest, or for a newer one, behind it.
 *
 * Back and the arrow to the start go up one level.
 *
 * @param onSearch the line above the categories was pressed: the search is to open, and this to be there again as it is after it.
 * @param onTop they were pressed on the categories, or on a sentence in their place: only the rail is above.
 * @param hasRemote false while the rail over it has the keys.
 * @param onPlay a movie is to play from [startMs].
 */
@Composable
internal fun MoviesScreen(
    source: MoviesSource,
    level: RenderLevel,
    place: MoviesPlace,
    onTop: () -> Unit,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier,
    hasRemote: Boolean = true,
    onPlay: (MovieEntry, startMs: Long) -> Unit,
) = TitlesScreen(source, level, place, onTop, onSearch, modifier, hasRemote) { movie, category, posters ->
    Card(movie, source, category, posters, level, remember { FocusRequester() }, onPlay = onPlay)
}

/** What a title opens, with the category it is in: it takes the remote by itself. */
internal typealias TitleCard = @Composable (title: MovieEntry, category: MovieCategory?, posters: PosterReads) -> Unit

/** The screen of a catalogue, as [MoviesScreen] is that of the movies: only its [card] and [LocalCatalogueWords] know what its titles are. */
@Composable
internal fun TitlesScreen(
    source: TitlesSource,
    level: RenderLevel,
    place: MoviesPlace,
    onTop: () -> Unit,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier,
    hasRemote: Boolean = true,
    card: TitleCard,
) {
    LaunchedEffect(source, place) { source.begun.collect { place.begun = it } }
    LaunchedEffect(source, place, place.attempt) { source.catalogue.collect { place.catalogue = it } }
    LaunchedEffect(source, place) {
        snapshotFlow { place.catalogue?.takeIf { it.held !is MoviesHeld.Nothing }?.stored }.filterNotNull().conflate().collect {
            // Known first: their line is above the others, which are not to move for it.
            snapshotFlow { place.begun }.filterNotNull().first()
            place.categories = source.categories()
            place.awaitMore()
        }
    }
    val currentOnTop by rememberUpdatedState(onTop)
    val up = { if (!place.up()) currentOnTop() }
    BackHandler(enabled = hasRemote) { up() }
    val stepBack = rememberStepBack(up)
    val words = LocalCatalogueWords.current
    Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag(MOVIES_TAG).onPreviewKeyEvent { place.rest.onKey(it); false }.onKeyEvent(stepBack::onKey)) {
        if (place.level != MoviesLevel.CARD) Brand(Modifier.padding(start = 32.dp, top = 22.dp))
        val catalogue = place.catalogue
        val categories = withBegun(place.categories.orEmpty(), place.begun.orEmpty())
        val end = catalogue?.end
        when {
            catalogue != null && catalogue.held !is MoviesHeld.Nothing && categories.isNotEmpty() ->
                CompositionLocalProvider(LocalStepBack provides stepBack) { Browsing(categories, catalogue, source, level, place, hasRemote, onSearch, card) }
            end == null || catalogue.held !is MoviesHeld.Nothing && place.categories == null ->
                Message(if (hasLasted()) stringResource(words.loading) else "", MOVIES_LOADING_TAG, hasRemote)
            end == MoviesLoad.LOADED -> Message(stringResource(words.empty), MOVIES_EMPTY_TAG, hasRemote)
            else -> Failure(end, place, hasRemote)
        }
    }
}

/** The movies the profile began come first, once there is one. */
@Composable
private fun withBegun(categories: List<MovieCategory>, begun: List<BegunMovie>): List<MovieCategory> {
    val name = stringResource(Res.string.movies_begun)
    val isThere = begun.isNotEmpty() && categories.isNotEmpty()
    return remember(categories, isThere, name) { if (isThere) listOf(MovieCategory(null, name, isBegun = true)) + categories else categories }
}

/** False for the instant that what is on the device takes to be read: nothing is said of it. */
@Composable
internal fun hasLasted(): Boolean = produceState(false) {
    delay(TOLD_AFTER)
    value = true
}.value

/** A sentence in the middle of the screen. */
@Composable
private fun Message(text: String, tag: String, hasRemote: Boolean) {
    val own = remember { FocusRequester() }
    LaunchedEffect(own, hasRemote) { if (hasRemote) own.requestFocus() }
    Box(
        Modifier.fillMaxSize().focusRequester(own).focusable().testTag(tag),
        Alignment.Center,
    ) {
        WithBoundedText {
            Text(
                text, Modifier.padding(horizontal = 80.dp).semantics { liveRegion = LiveRegionMode.Polite },
                color = CadranColors.TextSecondary, style = cadranText(18.sp),
            )
        }
    }
}

/** The provider did not answer, or has no movies: OK asks again after a failure. */
@Composable
private fun Failure(end: MoviesLoad, place: MoviesPlace, hasRemote: Boolean) {
    val isRetryable = end == MoviesLoad.FAILED
    val text = if (isRetryable) stringResource(LocalCatalogueWords.current.failed) else stringResource(LocalCatalogueWords.current.unsupported)
    val retry = stringResource(Res.string.movies_retry)
    Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
        val own = remember { FocusRequester() }
        LaunchedEffect(own, hasRemote) { if (hasRemote) own.requestFocus() }
        WithBoundedText {
            Text(
                text, Modifier.padding(horizontal = 80.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag(MOVIES_FAILED_TAG),
                color = CadranColors.TextSecondary, style = cadranText(18.sp),
            )
        }
        Box(Modifier.padding(top = 18.dp).focusRequester(own)) {
            if (isRetryable) Button(onClick = place::retry, colors = cadranButtonColors()) { Text(retry) } else Box(Modifier.focusable())
        }
    }
}

/** What is read of its name, without the label of its provider: the name is what is searched. */
internal val MovieEntry.title: String get() = MovieTitles.shown(name)

/** 1:23:45, or 23:45 under an hour. */
internal fun shownPosition(positionMs: Long): String {
    val seconds = positionMs / 1000
    val hours = seconds / 3600
    val minutes = seconds % 3600 / 60
    val rest = seconds % 60
    fun two(value: Long) = value.toString().padStart(2, '0')
    return if (hours > 0) "$hours:${two(minutes)}:${two(rest)}" else "$minutes:${two(rest)}"
}

internal const val MOVIES_TAG = "movies"
internal const val MOVIES_LOADING_TAG = "movies-loading"
internal const val MOVIES_EMPTY_TAG = "movies-empty"
internal const val MOVIES_FAILED_TAG = "movies-failed"
internal const val MOVIES_COUNT_TAG = "movies-count"
internal const val MOVIES_NAME_TAG = "movies-name"
internal const val MOVIES_HELP_TAG = "movies-help"
internal const val MOVIES_LETTER_TAG = "movies-letter"
internal const val MOVIES_STATUS_TAG = "movies-status"
internal const val MOVIES_LIST_TAG = "movies-list"
internal const val MOVIES_TITLE_TAG = "movies-title"
internal const val MOVIES_CARD_TAG = "movies-card"
internal const val MOVIES_RESUME_TAG = "movies-resume"
internal const val MOVIES_FROM_START_TAG = "movies-from-start"
internal const val MOVIES_PLAY_TAG = "movies-play"

private val LOOKS_EVERY = 1.seconds

private val TOLD_AFTER = 400.milliseconds
