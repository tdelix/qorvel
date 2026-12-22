package io.github.zimbrel.qorvel.tv.movies

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.live_arrows_hint
import io.github.zimbrel.qorvel.resources.live_choose_hint
import io.github.zimbrel.qorvel.resources.live_sound_line
import io.github.zimbrel.qorvel.resources.live_subtitles_line
import io.github.zimbrel.qorvel.resources.movies_bar_move_hint
import io.github.zimbrel.qorvel.resources.movies_bar_tracks_hint
import io.github.zimbrel.qorvel.resources.movies_cannot_move
import io.github.zimbrel.qorvel.resources.movies_position
import io.github.zimbrel.qorvel.resources.remote_do_audio_track
import io.github.zimbrel.qorvel.resources.remote_do_subtitles
import io.github.zimbrel.qorvel.resources.settings_subtitles_off
import io.github.zimbrel.qorvel.tv.live.BANNER_SEPARATOR
import io.github.zimbrel.qorvel.tv.live.BannerItem
import io.github.zimbrel.qorvel.tv.live.BannerRow
import io.github.zimbrel.qorvel.tv.live.BannerTitle
import io.github.zimbrel.qorvel.tv.live.ItemButton
import io.github.zimbrel.qorvel.tv.live.Look
import io.github.zimbrel.qorvel.tv.live.PICTOGRAM_HEIGHT
import io.github.zimbrel.qorvel.tv.live.Pictogram
import io.github.zimbrel.qorvel.tv.live.bannerLineStyle
import io.github.zimbrel.qorvel.tv.live.button
import io.github.zimbrel.qorvel.tv.live.trackName
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.tv.ui.PlayerSign
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.CadranRadius
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import org.jetbrains.compose.resources.stringResource

/** Whether the bar of a movie shows, and what the remote is on in it: the movie itself, unless it went to what there is to choose. */
@Stable
internal class MovieBarState {
    var isShown by mutableStateOf(true)
        private set

    /** Whether a key called it, or kept it: Back then closes it first. */
    var isCalled by mutableStateOf(false)
        private set

    /** The item under the remote, null while its keys are those of the movie. */
    var item by mutableStateOf<BannerItem?>(null)

    /** Grows with each key: its time starts again. */
    var touches by mutableIntStateOf(0)
        private set

    fun show() {
        isShown = true
    }

    fun call() {
        isShown = true
        isCalled = true
        touches++
    }

    fun hide() {
        isShown = false
        isCalled = false
        item = null
    }
}

/** What the bar offers to choose, and what plays of it. */
internal class MovieTracks(val offered: List<PlaybackTrack>, val playing: Map<TrackKind, PlaybackTrack>) {
    val items: List<BannerItem> = listOf(BannerItem.SOUND, BannerItem.SUBTITLES).filter { of(it).isNotEmpty() }

    fun of(item: BannerItem): List<PlaybackTrack> = offered.filter { it.kind == item.kind }
}

internal val BannerItem.kind: TrackKind get() = if (this == BannerItem.SUBTITLES) TrackKind.SUBTITLE else TrackKind.AUDIO

/**
 * The bar of a movie, in the manner of the banner of the live: its [title], what it does, how far it is and what is left of it, and the sounds and the
 * subtitles there are to choose from, the remote being on [item] of them. A movie that cannot be moved in has no bar to suggest it can: that
 * is said instead. Where it is changes twice a second, read by what shows it alone.
 *
 * @param movesWithArrows [choosesWithArrows] whether the arrows do that under the mapping in use, which is then said.
 */
@Composable
internal fun MovieBar(
    title: String,
    progress: State<MovieProgress>,
    isPaused: Boolean,
    tracks: MovieTracks,
    item: BannerItem?,
    movesWithArrows: Boolean,
    choosesWithArrows: Boolean,
    onItem: (BannerItem) -> Unit,
    modifier: Modifier = Modifier,
) = WithBoundedText { scale ->
    val shape = RoundedCornerShape(CadranRadius.BannerEnd)
    val canMove by remember(progress) { derivedStateOf { progress.value.canMove } }
    Column(
        modifier.fillMaxWidth().testTag(MOVIE_BAR_TAG).background(CadranColors.Banner, shape).border(1.dp, MaterialTheme.colorScheme.primary, shape)
            .padding(start = 24.dp, end = 24.dp, top = 9.dp, bottom = 10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }) { BannerTitle(title, lines = 1, moves = true) }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (each in tracks.items) Pictogram(each.title(), Look.PLAIN, PICTOGRAM_HEIGHT * scale, itemButton(each, tracks, isFocused = each == item) { onItem(each) })
            }
        }
        if (canMove == true) Times(progress, isPaused, scale) else WholeOnly(progress, canMove, isPaused, scale)
        val hints = listOfNotNull(
            stringResource(Res.string.live_choose_hint).takeIf { item != null },
            stringResource(Res.string.live_arrows_hint).takeIf { item != null },
            stringResource(Res.string.movies_bar_move_hint).takeIf { item == null && canMove == true && movesWithArrows },
            stringResource(Res.string.movies_bar_tracks_hint).takeIf { item == null && tracks.items.isNotEmpty() && choosesWithArrows },
        )
        if (hints.isNotEmpty()) Text(
            hints.joinToString(BANNER_SEPARATOR), Modifier.padding(top = 3.dp),
            color = CadranColors.TextSecondary, style = bannerLineStyle(11.5.sp), maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The signs of a movie, each with whether it is lit: back and forward while the viewer goes that way, and in the middle what the movie does,
 * lit when it is paused. The two others are there only in a movie that can be moved in.
 */
internal fun movieSigns(canMove: Boolean, aimsForward: Boolean?, isPaused: Boolean): List<Pair<PlayerSign, Boolean>> = listOfNotNull(
    (PlayerSign.BACK to (aimsForward == false)).takeIf { canMove },
    if (isPaused) PlayerSign.PAUSE to true else PlayerSign.PLAY to false,
    (PlayerSign.FORWARD to (aimsForward == true)).takeIf { canMove },
)

/** Marks of what the keys do and not buttons: the remote never goes to them, and what they show is said elsewhere. */
@Composable
private fun Signs(canMove: Boolean, aimsForward: Boolean?, isPaused: Boolean, scale: Float) =
    Row(Modifier.clearAndSetSemantics {}, Arrangement.spacedBy(8.dp * scale), Alignment.CenterVertically) {
        for ((sign, isLit) in movieSigns(canMove, aimsForward, isPaused)) {
            PlayerSign(sign, if (isLit) MaterialTheme.colorScheme.primary else CadranColors.TextSecondary, SIGN * scale)
        }
    }

/**
 * Where the movie is, a line that fills as it goes, and what is left. Read as one, and said by itself only while the viewer chooses where to
 * go. From left to right in every language, as the keys: Left goes back.
 */
@Composable
private fun Times(progress: State<MovieProgress>, isPaused: Boolean, scale: Float) = CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
    val now = progress.value
    val length = now.durationMs ?: return@CompositionLocalProvider
    val accent = MaterialTheme.colorScheme.primary
    val at = shownPosition(now.positionMs)
    val said = stringResource(Res.string.movies_position, at, shownPosition(length))
    val share = if (length > 0) (now.positionMs.toFloat() / length).coerceIn(0f, 1f) else 0f
    Row(
        Modifier.fillMaxWidth().padding(top = 3.dp).testTag(MOVIE_TIMES_TAG).clearAndSetSemantics {
            contentDescription = said
            progressBarRangeInfo = ProgressBarRangeInfo(share, 0f..1f)
            if (now.isAimed) liveRegion = LiveRegionMode.Polite
        },
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        Signs(canMove = true, now.aimsForward, isPaused, scale)
        Text(at, color = if (now.isAimed) accent else CadranColors.Text, style = timeStyle(), maxLines = 1, softWrap = false)
        Spacer(
            Modifier.weight(1f).height(KNOB).drawBehind {
                val thick = LINE.toPx()
                val top = (size.height - thick) / 2
                val round = CornerRadius(thick / 2)
                val x = size.width * share
                drawRoundRect(CadranColors.HairlineStrong, Offset(0f, top), Size(size.width, thick), round)
                drawRoundRect(accent, Offset(0f, top), Size(x, thick), round)
                val radius = size.height / 2
                drawCircle(if (now.isAimed) accent else CadranColors.Text, radius, Offset(x.coerceIn(radius, size.width - radius), radius))
            },
        )
        Text("−${shownPosition((length - now.positionMs).coerceAtLeast(0))}", color = CadranColors.TextSecondary, style = timeStyle(), maxLines = 1, softWrap = false)
    }
}

/** What there is to say of a movie that is not moved in: where it is, and that it cannot be once that is known. */
@Composable
private fun WholeOnly(progress: State<MovieProgress>, canMove: Boolean?, isPaused: Boolean, scale: Float) = Row(Modifier.padding(top = 3.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    Signs(canMove = false, aimsForward = null, isPaused, scale)
    Text(shownPosition(progress.value.positionMs), color = CadranColors.Text, style = timeStyle(), maxLines = 1, softWrap = false)
    if (canMove == false) Text(
        stringResource(Res.string.movies_cannot_move), Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag(MOVIE_CANNOT_MOVE_TAG),
        color = CadranColors.TextSecondary, style = bannerLineStyle(13.sp), maxLines = 2, overflow = TextOverflow.Ellipsis,
    )
}

/** Its digits have one width: the line beside does not move with them. */
@Composable
private fun timeStyle() = cadranText(16.sp).copy(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum")

@Composable
private fun BannerItem.title() = stringResource(if (this == BannerItem.SUBTITLES) Res.string.remote_do_subtitles else Res.string.remote_do_audio_track)

@Composable
private fun itemButton(item: BannerItem, tracks: MovieTracks, isFocused: Boolean, does: () -> Unit): ItemButton {
    val playing = tracks.playing[item.kind]?.let { trackName(it, tracks.of(item)) }
    val said = if (item == BannerItem.SUBTITLES) {
        stringResource(Res.string.live_subtitles_line, playing ?: stringResource(Res.string.settings_subtitles_off))
    } else {
        playing?.let { stringResource(Res.string.live_sound_line, it) } ?: item.title()
    }
    return ItemButton(
        isFocused,
        Modifier.testTag(if (item == BannerItem.SUBTITLES) MOVIE_SUBTITLES_TAG else MOVIE_SOUND_TAG).clearAndSetSemantics {
            contentDescription = said
            button(isFocused, does)
        },
    )
}

/** The remote on the first item, on none of them where it was on one. */
internal fun MovieBarState.climb(items: List<BannerItem>) {
    item = if (item == null) items.firstOrNull() else null
}

/** The remote on the next item, or on the one before. */
internal fun MovieBarState.step(items: List<BannerItem>, forward: Boolean) {
    item = BannerRow(items, item).step(forward).focused
}

private val LINE = 5.dp
private val KNOB = 11.dp
private val SIGN = 20.dp

internal const val MOVIE_BAR_TAG = "movie-bar"
internal const val MOVIE_TIMES_TAG = "movie-times"
internal const val MOVIE_CANNOT_MOVE_TAG = "movie-cannot-move"
internal const val MOVIE_SOUND_TAG = "movie-sound"
internal const val MOVIE_SUBTITLES_TAG = "movie-subtitles"
