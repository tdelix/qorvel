package io.github.zimbrel.qorvel.tv.movies

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.sources.MovieEntry

/**
 * The movies of the source on the whole screen, and the movie that plays over them. Nothing of the live is here: whoever opens it closes the
 * live first, and opens it again once this is gone.
 *
 * @param onTop Back, or the arrow to the start, on the categories: only the rail is above, and no movie plays.
 * @param onPlaying a movie plays, or does not any more: told once, then told again at once if it leaves with this.
 * @param place where the remote is in them, kept by whoever leaves them for the search.
 * @param onSearch as that of [MoviesScreen].
 * @param hasRemote false while the rail over it has the keys.
 */
@Composable
internal fun MoviesHost(source: MoviesSource, level: RenderLevel, place: MoviesPlace, onTop: () -> Unit, onSearch: () -> Unit, onPlaying: (Boolean) -> Unit, modifier: Modifier = Modifier, hasRemote: Boolean = true) {
    var playing by remember { mutableStateOf<Pair<MovieEntry, Long>?>(null) }
    val current = playing
    val last = place.last
    // What played when the screens were made again plays on, from where it stopped, if the profile is shown it still.
    val kept = remember(last) { arrayOf(last.playing) }
    LaunchedEffect(source) {
        val again = kept[0] ?: return@LaunchedEffect
        val isShown = source.isShown(again)
        // Once: the movie that is left plays no more, whatever is made again meanwhile.
        kept[0] = null
        if (isShown) playing = again to (source.player.resumeOf(again)?.positionMs ?: 0L)
    }
    // Told for those who make these screens again; what is left behind plays no more.
    SideEffect { last.playing = playing?.first }
    DisposableEffect(last) { onDispose { last.playing = null } }
    if (current == null) {
        MoviesScreen(source, level, place, onTop, onSearch, modifier, hasRemote) { movie, from -> playing = movie to from }
    } else {
        PlayingOver(source.player, current.first, current.second, level, onPlaying) { playing = null }
    }
}

/** [movie] in the place of the screen it was chosen on, [onPlaying] being told as [MoviesHost] says, and [onEnd] as [MoviePlayerScreen] does. */
@Composable
internal fun PlayingOver(player: MoviePlayerSource, movie: MovieEntry, startMs: Long, level: RenderLevel, onPlaying: (Boolean) -> Unit, onEnd: (() -> Unit)? = null, onClose: () -> Unit) {
    val told by rememberUpdatedState(onPlaying)
    DisposableEffect(Unit) {
        told(true)
        onDispose { told(false) }
    }
    MoviePlayerScreen(player, movie, startMs, level, onEnd, onClose)
}
