package io.github.zimbrel.qorvel.ui.movies

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.logo.logoPicture
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.Sign
import io.github.zimbrel.qorvel.ui.SignImage
import io.github.zimbrel.qorvel.ui.live.menuLabel
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.live.touched
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.stringResource

/** Where the screens take the posters: [addressOf] a movie as its catalogue gives it, which may bear the account of the viewer, and what loads them. */
@Stable
class MoviePosters(internal val addressOf: suspend (MovieTitle) -> String?, internal val loader: suspend () -> LogoLoader) {
    /** Those that are elsewhere, loaded and kept with these. */
    fun at(addressOf: suspend (MovieTitle) -> String?) = MoviePosters(addressOf, loader)
}

/** The posters of the app, null where it has none: the titles are alone then. */
val LocalMoviePosters = staticCompositionLocalOf<MoviePosters?> { null }

/**
 * Reads the posters of the movies that are in sight once nothing moves any more: neither those a list makes ready beyond its edge, nor
 * those that run under the finger, are asked for.
 */
@Stable
internal class PosterReads(internal val posters: MoviePosters?, private val scrolls: List<ScrollableState>) {
    var loader by mutableStateOf<LogoLoader?>(null)
        private set

    suspend fun run() {
        loader = posters?.loader?.invoke()
    }

    /** With [also], the scroll of the row the poster is in. */
    suspend fun awaitRest(also: ScrollableState?) {
        fun isMoving() = scrolls.any { it.isScrollInProgress } || also?.isScrollInProgress == true
        while (true) {
            snapshotFlow { isMoving() }.first { !it }
            delay(RESTS_AFTER)
            if (!isMoving()) return
        }
    }

    private companion object {
        /** Longer than between two throws of a finger. */
        val RESTS_AFTER = 150.milliseconds
    }
}

@Composable
internal fun rememberPosterReads(vararg scrolls: ScrollableState): PosterReads {
    val posters = LocalMoviePosters.current
    val reads = remember(posters, *scrolls) { PosterReads(posters, scrolls.toList()) }
    LaunchedEffect(reads) { reads.run() }
    return reads
}

@Composable
internal fun PosterReads.picture(movie: MovieTitle, height: Dp, isInSight: Boolean, row: ScrollableState?): ImageBitmap? = key(movie) {
    val address by produceState<String?>(null, this, isInSight) {
        if (value != null || !isInSight || posters == null) return@produceState
        awaitRest(row)
        value = posters.addressOf(movie)
    }
    val logo = remember(address) { Logo.of(address) }
    val its = loader
    if (logo == null || its == null) null
    else logoPicture(logo, its, with(LocalDensity.current) { height.toPx() }.roundToInt()) { awaitRest(row) }
}

/** The poster of [movie] in its place, or the sign that stands for it. It says nothing: the title is beside it. */
@Composable
internal fun Poster(movie: MovieTitle, width: Dp, reads: PosterReads, modifier: Modifier = Modifier, row: ScrollableState? = null) {
    var isInSight by remember(movie) { mutableStateOf(false) }
    // A list measures what is beyond its edge ahead of time, and places it only once it comes in sight.
    Box(
        modifier.aspectRatio(2f / 3f).onPlaced { isInSight = true }.clip(RoundedCornerShape(8.dp)).background(CadranColors.SurfaceActive).clearAndSetSemantics {},
        Alignment.Center,
    ) {
        // As high as it is shown: a poster is half as high again as it is wide.
        when (val picture = reads.picture(movie, width * 1.5f, isInSight, row)) {
            null -> SignImage(Sign.PLAY, CadranColors.HairlineStrong, 32.sp)
            else -> Image(picture, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

/** A movie of a row or of a grid: its poster, its title and, where it was begun, how far it went, and the name of its [source] where that is to be told. [onMenu] is as that of a line of the channels. */
@Composable
internal fun MovieCard(movie: MovieTitle, width: Dp, reads: PosterReads, onOpen: () -> Unit, modifier: Modifier = Modifier, resume: MovieResume? = null, row: ScrollableState? = null, onMenu: (() -> Unit)? = null, source: String? = null) {
    val stopped = resume?.takeIf { it.positionMs > 0 }?.let { stringResource(LocalTitleWords.current.stoppedAt, shownPosition(it.positionMs)) }
    Column(
        modifier.touched(onMenu, menuLabel(movie.title), onClick = onOpen).semantics { stopped?.let { stateDescription = it } }.padding(bottom = 8.dp),
        Arrangement.spacedBy(6.dp),
    ) {
        Poster(movie, width, reads, Modifier.fillMaxWidth(), row)
        resume?.durationMs?.takeIf { it > 0 }?.let { length ->
            Box(Modifier.fillMaxWidth().height(3.dp).background(CadranColors.HairlineStrong)) {
                Box(Modifier.fillMaxWidth((resume.positionMs.toFloat() / length).coerceIn(0f, 1f)).height(3.dp).background(LocalUiAppColors.current.accent))
            }
        }
        BasicText(movie.title, style = text(13, CadranColors.Text, FontWeight.Bold), maxLines = 3, overflow = TextOverflow.Ellipsis)
        source?.let { BasicText(it, style = text(12, CadranColors.TextSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

/** A place in a movie, as its line and its sheet write it. The TV's, until both read this one. */
internal fun shownPosition(positionMs: Long): String {
    val seconds = positionMs / 1000
    val hours = seconds / 3600
    val minutes = seconds % 3600 / 60
    fun two(value: Long) = value.toString().padStart(2, '0')
    return if (hours > 0) "$hours:${two(minutes)}:${two(seconds % 60)}" else "$minutes:${two(seconds % 60)}"
}
