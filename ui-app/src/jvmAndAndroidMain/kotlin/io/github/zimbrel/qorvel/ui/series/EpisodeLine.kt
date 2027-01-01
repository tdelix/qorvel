package io.github.zimbrel.qorvel.ui.series

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.sources.EpisodeEntry
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.series_episode_seen
import io.github.zimbrel.qorvel.resources.series_episode_stopped_at
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.Sign
import io.github.zimbrel.qorvel.ui.SignImage
import io.github.zimbrel.qorvel.ui.live.menuLabel
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.live.touched
import io.github.zimbrel.qorvel.ui.movies.MovieTitle
import io.github.zimbrel.qorvel.ui.movies.PosterReads
import io.github.zimbrel.qorvel.ui.movies.picture
import io.github.zimbrel.qorvel.ui.movies.shownLength
import io.github.zimbrel.qorvel.ui.movies.shownPosition
import kotlin.time.Duration.Companion.milliseconds
import org.jetbrains.compose.resources.stringResource

/**
 * One episode of [series]: its image, its number and its title, and what is left to know of it: where it stopped, else that it was seen, else
 * how long it is. A touch plays it from where it stopped. [onMenu] is as that of a line of the channels.
 */
@Composable
internal fun EpisodeLine(series: MovieTitle, episode: EpisodeEntry, marks: EpisodeMarks, reads: PosterReads, isPlaying: Boolean, isToWatch: Boolean, onMenu: (() -> Unit)?, onClick: () -> Unit) {
    val title = titleOf(episode, series.title)
    val accent = LocalUiAppColors.current.accent
    val resume = marks.resumes[episode.key]
    val face = if (isPlaying || isToWatch) Modifier.background(CadranColors.SurfaceActive) else Modifier
    Row(
        Modifier.fillMaxWidth().then(face).touched(onMenu, menuLabel(nameOf(episode, series.title)), onClick = onClick).semantics { if (isPlaying) selected = true }
            .heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Still(series, episode, reads, isPlaying)
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
            // Without a title, its number is its name: it is not written twice.
            val name = if (title.isEmpty()) unnamed(episode) else listOfNotNull(episode.number?.toString(), title).joinToString(" · ")
            BasicText(name, style = text(15, if (isPlaying || isToWatch) accent else CadranColors.Text, FontWeight.Bold), maxLines = 3, overflow = TextOverflow.Ellipsis)
            Standing(episode, resume, isSeen = episode.key in marks.seen)
            Share(resume, Modifier.widthIn(max = 220.dp).fillMaxWidth())
        }
    }
}

@Composable
private fun Standing(episode: EpisodeEntry, resume: MovieResume?, isSeen: Boolean) {
    val style = text(13, CadranColors.TextSecondary)
    if (resume != null) {
        val stopped = shownPosition(resume.positionMs)
        val said = stringResource(Res.string.series_episode_stopped_at, stopped)
        val length = resume.durationMs ?: episode.durationMs
        BasicText(if (length == null) stopped else "$stopped / ${shownPosition(length)}", Modifier.semantics { contentDescription = said }, style = style)
    } else if (isSeen) {
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            SignImage(Sign.SEEN, CadranColors.TextSecondary, 14.sp)
            BasicText(stringResource(Res.string.series_episode_seen), style = style)
        }
    } else {
        episode.durationMs?.milliseconds?.takeIf { it.inWholeMinutes > 0 }?.let { BasicText(shownLength(it), style = style) }
    }
}

/** Its image, or an outline with its number where there is none. Not read aloud. */
@Composable
private fun Still(series: MovieTitle, episode: EpisodeEntry, reads: PosterReads, isPlaying: Boolean) {
    val asked = remember(series, episode) { MovieTitle(series.sourceId, MovieEntry(episode.key, episode.title, null, episode.extension), seriesKey = series.entry.key) }
    var isInSight by remember(asked) { mutableStateOf(false) }
    val picture = reads.picture(asked, STILL_WIDTH / STILL_RATIO, isInSight, row = null)
    val face = if (picture == null) Modifier.outlined() else Modifier.clip(RoundedCornerShape(STILL_CORNER)).background(CadranColors.SurfaceActive)
    Box(Modifier.width(STILL_WIDTH).aspectRatio(STILL_RATIO).onPlaced { isInSight = true }.then(face).clearAndSetSemantics {}, Alignment.Center) {
        if (picture != null) {
            // A poster in the place of a still is shown whole.
            val isWide = picture.width.toFloat() / picture.height in 1.3f..2.4f
            Image(picture, contentDescription = null, Modifier.fillMaxSize(), contentScale = if (isWide) ContentScale.Crop else ContentScale.Fit)
        }
        if (isPlaying) SignImage(Sign.PLAY, LocalUiAppColors.current.accent, 22.sp)
        else if (picture == null) episode.shortNumber?.let { BasicText(it, style = text(13, CadranColors.TextSecondary, FontWeight.Bold), maxLines = 1) }
    }
}

private fun Modifier.outlined() = drawBehind {
    val dash = 3.dp.toPx()
    drawRoundRect(CadranColors.HairlineStrong, cornerRadius = CornerRadius(STILL_CORNER.toPx()), style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash))))
}

private val STILL_WIDTH = 88.dp
private val STILL_CORNER = 6.dp
private const val STILL_RATIO = 16f / 9f
