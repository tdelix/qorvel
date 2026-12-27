package io.github.zimbrel.qorvel.tv.series

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.classify.EpisodeTitles
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.sources.EpisodeEntry
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.series_episode
import io.github.zimbrel.qorvel.resources.series_episode_seen
import io.github.zimbrel.qorvel.resources.series_episode_stopped_at
import io.github.zimbrel.qorvel.resources.series_episode_unnamed
import io.github.zimbrel.qorvel.tv.movies.PosterPicture
import io.github.zimbrel.qorvel.tv.movies.PosterReads
import io.github.zimbrel.qorvel.tv.movies.drawShare
import io.github.zimbrel.qorvel.tv.movies.pictureOf
import io.github.zimbrel.qorvel.tv.movies.share
import io.github.zimbrel.qorvel.tv.movies.shownLength
import io.github.zimbrel.qorvel.tv.movies.shownPosition
import io.github.zimbrel.qorvel.tv.ui.CheckSign
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.CadranRadius
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranFocusColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import kotlin.time.Duration.Companion.milliseconds
import org.jetbrains.compose.resources.stringResource

/** What the profile in use did with the episodes of a series, by their keys: where it stopped them, and those [seen] to their end that it did not begin again. */
@Immutable
internal class EpisodeMarks(val resumes: Map<String, MovieResume>, everSeen: Set<String>) {
    val seen: Set<String> = everSeen - resumes.keys
}

/** Its title, or what there is in its place. */
@Composable
internal fun nameOf(episode: EpisodeEntry, series: MovieEntry): String = titleOf(episode, series).ifEmpty { unnamed(episode) }

@Composable
private fun titleOf(episode: EpisodeEntry, series: MovieEntry): String = remember(episode) { EpisodeTitles.shown(episode.title, series.name) }

@Composable
private fun unnamed(episode: EpisodeEntry): String = episode.number?.let { stringResource(Res.string.series_episode, it) } ?: stringResource(Res.string.series_episode_unnamed)

/** Its place in the series. */
internal val EpisodeEntry.place: String get() = listOfNotNull("S$season", shortNumber).joinToString(" ")

/** Its place in its season, null for one without a number. */
private val EpisodeEntry.shortNumber: String? get() = number?.let { "E$it" }

/**
 * One episode: its number, its image, its title, whole wherever the remote is for no line to move with it, and what is left to know of it: where it stopped, else that it was seen, else how long it is.
 *
 * @param onHeld a long OK, null where it is an OK as another.
 * @param isInSight as that of a poster.
 */
@Composable
internal fun EpisodeLine(
    episode: EpisodeEntry, series: MovieEntry, marks: EpisodeMarks, images: PosterReads, level: RenderLevel, modifier: Modifier,
    onHeld: (() -> Unit)?, isInSight: () -> Boolean, onClick: () -> Unit,
) = SeriesLine(level, isSelected = false, onClick, modifier, onHeld) { isFocused ->
    val content = if (isFocused) cadranFocusColors().focusedContent else CadranColors.Text
    val quiet = if (isFocused) content else CadranColors.TextSecondary
    val title = titleOf(episode, series)
    val resume = marks.resumes[episode.key]
    Row(Modifier.fillMaxWidth().heightIn(min = 42.dp).padding(horizontal = 8.dp, vertical = 5.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        // Without a title, its number is its name: it is not read twice.
        Text(
            episode.number?.toString().orEmpty(), Modifier.widthIn(min = 24.dp).then(if (title.isEmpty()) Modifier.clearAndSetSemantics {} else Modifier),
            color = content, textAlign = TextAlign.Center, style = cadranTitle(15.sp), maxLines = 1,
        )
        Still(episode, images, quiet, level, isInSight)
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
            Text(
                title.ifEmpty { unnamed(episode) }, color = content, fontStyle = if (title.isEmpty()) FontStyle.Italic else null,
                style = cadranTitle(14.sp), maxLines = 3, overflow = TextOverflow.Ellipsis,
            )
            resume?.share?.let { ShareLine(it, Modifier.widthIn(max = 220.dp).fillMaxWidth(), if (isFocused) content else MaterialTheme.colorScheme.primary) }
        }
        Standing(episode, resume, isSeen = episode.key in marks.seen, quiet)
    }
}

/** At the end of the line of [episode]. */
@Composable
private fun Standing(episode: EpisodeEntry, resume: MovieResume?, isSeen: Boolean, color: Color) {
    if (resume != null) {
        val stopped = shownPosition(resume.positionMs)
        val said = stringResource(Res.string.series_episode_stopped_at, stopped)
        val length = resume.durationMs ?: episode.durationMs
        Text(if (length == null) stopped else "$stopped / ${shownPosition(length)}", Modifier.semantics { contentDescription = said }, color = color, style = cadranText(12.sp).copy(textDirection = TextDirection.Ltr), maxLines = 1)
    } else if (isSeen) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            CheckSign(color, 13.dp)
            Text(stringResource(Res.string.series_episode_seen), color = color, style = cadranText(12.sp), maxLines = 1)
        }
    } else {
        episode.durationMs?.milliseconds?.takeIf { it.inWholeMinutes > 0 }?.let { Text(shownLength(it), color = color, style = cadranText(12.sp), maxLines = 1) }
    }
}

/** How much was seen, [color] standing for it. */
@Composable
internal fun ShareLine(share: Float, modifier: Modifier, color: Color) = Spacer(modifier.height(3.dp).drawBehind { drawShare(share, color) })

/** The image of [episode]; an outline with its number when there is none, or none that can be had. Not read aloud. */
@Composable
private fun Still(episode: EpisodeEntry, images: PosterReads, color: Color, level: RenderLevel, isInSight: () -> Boolean) {
    val asked = remember(episode) { MovieEntry(episode.key, episode.title, null, episode.extension) }
    val picture = pictureOf(asked, images, STILL_WIDTH, smaller = null, isInSight)
    Box(
        Modifier.size(STILL_WIDTH, STILL_HEIGHT)
            .then(if (level == RenderLevel.LIGHT) Modifier else Modifier.clip(RoundedCornerShape(STILL_CORNER)))
            .then(if (picture == PosterPicture.Missing) Modifier.outlined(color) else Modifier.background(CadranColors.SurfaceActive))
            .clearAndSetSemantics { testTag = if (picture == PosterPicture.Missing) STILL_MISSING_TAG else if (picture is PosterPicture.Read) STILL_READ_TAG else STILL_AWAITED_TAG },
        Alignment.Center,
    ) {
        when (picture) {
            is PosterPicture.Read -> Image(picture.image, contentDescription = null, Modifier.fillMaxSize(), contentScale = if (picture.image.isWide) ContentScale.Crop else ContentScale.Fit)
            PosterPicture.Missing -> episode.shortNumber?.let { Text(it, color = color, style = cadranTitle(11.sp), maxLines = 1) }
            PosterPicture.Awaited -> Unit
        }
    }
}

private fun Modifier.outlined(color: Color) = drawBehind {
    val width = 1.dp.toPx()
    val dash = 3.dp.toPx()
    drawRoundRect(color, cornerRadius = CornerRadius(STILL_CORNER.toPx()), style = Stroke(width * 2, pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash))))
}

/** Close enough to the tile to fill it; any other, as a poster, is shown whole. */
private val ImageBitmap.isWide: Boolean get() = width.toFloat() / height in 1.3f..2.4f

/** One line of the page that the remote can reach, as low as its [content]: a season, or an episode. */
@Composable
internal fun SeriesLine(level: RenderLevel, isSelected: Boolean, onClick: () -> Unit, modifier: Modifier, onHeld: (() -> Unit)? = null, content: @Composable (isFocused: Boolean) -> Unit) {
    var isFocused by remember { mutableStateOf(false) }
    val focused = cadranFocusColors()
    Surface(
        onClick, modifier.fillMaxWidth().onFocusChanged { isFocused = it.isFocused }, onLongClick = onHeld,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(if (level == RenderLevel.LIGHT) 0.dp else CadranRadius.RowMin)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (isSelected) CadranColors.SurfaceActive else Color.Transparent,
            contentColor = CadranColors.TagText,
            focusedContainerColor = focused.focusedContainer,
            focusedContentColor = focused.focusedContent,
            pressedContainerColor = focused.focusedContainer,
            pressedContentColor = focused.focusedContent,
        ),
        // It would be cut by the edge of its column.
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) { WithBoundedText { content(isFocused) } }
}

private val STILL_WIDTH = 56.dp
private val STILL_HEIGHT = 32.dp
private val STILL_CORNER = 4.dp

internal const val STILL_READ_TAG = "still-read"
internal const val STILL_MISSING_TAG = "still-missing"
internal const val STILL_AWAITED_TAG = "still-awaited"
