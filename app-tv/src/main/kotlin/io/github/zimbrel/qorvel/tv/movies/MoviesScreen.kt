package io.github.zimbrel.qorvel.tv.movies

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.sources.ReadMovie
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.movies_card_help
import io.github.zimbrel.qorvel.resources.movies_empty
import io.github.zimbrel.qorvel.resources.movies_failed
import io.github.zimbrel.qorvel.resources.movies_from_start
import io.github.zimbrel.qorvel.resources.movies_help
import io.github.zimbrel.qorvel.resources.movies_list_empty
import io.github.zimbrel.qorvel.resources.movies_loading
import io.github.zimbrel.qorvel.resources.movies_not_found
import io.github.zimbrel.qorvel.resources.movies_play
import io.github.zimbrel.qorvel.resources.movies_results
import io.github.zimbrel.qorvel.resources.movies_resume
import io.github.zimbrel.qorvel.resources.movies_retry
import io.github.zimbrel.qorvel.resources.movies_search
import io.github.zimbrel.qorvel.resources.movies_unsupported
import io.github.zimbrel.qorvel.tv.channels.Brand
import io.github.zimbrel.qorvel.tv.ui.LineColumn
import io.github.zimbrel.qorvel.tv.ui.LocalStepBack
import io.github.zimbrel.qorvel.tv.ui.RemoteTextField
import io.github.zimbrel.qorvel.tv.ui.ScreenLine
import io.github.zimbrel.qorvel.tv.ui.rememberStepBack
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import org.jetbrains.compose.resources.stringResource

/** Where the remote is in the movies, from the categories to one movie. */
internal enum class MoviesLevel { CATEGORIES, MOVIES, CARD }

/** The place in the movies, kept while a movie plays over them. */
internal class MoviesPlace {
    var level by mutableStateOf(MoviesLevel.CATEGORIES)

    /** The category whose movies are shown; null with [query] set or before one is chosen. */
    var category by mutableStateOf<MovieCategory?>(null)

    /** The text of the search whose results are shown. */
    var query by mutableStateOf<String?>(null)
    var movie by mutableStateOf<ReadMovie?>(null)

    /** Where the remote was last on the left: on the search, or on the line of a category. */
    var isOnSearch = false
    var line: MovieCategory? = null

    /** Asks for the catalogue again, after a failure. */
    var attempt by mutableIntStateOf(0)

    /** One level up; false from the top, which the screen leaves. */
    fun up(): Boolean = when (level) {
        MoviesLevel.CARD -> true.also { level = MoviesLevel.MOVIES }
        MoviesLevel.MOVIES -> true.also {
            level = MoviesLevel.CATEGORIES
            isOnSearch = false
            query = null
        }
        MoviesLevel.CATEGORIES -> false
    }
}

/** What the catalogue shows once asked for. */
private sealed interface Shelf {
    data object Loading : Shelf

    data class Failed(val of: MoviesLoad) : Shelf

    data object Empty : Shelf

    data class Ready(val categories: List<MovieCategory>) : Shelf
}

/**
 * The movies of the source, by category: the categories on the left, then the movies of one, then a card where a movie is played, from where
 * it stopped or from its start. The catalogue is asked for when this opens, for the first time of the session only.
 *
 * Back and the arrow to the start go up one level.
 *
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
    modifier: Modifier = Modifier,
    hasRemote: Boolean = true,
    onPlay: (ReadMovie, startMs: Long) -> Unit,
) {
    val shelf by produceState<Shelf>(Shelf.Loading, source, place.attempt) {
        value = Shelf.Loading
        value = when (val read = source.load()) {
            MoviesLoad.LOADED -> source.categories().let { if (it.isEmpty()) Shelf.Empty else Shelf.Ready(it) }
            else -> Shelf.Failed(read)
        }
    }
    val currentOnTop by rememberUpdatedState(onTop)
    val up = { if (!place.up()) currentOnTop() }
    BackHandler(enabled = hasRemote) { up() }
    val stepBack = rememberStepBack(up)
    Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag(MOVIES_TAG).onKeyEvent(stepBack::onKey)) {
        Brand(Modifier.padding(start = 32.dp, top = 22.dp))
        when (val current = shelf) {
            Shelf.Loading -> Message(stringResource(Res.string.movies_loading), MOVIES_LOADING_TAG, hasRemote)
            Shelf.Empty -> Message(stringResource(Res.string.movies_empty), MOVIES_EMPTY_TAG, hasRemote)
            is Shelf.Failed -> Failure(current, place, hasRemote)
            is Shelf.Ready -> CompositionLocalProvider(LocalStepBack provides stepBack) { Browsing(current.categories, source, level, place, hasRemote, onPlay) }
        }
    }
}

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
private fun Failure(failed: Shelf.Failed, place: MoviesPlace, hasRemote: Boolean) {
    val isRetryable = failed.of == MoviesLoad.FAILED
    val text = if (isRetryable) stringResource(Res.string.movies_failed) else stringResource(Res.string.movies_unsupported)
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
            if (isRetryable) Button(onClick = { place.attempt++ }, colors = cadranButtonColors()) { Text(retry) } else Box(Modifier.focusable())
        }
    }
}

@Composable
private fun Browsing(
    categories: List<MovieCategory>,
    source: MoviesSource,
    level: RenderLevel,
    place: MoviesPlace,
    hasRemote: Boolean,
    onPlay: (ReadMovie, Long) -> Unit,
) {
    val text = remember { TextFieldState() }
    val inCategories = remember { FocusRequester() }
    val inMovies = remember { FocusRequester() }
    val onCard = remember { FocusRequester() }
    val onSearch = remember { FocusRequester() }
    val shown by produceState<List<ReadMovie>?>(null, place.category, place.query) {
        value = null
        value = when {
            place.query != null -> source.search(place.query.orEmpty())
            place.category == null -> null
            else -> source.inCategory(place.category?.key)
        }
    }
    // Read before the rail goes: with its focus gone, the remote may be put anywhere for an instant.
    val isBackOnSearch = remember(hasRemote, place.level) { place.isOnSearch }
    val backOn = remember(hasRemote, place.level, categories) { place.line.takeIf { it in categories } ?: categories.first() }
    // The remote goes where the level says; the line it left is the one it comes back to.
    LaunchedEffect(place.level, shown.takeIf { place.level == MoviesLevel.MOVIES }, hasRemote) {
        if (!hasRemote) return@LaunchedEffect
        when (place.level) {
            MoviesLevel.CATEGORIES -> (if (isBackOnSearch) onSearch else inCategories).requestFocus()
            MoviesLevel.MOVIES -> if (shown?.isNotEmpty() == true) inMovies.requestFocus()
            MoviesLevel.CARD -> Unit
        }
    }
    val rememberedCategory = place.category
    Row(Modifier.fillMaxSize()) {
        LineColumn(Modifier.padding(start = 24.dp).width(300.dp).fillMaxHeight()) {
            RemoteTextField(
                text, stringResource(Res.string.movies_search), onUp = { false }, onDown = { false },
                onAction = {
                    val asked = text.text.toString().trim()
                    if (asked.isNotEmpty()) {
                        place.category = null
                        place.query = asked
                        place.level = MoviesLevel.MOVIES
                    }
                },
                keyboard = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
                modifier = Modifier.focusRequester(onSearch).onFocusChanged { if (it.isFocused) place.isOnSearch = true },
            )
            categories.forEach { category ->
                ScreenLine(
                    level, isSelected = place.query == null && place.level != MoviesLevel.CATEGORIES && category == rememberedCategory,
                    onClick = {
                        text.edit { replace(0, length, "") }
                        place.query = null
                        place.category = category
                        place.level = MoviesLevel.MOVIES
                    },
                    Modifier.then(if (category == backOn) Modifier.focusRequester(inCategories) else Modifier).onFocusChanged {
                        if (it.isFocused) {
                            place.isOnSearch = false
                            place.line = category
                        }
                    },
                    category.name,
                )
            }
        }
        Box(Modifier.weight(1f).fillMaxHeight().padding(start = 12.dp)) {
            when (place.level) {
                MoviesLevel.CATEGORIES -> Hint(stringResource(Res.string.movies_help))
                MoviesLevel.MOVIES -> MovieLines(shown, place, level, inMovies) { place.movie = it; place.level = MoviesLevel.CARD }
                MoviesLevel.CARD -> place.movie?.let { Card(it, source, place, onCard, onPlay) }
            }
        }
    }
}

@Composable
private fun Hint(text: String) {
    WithBoundedText {
        Text(text, Modifier.padding(top = 70.dp, end = 40.dp), color = CadranColors.TextSecondary, style = cadranText(14.sp))
    }
}

/** The movies of a category, or the results of a search, one line each. */
@Composable
private fun MovieLines(movies: List<ReadMovie>?, place: MoviesPlace, level: RenderLevel, first: FocusRequester, onOpen: (ReadMovie) -> Unit) {
    val title = place.query?.let { stringResource(Res.string.movies_results, it) } ?: place.category?.name.orEmpty()
    Column(Modifier.fillMaxSize()) {
        WithBoundedText {
            Text(title, Modifier.padding(top = 26.dp, bottom = 4.dp).testTag(MOVIES_TITLE_TAG), style = cadranTitle(16.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        when {
            movies == null -> Hint(stringResource(Res.string.movies_loading))
            movies.isEmpty() -> Hint(stringResource(if (place.query != null) Res.string.movies_not_found else Res.string.movies_list_empty))
            else -> LineColumn(Modifier.fillMaxSize().testTag(MOVIES_LIST_TAG)) {
                val at = movies.indexOfFirst { it.key == place.movie?.key }.coerceAtLeast(0)
                movies.forEachIndexed { index, movie ->
                    ScreenLine(level, isSelected = false, onClick = { onOpen(movie) }, if (index == at) Modifier.focusRequester(first) else Modifier, movie.name)
                }
            }
        }
    }
}

/** What is to be done with one movie: play it from where it stopped, or from its start. */
@Composable
private fun Card(movie: ReadMovie, source: MoviesSource, place: MoviesPlace, focus: FocusRequester, onPlay: (ReadMovie, Long) -> Unit) {
    val resumes by produceState<List<Long>?>(null, movie) { value = listOfNotNull(source.resumeOf(movie)?.positionMs) }
    val read = resumes
    LaunchedEffect(read) { if (read != null) focus.requestFocus() }
    Column(
        Modifier.fillMaxSize().padding(top = 26.dp, end = 40.dp),
        Arrangement.spacedBy(14.dp),
    ) {
        WithBoundedText {
            Text(movie.name, Modifier.testTag(MOVIES_CARD_TAG), style = cadranTitle(22.sp), maxLines = 4, overflow = TextOverflow.Ellipsis)
            place.category?.name?.let { Text(it, color = CadranColors.TextSecondary, style = cadranText(13.sp), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        // The room the focused button grows into: the scroll would cut it.
        if (read != null) Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 10.dp), Arrangement.spacedBy(10.dp)) {
            val stopped = read.firstOrNull()
            if (stopped != null) {
                Button(onClick = { onPlay(movie, stopped) }, Modifier.focusRequester(focus).testTag(MOVIES_RESUME_TAG), colors = cadranButtonColors()) {
                    Text(stringResource(Res.string.movies_resume, shownPosition(stopped)))
                }
                Button(onClick = { onPlay(movie, 0) }, Modifier.testTag(MOVIES_FROM_START_TAG), colors = cadranButtonColors()) { Text(stringResource(Res.string.movies_from_start)) }
            } else {
                Button(onClick = { onPlay(movie, 0) }, Modifier.focusRequester(focus).testTag(MOVIES_PLAY_TAG), colors = cadranButtonColors()) { Text(stringResource(Res.string.movies_play)) }
            }
        }
        WithBoundedText { Text(stringResource(Res.string.movies_card_help), color = CadranColors.TextSecondary, style = cadranText(11.sp)) }
    }
}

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
internal const val MOVIES_LIST_TAG = "movies-list"
internal const val MOVIES_TITLE_TAG = "movies-title"
internal const val MOVIES_CARD_TAG = "movies-card"
internal const val MOVIES_RESUME_TAG = "movies-resume"
internal const val MOVIES_FROM_START_TAG = "movies-from-start"
internal const val MOVIES_PLAY_TAG = "movies-play"
