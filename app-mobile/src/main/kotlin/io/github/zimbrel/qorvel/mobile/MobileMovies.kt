package io.github.zimbrel.qorvel.mobile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalWindowInfo
import io.github.zimbrel.qorvel.tv.live.IdleSource
import io.github.zimbrel.qorvel.tv.live.IdleStop
import io.github.zimbrel.qorvel.ui.live.IdleWarning
import io.github.zimbrel.qorvel.ui.live.MainEntry
import io.github.zimbrel.qorvel.ui.movies.HeldMovies
import io.github.zimbrel.qorvel.ui.movies.LocalMoviePosters
import io.github.zimbrel.qorvel.ui.movies.MoviePlaying
import io.github.zimbrel.qorvel.ui.movies.MoviesScreen
import io.github.zimbrel.qorvel.ui.movies.MoviesSource
import io.github.zimbrel.qorvel.ui.reminders.ToldReminders

/**
 * Between the movies and the rest of the app, one alone plays: the channel stops as the movies are opened, their catalogue and their posters
 * being asked for while nothing plays only, and the movie as they are left. The channel is a touch away, by the bar under them.
 */
@Composable
internal fun OneAtATime(graph: MobileGraph, entry: MainEntry) = LaunchedEffect(graph, entry) {
    if (entry == MainEntry.MOVIES) graph.live.release() else graph.movie.close()
}

@Composable
internal fun MoviesPage(graph: MobileGraph, smallWindow: SmallWindow, source: MoviesSource, held: HeldMovies, onAddSource: () -> Unit) {
    val front by graph.inFront.collectAsState()
    LaunchedEffect(front) { if (front) graph.movie.resume() }
    if (!front) return
    val session by graph.movie.opened.collectAsState()
    val isSmall by graph.inSmallWindow.collectAsState()
    // Turned, or folded: where the movie is, is written as when the app is left.
    val size = LocalWindowInfo.current.containerSize
    LaunchedEffect(size) { graph.movie.session?.keep() }
    val playing = remember(graph, session, isSmall) {
        MoviePlaying(session, { modifier -> VideoSurface(graph.movie, modifier, smallWindow::pictureAt) }, graph.movie::open, graph.movie::close, pictureAlone = isSmall)
    }
    CompositionLocalProvider(LocalMoviePosters provides graph.posters.collectAsState().value) { MoviesScreen(source, held, playing, onAddSource) }
}

/** Keeps [window] told of the movie that plays: it stays over the other apps where the viewer wants it so, never one for adults. */
@Composable
internal fun MovieSmallWindow(graph: MobileGraph, window: SmallWindow, isWanted: Boolean) {
    val session by graph.movie.opened.collectAsState()
    val mayStayOver by graph.movieMayStayOver.collectAsState()
    SmallWindowOf(graph.movie, window, isShown = isWanted && mayStayOver != null && mayStayOver == session?.movie)
}

/** Stops the movie as it does a channel, once nobody touched the screen for as long as the settings say. */
@Composable
internal fun MovieIdle(graph: MobileGraph, told: ToldReminders, isSmall: Boolean) {
    val session = graph.movie.opened.collectAsState().value ?: return
    val idle = remember(session) { IdleStop(IdleSource(graph.data.idleStop(), graph.touches) { told.isTelling }, session.wanted, session.playback) }
    LaunchedEffect(idle) { idle.run { graph.leave() } }
    idle.left?.let { IdleWarning(it, idle::touch, isSmall = isSmall) }
}
