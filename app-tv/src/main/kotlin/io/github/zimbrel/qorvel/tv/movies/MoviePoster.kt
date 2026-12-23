package io.github.zimbrel.qorvel.tv.movies

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.ui.FilmSign
import io.github.zimbrel.qorvel.tv.ui.LocalScreenMargin
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.CadranRadius
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Whether the remote rests: no poster is asked for while it goes by, neither from the network, nor from the disk, nor its address. */
@Stable
internal class RemoteRest {
    private var isDown by mutableStateOf(false)
    private var presses by mutableIntStateOf(0)

    /** The keys that move the remote, as they go down and up. */
    fun onKey(event: KeyEvent) {
        if (event.key !in ARROWS) return
        isDown = event.type == KeyEventType.KeyDown
        if (isDown) presses++
    }

    /** The key that is down is let go of elsewhere. */
    fun release() {
        isDown = false
    }

    /** Until no arrow was down for [RESTS_AFTER]. */
    suspend fun await() {
        while (true) {
            snapshotFlow { isDown }.first { !it }
            val before = presses
            withTimeoutOrNull(RESTS_AFTER) { snapshotFlow { presses }.first { it != before } } ?: return
        }
    }

    private companion object {
        val ARROWS = setOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight)
        val RESTS_AFTER = 300.milliseconds
    }
}

/** Where the posters seen are, for one in memory to show at once; null for a movie without any. For the composition only. */
internal class SeenPosters {
    private val logos = object : LinkedHashMap<String, Logo?>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, Logo?>) = size > KEPT
    }

    operator fun contains(movie: MovieEntry) = logos.containsKey(movie.key)

    operator fun get(movie: MovieEntry): Logo? = logos[movie.key]

    operator fun set(movie: MovieEntry, logo: Logo?) {
        logos[movie.key] = logo
    }

    private companion object {
        const val KEPT = 1_000
    }
}

internal sealed interface PosterPicture {
    /** Not there yet. */
    data object Awaited : PosterPicture

    /** There is none, or none that can be had. */
    data object Missing : PosterPicture

    class Read(val image: ImageBitmap) : PosterPicture
}

/** Reads the posters of a screen; [loader] is null until the render level of the device is known. */
@Stable
internal class PosterReads(val loader: LogoLoader?, private val source: MoviePosters, private val seen: SeenPosters, val rest: RemoteRest) {

    /** What is known at once of that of [movie]. */
    fun known(movie: MovieEntry, loader: LogoLoader, px: Int): PosterPicture {
        if (movie !in seen) return PosterPicture.Awaited
        val logo = seen[movie] ?: return PosterPicture.Missing
        return loader.cached(logo, px)?.let(PosterPicture::Read) ?: if (loader.isMissing(logo)) PosterPicture.Missing else PosterPicture.Awaited
    }

    /** How long a poster that could not be had waits before one more try. */
    val retryAfter get() = source.retryAfter

    /** Whether [movie] has an address, which a refusal may have put off: one without is not asked for again. */
    fun hasAddress(movie: MovieEntry): Boolean = movie in seen && seen[movie] != null

    suspend fun read(movie: MovieEntry, loader: LogoLoader, px: Int): PosterPicture {
        if (movie !in seen) seen[movie] = source.addressOf(movie)
        val logo = seen[movie] ?: return PosterPicture.Missing
        return loader.load(logo, px)?.let(PosterPicture::Read) ?: if (loader.isMissing(logo)) PosterPicture.Missing else PosterPicture.Awaited
    }
}

/** Those of [source] at [level], [seen] and [rest] being kept by the screen. */
@Composable
internal fun rememberPosters(source: TitlesSource, level: RenderLevel, seen: SeenPosters, rest: RemoteRest): PosterReads {
    val loader by produceState<LogoLoader?>(null, source, level) { value = source.posters.loader() }
    return remember(loader, source, seen, rest) { PosterReads(loader, source.posters, seen, rest) }
}

/**
 * The poster of [movie], [height] high; until it is there an empty tile, with a film when it cannot be had, the title being written beside
 * it. [share] of it is seen, null when that is not known. Not read aloud: what holds it says the title.
 *
 * @param smaller the height of one that may be in memory, to stand for it meanwhile.
 * @param isInSight false: it is not to be asked for, what is asked is given up.
 */
@Composable
internal fun Poster(movie: MovieEntry, reads: PosterReads, height: Dp, share: Float?, level: RenderLevel, modifier: Modifier = Modifier, smaller: Dp? = null, isInSight: () -> Boolean = { true }) {
    val picture = pictureOf(movie, reads, height, smaller, isInSight)
    val accent = MaterialTheme.colorScheme.primary
    Box(
        modifier.size(height * WIDTH_SHARE, height)
            .then(if (level == RenderLevel.LIGHT) Modifier else Modifier.clip(RoundedCornerShape(CadranRadius.RowMin)))
            .background(if (picture == PosterPicture.Missing) CadranColors.HairlineStrong else CadranColors.SurfaceActive)
            .clearAndSetSemantics {
                testTag = when (picture) {
                    is PosterPicture.Read -> POSTER_READ_TAG
                    PosterPicture.Missing -> POSTER_MISSING_TAG
                    PosterPicture.Awaited -> POSTER_AWAITED_TAG
                }
            },
    ) {
        when (picture) {
            is PosterPicture.Read -> Image(picture.image, contentDescription = null, Modifier.fillMaxSize(), contentScale = if (picture.image.isPoster) ContentScale.Crop else ContentScale.Fit)
            PosterPicture.Missing -> Box(Modifier.fillMaxSize(), Alignment.Center) { FilmSign(accent, height * SIGN_SHARE) }
            PosterPicture.Awaited -> Unit
        }
        if (share != null) Spacer(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(6.dp).drawBehind { drawShare(share, accent, isRound = false) })
    }
}

/** That of [movie] for its longest side to be [height], as [Poster] shows it. */
@Composable
internal fun pictureOf(movie: MovieEntry, reads: PosterReads, height: Dp, smaller: Dp?, isInSight: () -> Boolean): PosterPicture {
    val loader = reads.loader ?: return PosterPicture.Awaited
    val density = LocalDensity.current
    val scale = LocalScreenMargin.current.scale
    // In the size it has without a margin: a poster is not to be read again at each one that is tried.
    fun px(size: Dp) = (with(density) { size.toPx() } / scale).roundToInt()
    val px = px(height)
    val sight by rememberUpdatedState(isInSight)
    return key(movie.key, loader, px) {
        val known = remember { reads.known(movie, loader, px) }
        val first = remember { if (known is PosterPicture.Read || smaller == null) known else reads.known(movie, loader, px(smaller)).takeIf { it is PosterPicture.Read } ?: known }
        val picture by produceState(first) {
            var isThere = known is PosterPicture.Read
            snapshotFlow { sight() }.collectLatest { isSeen ->
                if (!isSeen || isThere) return@collectLatest
                reads.rest.await()
                var read = reads.read(movie, loader, px)
                isThere = read is PosterPicture.Read
                if (isThere || value !is PosterPicture.Read) value = read
                // Refused, it comes back by itself once its server may be asked, if it is still in sight: once, through the same turns as the others.
                if (!isThere && reads.hasAddress(movie)) {
                    delay(reads.retryAfter)
                    reads.rest.await()
                    read = reads.read(movie, loader, px)
                    isThere = read is PosterPicture.Read
                    if (isThere || value !is PosterPicture.Read) value = read
                }
            }
        }
        picture
    }
}

/** Close enough to the tile to fill it, a sliver cut off; any other is shown whole. */
private val ImageBitmap.isPoster: Boolean get() = width.toFloat() / height in 0.60f..0.75f

/** How much of a movie is seen, null when its length is not known. */
internal val MovieResume.share: Float? get() = durationMs?.takeIf { it > 0 }?.let { (positionMs.toFloat() / it).coerceIn(0f, 1f) }

/** A line [share] of which is filled, from the start of the line. */
internal fun DrawScope.drawShare(share: Float, accent: Color, isRound: Boolean) {
    val round = if (isRound) CornerRadius(size.height / 2) else CornerRadius.Zero
    val filled = size.width * share
    drawRoundRect(CadranColors.TagBorder, size = size, cornerRadius = round)
    drawRoundRect(accent, Offset(if (layoutDirection == LayoutDirection.Ltr) 0f else size.width - filled, 0f), Size(filled, size.height), round)
}

/** The height of a poster of the wall: the largest for two rows with their titles. */
internal val WALL_POSTER = 153.dp

/** Of a poster: its width over its height. */
internal const val WIDTH_SHARE = 2f / 3

/** The film of a missing one, over its height. */
private const val SIGN_SHARE = 0.18f

internal const val POSTER_READ_TAG = "poster-read"
internal const val POSTER_MISSING_TAG = "poster-missing"
internal const val POSTER_AWAITED_TAG = "poster-awaited"
