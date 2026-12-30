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
import io.github.zimbrel.qorvel.ui.live.isCatalogue
import io.github.zimbrel.qorvel.ui.movies.MoviePlaying
import io.github.zimbrel.qorvel.ui.reminders.ToldReminders

/**
 * Between the movies, the series and the rest of the window, one alone plays: the channel stops as either of them is opened, their catalogue being asked
 * for while nothing plays only, and the movie or the episode as they are left. The channel is a click away, by the bar under them.
 */
@Composable
internal fun OneAtATime(playing: DesktopPlaying, entry: MainEntry) = LaunchedEffect(playing, entry) {
    if (!entry.isCatalogue) return@LaunchedEffect playing.movie.close()
    playing.live.release()
    playing.movie.closeOther(series = entry == MainEntry.SERIES)
}

/** The movies or the series in [content], shown while the window is and given what plays them: the one that was stopped as it was minimised goes on. */
@Composable
internal fun TitlesPage(playing: DesktopPlaying, content: @Composable (MoviePlaying) -> Unit) {
    val movie = playing.movie
    val session by movie.opened.collectAsState()
    val ended by movie.ended.collectAsState()
    // The computer may have slept without this screen knowing.
    LaunchedEffect(movie, session == null) { if (session == null) movie.resume() }
    val shown = remember(movie, session, ended) { MoviePlaying(session, { modifier -> Picture(movie::bind, movie::unbind, modifier, playing.isMuted) }, movie::open, movie::close, ended = ended) }
    content(shown)
}

/** Stops the movie as it does a channel, once nobody touched the window for as long as the settings say. */
@Composable
internal fun MovieIdle(session: DesktopSession, told: ToldReminders) {
    val movie = session.playing.movie.opened.collectAsState().value ?: return
    val idle = remember(movie) { IdleStop(IdleSource(session.data.idleStop(), session.playing.touches) { told.isTelling }, movie.wanted, movie.playback) }
    LaunchedEffect(idle) { idle.run { session.playing.leave() } }
    idle.left?.let { IdleWarning(it, idle::touch) }
}
