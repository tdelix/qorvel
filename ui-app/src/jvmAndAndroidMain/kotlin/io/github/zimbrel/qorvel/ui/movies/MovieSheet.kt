package io.github.zimbrel.qorvel.ui.movies

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.sources.MovieDetails
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.guide_minutes
import io.github.zimbrel.qorvel.resources.movies_from_start
import io.github.zimbrel.qorvel.resources.movies_hours
import io.github.zimbrel.qorvel.resources.movies_hours_minutes
import io.github.zimbrel.qorvel.resources.movies_no_summary
import io.github.zimbrel.qorvel.resources.movies_play
import io.github.zimbrel.qorvel.resources.movies_resume
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.BackLabel
import io.github.zimbrel.qorvel.ui.BackStep
import io.github.zimbrel.qorvel.ui.HeightClass
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.WidthClass
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.live.rememberTracksMenu
import io.github.zimbrel.qorvel.ui.providerName
import io.github.zimbrel.qorvel.ui.rememberWindowSizeClass
import kotlin.time.Duration
import kotlinx.coroutines.flow.map
import org.jetbrains.compose.resources.stringResource

/** Where the viewer stopped the movie, once it was read. */
private class Stopped(val resume: MovieResume?)

/**
 * All that is known of [movie], what plays it, and its picture once it does: above the text, beside it in a wide window, alone in a window
 * that has no height for more. What its provider tells of it is asked for as the sheet opens, and not before.
 */
@Composable
internal fun MovieSheet(source: MoviesSource, movie: MovieTitle, playing: MoviePlaying, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val session = playing.session
    val details by produceState<MovieDetails?>(null, source, movie) { value = source.detailsOf(movie) }
    val stopped by produceState<Stopped?>(null, source, movie) {
        source.begun.map { all -> all.firstOrNull { it.movie.sourceId == movie.sourceId && it.movie.entry.key == movie.entry.key }?.resume }.collect { value = Stopped(it) }
    }
    val isWhole = isMovieWhole(session)
    val isWanted = session?.fullscreen?.collectAsState()?.value == true
    BackStep(session != null, playing.close)
    val size = rememberWindowSizeClass()
    // In a window without the height for anything else, the whole picture has nothing to go back to.
    val canLeaveWhole = isWanted && size.height != HeightClass.SHORT
    BackStep(canLeaveWhole) { session?.showWhole(false) }
    val drawVideo by rememberUpdatedState(playing.video)
    val isAlone by rememberUpdatedState(playing.pictureAlone)
    // Moved with the layout, never made again: the surface of the engine is bound once, whatever the size or the turn of the window.
    val picture = remember(session) {
        session?.let { its ->
            movableContentOf { m: Modifier ->
                Box(m.background(Color.Black).pointerInput(its) { detectTapGestures { its.showControls(!its.controls.value) } }) {
                    drawVideo(Modifier.fillMaxSize())
                    MovieNotice(its, isAlone)
                }
            }
        }
    }
    val tracks = rememberTracksMenu(session, session?.movie, isReachable = !playing.pictureAlone)
    if (session != null && picture != null && (isWhole || playing.pictureAlone)) {
        val onBack = { if (canLeaveWhole) session.showWhole(false) else playing.close() }
        return WholePicture(session, playing.pictureAlone, tracks, picture, onBack, modifier.movieKeys(session))
    }
    val keys = if (session == null) modifier else modifier.movieKeys(session)
    val texts: @Composable (Modifier) -> Unit = { m ->
        Column(m.padding(horizontal = 16.dp), Arrangement.spacedBy(10.dp)) {
            Named(movie, details)
            if (session == null) stopped?.let { Choices(it.resume) { from -> playing.open(movie, from) } }
            Summary(details)
        }
    }
    Column(keys.fillMaxSize()) {
        Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { if (session == null) onClose() else playing.close() }.padding(horizontal = 16.dp), Alignment.Center) { BackLabel() }
        if (size.width == WidthClass.EXPANDED || size.height == HeightClass.SHORT) {
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.weight(0.52f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (session != null && picture != null) {
                        picture(Modifier.fillMaxWidth().weight(1f, fill = false).aspectRatio(16f / 9f))
                        MovieControls(session, tracks)
                    } else Poster(movie, 240.dp, rememberPosterReads(), Modifier.weight(1f, fill = false).padding(bottom = 16.dp).widthIn(max = 240.dp))
                }
                texts(Modifier.weight(0.48f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp))
            }
        } else if (session != null && picture != null) {
            // The picture stays in sight, the text goes under the finger.
            // Never higher than the room there is: turned, the window has its new size before its new layout, and the picture would stay above it.
            picture(Modifier.align(Alignment.CenterHorizontally).aspectRatio(16f / 9f))
            MovieControls(session, tracks)
            texts(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp))
        } else if (size.width == WidthClass.MEDIUM) {
            Row(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
                Poster(movie, 168.dp, rememberPosterReads(), Modifier.padding(start = 16.dp).width(168.dp))
                texts(Modifier.weight(1f))
            }
        } else {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp), Arrangement.spacedBy(16.dp)) {
                Poster(movie, 168.dp, rememberPosterReads(), Modifier.padding(horizontal = 16.dp).width(168.dp))
                texts(Modifier)
            }
        }
    }
}

@Composable
private fun Named(movie: MovieTitle, details: MovieDetails?) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    BasicText(movie.title, Modifier.semantics { heading() }, style = text(22, CadranColors.Text, FontWeight.ExtraBold))
    val facts = listOfNotNull(details?.year?.toString(), details?.duration?.let { shownLength(it) }).joinToString(" · ")
    if (facts.isNotEmpty()) BasicText(facts, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = text(14, LocalUiAppColors.current.accent))
}

/** From where it was stopped first, if it was. */
@Composable
private fun Choices(resume: MovieResume?, onPlay: (startMs: Long) -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    if (resume == null) GuideButton(stringResource(Res.string.movies_play), isMain = true) { onPlay(0) }
    else {
        GuideButton(stringResource(Res.string.movies_resume, shownPosition(resume.positionMs)), isMain = true) { onPlay(resume.positionMs) }
        GuideButton(stringResource(Res.string.movies_from_start), isMain = false) { onPlay(0) }
    }
}

/** What the provider tells of the story, or that it tells none: said once it has answered, not while it is awaited nor when it did not. */
@Composable
private fun Summary(details: MovieDetails?) {
    if (details == null) return
    val summary = details.summary
    BasicText(
        summary?.let { providerName(it) } ?: stringResource(Res.string.movies_no_summary), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = text(15, if (summary == null) CadranColors.TextSecondary else CadranColors.Text),
    )
}

/** The TV's, until both read this one. */
@Composable
private fun shownLength(length: Duration): String {
    val hours = length.inWholeHours
    val minutes = length.inWholeMinutes % 60
    return when {
        hours == 0L -> stringResource(Res.string.guide_minutes, minutes)
        minutes == 0L -> stringResource(Res.string.movies_hours, hours)
        else -> stringResource(Res.string.movies_hours_minutes, hours, minutes)
    }
}
