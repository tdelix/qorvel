package io.github.zimbrel.qorvel.tv.movies

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.tv.live.LiveInset
import io.github.zimbrel.qorvel.tv.live.backgroundAround
import io.github.zimbrel.qorvel.tv.ui.LINES_TOP
import io.github.zimbrel.qorvel.tv.ui.rememberStepBack

/**
 * The page of one movie that was found, on the whole screen, and the movie that plays over it. A channel may play on in its window beside the
 * page, but not under the movie.
 *
 * @param onBack Back, or the arrow to the start, on the page.
 * @param onStart the movie is about to play, before anything of it is asked for: what plays is to be closed now.
 * @param onPlaying as that of [MoviesHost].
 * @param inset where the picture of the channel is, null without one.
 */
@Composable
internal fun FoundMovieHost(source: MoviesSource, found: ShelvedMovie, level: RenderLevel, onBack: () -> Unit, onStart: () -> Unit, onPlaying: (Boolean) -> Unit, inset: LiveInset? = null) {
    var playing by remember { mutableStateOf<PlayedFrom?>(null) }
    val told by rememberUpdatedState(onPlaying)
    val chosen = playing
    val seen = remember { SeenPosters() }
    val rest = remember { RemoteRest() }
    val movie = found.movie
    val menus = rememberTitlesMenus()
    val lists = rememberListGestures(source.lists, menus)
    if (chosen == null) {
        BackHandler { if (!menus.onBack()) onBack() }
        val stepBack = rememberStepBack(onBack)
        val towardsStart = arrowTowardsStart()
        val focus = remember { FocusRequester() }
        Box(Modifier.fillMaxSize().backgroundAround(inset).testTag(FOUND_MOVIE_TAG).onPreviewKeyEvent { menus.onKey(it, towardsStart) }.onKeyEvent(stepBack::onKey)) {
            Box(if (inset == null) Modifier.fillMaxSize() else Modifier.width(PAGE_WIDTH).fillMaxHeight()) {
                val posters = rememberPosters(source, level, seen, rest)
                Card(movie, source, found.category?.let { MovieCategory(found.movie.categoryKey, it) }, posters, level, focus, lists, isNarrow = inset != null) { _, start ->
                    onStart()
                    playing = PlayedFrom(start)
                }
            }
            menus.Content(level, top = inset?.let { it.bottom + UNDER_THE_PICTURE } ?: LINES_TOP)
            lists.Content()
        }
    } else {
        DisposableEffect(Unit) {
            told(true)
            onDispose { told(false) }
        }
        MoviePlayerScreen(source.player, movie, chosen.startMs, level) { playing = null }
    }
}

/** Between the picture of the channel and a menu. */
private val UNDER_THE_PICTURE = 12.dp

/** Up to the window of the channel. */
private val PAGE_WIDTH = 600.dp

internal const val FOUND_MOVIE_TAG = "found-movie"

/** That a movie plays, from [startMs] as [MoviePlayerScreen] is told. */
private class PlayedFrom(val startMs: Long?)
