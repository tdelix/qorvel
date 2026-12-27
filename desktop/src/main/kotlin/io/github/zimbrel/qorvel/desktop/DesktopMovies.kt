package io.github.zimbrel.qorvel.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import io.github.zimbrel.qorvel.tv.live.IdleSource
import io.github.zimbrel.qorvel.tv.live.IdleStop
import io.github.zimbrel.qorvel.ui.live.IdleWarning
import io.github.zimbrel.qorvel.ui.live.MainEntry
import io.github.zimbrel.qorvel.ui.movies.HeldMovies
import io.github.zimbrel.qorvel.ui.movies.MoviePlaying
import io.github.zimbrel.qorvel.ui.movies.MoviesScreen
import io.github.zimbrel.qorvel.ui.movies.MoviesSource
import io.github.zimbrel.qorvel.ui.reminders.ToldReminders

/**
 * Between the movies and the rest of the window, one alone plays: the channel stops as the movies are opened, their catalogue being asked
 * for while nothing plays only, and the movie as they are left. The channel is a click away, by the bar under them.
 */
@Composable
internal fun OneAtATime(playing: DesktopPlaying, entry: MainEntry) = LaunchedEffect(playing, entry) {
    if (entry == MainEntry.MOVIES) playing.live.release() else playing.movie.close()
}

/** The movies, shown while the window is: the one that was stopped as it was minimised goes on. */
@Composable
internal fun MoviesPage(playing: DesktopPlaying, source: MoviesSource, held: HeldMovies, onAddSource: () -> Unit) {
    val movie = playing.movie
    val session by movie.opened.collectAsState()
    // The computer may have slept without this screen knowing.
    LaunchedEffect(movie, session == null) { if (session == null) movie.resume() }
    val shown = remember(movie, session) { MoviePlaying(session, { modifier -> Picture(movie::bind, movie::unbind, modifier, playing.isMuted) }, movie::open, movie::close) }
    MoviesScreen(source, held, shown, onAddSource)
}

/** Stops the movie as it does a channel, once nobody touched the window for as long as the settings say. */
@Composable
internal fun MovieIdle(session: DesktopSession, told: ToldReminders) {
    val movie = session.playing.movie.opened.collectAsState().value ?: return
    val idle = remember(movie) { IdleStop(IdleSource(session.data.idleStop(), session.playing.touches) { told.isTelling }, movie.wanted, movie.playback) }
    LaunchedEffect(idle) { idle.run { session.playing.leave() } }
    idle.left?.let { IdleWarning(it, idle::touch) }
}
