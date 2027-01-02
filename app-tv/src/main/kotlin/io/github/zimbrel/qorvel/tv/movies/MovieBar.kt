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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.guide_minutes
import io.github.zimbrel.qorvel.resources.hidden_items_help
import io.github.zimbrel.qorvel.resources.live_choose_hint
import io.github.zimbrel.qorvel.resources.live_sound_line
import io.github.zimbrel.qorvel.resources.live_subtitles_line
import io.github.zimbrel.qorvel.resources.movies_bar_buttons_hint
import io.github.zimbrel.qorvel.resources.movies_bar_down_hint
import io.github.zimbrel.qorvel.resources.movies_bar_move_hint
import io.github.zimbrel.qorvel.resources.movies_bar_pause
import io.github.zimbrel.qorvel.resources.movies_bar_up_hint
import io.github.zimbrel.qorvel.resources.movies_ends_at
import io.github.zimbrel.qorvel.resources.movies_hours_minutes
import io.github.zimbrel.qorvel.resources.movies_play
import io.github.zimbrel.qorvel.resources.movies_position
import io.github.zimbrel.qorvel.resources.remote_do_audio_track
import io.github.zimbrel.qorvel.resources.remote_do_seek_back
import io.github.zimbrel.qorvel.resources.remote_do_seek_forward
import io.github.zimbrel.qorvel.resources.remote_do_subtitles
import io.github.zimbrel.qorvel.resources.settings_subtitles_off
import io.github.zimbrel.qorvel.tv.live.BANNER_SEPARATOR
import io.github.zimbrel.qorvel.tv.live.BannerItem
import io.github.zimbrel.qorvel.tv.live.BannerRow
import io.github.zimbrel.qorvel.tv.live.BannerTitle
import io.github.zimbrel.qorvel.tv.live.bannerLineStyle
import io.github.zimbrel.qorvel.tv.live.button
import io.github.zimbrel.qorvel.tv.live.trackName
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.tv.ui.PlayerSign
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.CadranRadius
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.ui.movies.rememberEnd
import kotlin.time.Instant
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What the remote may be on in the bar of a movie, but its line, from its start to its end. */
internal enum class MovieButton(val tag: String) {
    BACK("movie-back"),
    PLAY("movie-play"),
    FORWARD("movie-forward"),
    SOUND("movie-sound"),
    SUBTITLES("movie-subtitles"),
    ;

    /** Whether it lists what there is to choose. */
    val isTracks: Boolean get() = this == SOUND || this == SUBTITLES
}

/** The buttons there are: those that go back and on where the movie can be moved in, those that list where there is something to choose. */
internal fun movieButtons(canMove: Boolean, tracks: MovieTracks): List<MovieButton> = MovieButton.entries.filter {
    when (it) {
        MovieButton.BACK, MovieButton.FORWARD -> canMove
        MovieButton.PLAY -> true
        MovieButton.SOUND -> tracks.of(BannerItem.SOUND).isNotEmpty()
        MovieButton.SUBTITLES -> tracks.of(BannerItem.SUBTITLES).isNotEmpty()
    }
}

/** Whether the bar of a movie shows, and what the remote is on in it: play and pause each time it shows again. */
@Stable
internal class MovieBarState {
    var isShown by mutableStateOf(true)
        private set

    /** Whether a key called it, or kept it: Back then closes it first. */
    var isCalled by mutableStateOf(false)
        private set

    /** Whether the remote is on the line of the time, above the buttons. */
    var isOnLine by mutableStateOf(false)
        private set

    private var button by mutableStateOf(MovieButton.PLAY)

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
        to(MovieButton.PLAY)
    }

    /** The one of [buttons] under the remote, or that it goes back to from the line: play and pause once the one it was on is gone. */
    fun buttonAmong(buttons: List<MovieButton>): MovieButton = button.takeIf { it in buttons } ?: MovieButton.PLAY

    fun to(button: MovieButton) {
        this.button = button
        isOnLine = false
    }

    /** The remote on the line, or back on the button it came from. */
    fun toLine(isOn: Boolean) {
        isOnLine = isOn
    }

    /** The remote on the next of [buttons], or on the one before; at either end, it stays there. */
    fun step(buttons: List<MovieButton>, forward: Boolean) {
        BannerRow(buttons, buttonAmong(buttons)).step(forward).focused?.let(::to)
    }
}

/** What the bar offers to choose, and what plays of it. */
internal class MovieTracks(val offered: List<PlaybackTrack>, val playing: Map<TrackKind, PlaybackTrack>) {
    fun of(item: BannerItem): List<PlaybackTrack> = offered.filter { it.kind == item.kind }
}

/**
 * What the bar says that depends on what plays.
 *
 * @param cannotMove why it cannot be moved in, once that is known.
 * @param back what the button that goes back does, as [forward] the one that goes on.
 * @param isToTheMinute whether where it is is known to the minute alone: no seconds are shown.
 * @param saysTitle whether the title is read aloud as the bar shows; not where the screen says it.
 */
internal class BarWords(
    val cannotMove: StringResource,
    val back: StringResource = Res.string.remote_do_seek_back,
    val forward: StringResource = Res.string.remote_do_seek_forward,
    val isToTheMinute: Boolean = false,
    val saysTitle: Boolean = true,
)

internal val BannerItem.kind: TrackKind get() = if (this == BannerItem.SUBTITLES) TrackKind.SUBTITLE else TrackKind.AUDIO

/**
 * The bar of a movie, in the manner of the banner of the live: its [title], how far it is, what is left of it and when it ends, then its
 * [buttons], the remote being on [focused] of them, or on the line of the time where null. A movie that cannot be moved in has no line to
 * suggest it can: that is said instead. Where it is changes twice a second, read by what shows it alone. The line and the buttons go from
 * left to right in every language, as the keys.
 *
 * @param words those of a movie, or of an episode, unless told otherwise.
 * @param about what there is to say of it under its title, nothing for a movie.
 * @param opened the button whose list is open over the bar, null for none: the remote is in that list, the button is outlined alone.
 * @param onPlaced where a button is in the window.
 * @param stepsWithArrows whether Left and Right move in the bar under the mapping in use, which is then said. Up and Down always do.
 */
@Composable
internal fun MovieBar(
    title: String,
    progress: State<MovieProgress>,
    isPaused: Boolean,
    tracks: MovieTracks,
    buttons: List<MovieButton>,
    focused: MovieButton?,
    stepsWithArrows: Boolean,
    onButton: (MovieButton) -> Unit,
    modifier: Modifier = Modifier,
    words: BarWords = BarWords(LocalCatalogueWords.current.cannotMove),
    about: @Composable () -> Unit = {},
    opened: MovieButton? = null,
    onPlaced: (MovieButton, Rect) -> Unit = { _, _ -> },
) = WithBoundedText { scale ->
    val shape = RoundedCornerShape(CadranRadius.BannerEnd)
    val canMove by remember(progress) { derivedStateOf { progress.value.canMove } }
    Column(
        modifier.fillMaxWidth().testTag(MOVIE_BAR_TAG).background(CadranColors.Banner, shape).border(1.dp, MaterialTheme.colorScheme.primary, shape)
            .padding(start = 24.dp, end = 24.dp, top = 9.dp, bottom = 10.dp),
    ) {
        Box(Modifier.semantics { if (words.saysTitle) liveRegion = LiveRegionMode.Polite }) { BannerTitle(title, lines = 1, moves = true) }
        about()
        val end = rememberEnd { progress.value.run { durationMs?.takeIf { it > 0 }?.minus(positionMs) } }
        val direction = if (canMove == true) LayoutDirection.Ltr else LocalLayoutDirection.current
        CompositionLocalProvider(LocalLayoutDirection provides direction) {
            Row(Modifier.fillMaxWidth().padding(top = 3.dp), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
                if (canMove == true) Times(progress, isFocused = focused == null && opened == null, words, Modifier.weight(1f)) else WholeOnly(progress, canMove, words, Modifier.weight(1f))
                EndsAt(end)
            }
        }
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                for (each in buttons) Button(
                    each, isFocused = each == focused, isFilled = each == focused && opened == null, isOutlined = each == opened, progress, isPaused, tracks, words, scale,
                    Modifier.onGloballyPositioned { onPlaced(each, it.boundsInRoot()) },
                ) { onButton(each) }
                val hint = if (opened != null) stringResource(Res.string.hidden_items_help) else hints(focused, canMove == true, buttons.size > 1, stepsWithArrows)
                Hint(hint, isSaid = focused == null, Modifier.weight(1f))
            }
        }
    }
}

/** What the keys do from where the remote is. */
@Composable
private fun hints(focused: MovieButton?, canMove: Boolean, hasOthers: Boolean, stepsWithArrows: Boolean): String {
    return if (focused == null) {
        listOfNotNull(
            stringResource(Res.string.movies_bar_move_hint).takeIf { stepsWithArrows },
            stringResource(Res.string.movies_bar_down_hint),
        )
    } else {
        listOfNotNull(
            stringResource(Res.string.live_choose_hint),
            stringResource(Res.string.movies_bar_buttons_hint).takeIf { stepsWithArrows && hasOthers },
            stringResource(Res.string.movies_bar_up_hint).takeIf { canMove },
        )
    }.joinToString(BANNER_SEPARATOR)
}

/** [isSaid] as it changes: the remote came to the line, which says where the movie is and not what it is. */
@Composable
private fun Hint(hint: String, isSaid: Boolean, modifier: Modifier) = Text(
    hint, modifier.padding(start = 10.dp).testTag(MOVIE_HINT_TAG).semantics { if (isSaid) liveRegion = LiveRegionMode.Polite },
    color = CadranColors.TextSecondary, style = bannerLineStyle(11.5.sp), textAlign = TextAlign.End, maxLines = 2, overflow = TextOverflow.Ellipsis,
)

/** Filled under the remote, outlined while its list has it. The sign of play and pause is what OK then does; those that go back and on are lit while the viewer goes that way. */
@Composable
private fun Button(
    of: MovieButton,
    isFocused: Boolean,
    isFilled: Boolean,
    isOutlined: Boolean,
    progress: State<MovieProgress>,
    isPaused: Boolean,
    tracks: MovieTracks,
    words: BarWords,
    scale: Float,
    modifier: Modifier,
    does: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    val aimsForward by remember(progress) { derivedStateOf { progress.value.aimsForward } }
    val said = of.said(isPaused, tracks, words)
    val shape = RoundedCornerShape(CadranRadius.RowMin)
    Box(
        modifier.height(BUTTON_HEIGHT * scale).background(if (isFilled) accent else CadranColors.SurfaceActive, shape)
            .border(if (isOutlined) 2.dp else 1.dp, if (isFilled || isOutlined) accent else CadranColors.TagBorder, shape).padding(horizontal = 10.dp)
            .testTag(of.tag).clearAndSetSemantics {
                contentDescription = said
                button(isFocused, does)
                // The remote is not on it for the system, which would then say it.
                if (isFocused) liveRegion = LiveRegionMode.Polite
            },
        Alignment.Center,
    ) {
        val isLit = (of == MovieButton.BACK && aimsForward == false) || (of == MovieButton.FORWARD && aimsForward == true)
        val color = if (isFilled) CadranColors.OnAccent else if (isLit) accent else CadranColors.Text
        val sign = of.sign(isPaused)
        if (sign != null) PlayerSign(sign, color, SIGN * scale)
        else Text(of.name(), color = color, style = cadranText(12.sp).copy(fontWeight = FontWeight.Bold), maxLines = 1, softWrap = false)
    }
}

internal fun MovieButton.sign(isPaused: Boolean): PlayerSign? = when (this) {
    MovieButton.BACK -> PlayerSign.BACK
    MovieButton.PLAY -> if (isPaused) PlayerSign.PLAY else PlayerSign.PAUSE
    MovieButton.FORWARD -> PlayerSign.FORWARD
    MovieButton.SOUND, MovieButton.SUBTITLES -> null
}

@Composable
private fun MovieButton.name(): String = stringResource(if (this == MovieButton.SUBTITLES) Res.string.remote_do_subtitles else Res.string.remote_do_audio_track)

/** What is read aloud: what it does, or what plays of what it lists. */
@Composable
private fun MovieButton.said(isPaused: Boolean, tracks: MovieTracks, words: BarWords): String {
    fun playing(item: BannerItem) = tracks.playing[item.kind]?.let { it to tracks.of(item) }
    return when (this) {
        MovieButton.BACK -> stringResource(words.back)
        MovieButton.PLAY -> stringResource(if (isPaused) Res.string.movies_play else Res.string.movies_bar_pause)
        MovieButton.FORWARD -> stringResource(words.forward)
        MovieButton.SOUND -> playing(BannerItem.SOUND)?.let { (track, all) -> stringResource(Res.string.live_sound_line, trackName(track, all)) } ?: name()
        MovieButton.SUBTITLES -> stringResource(Res.string.live_subtitles_line, playing(BannerItem.SUBTITLES)?.let { (track, all) -> trackName(track, all) } ?: stringResource(Res.string.settings_subtitles_off))
    }
}

/**
 * Where the movie is, a line that fills as it goes, and what is left. Read as one, and said by itself only while the viewer chooses where to
 * go. Framed and thicker under the remote, in the room it always has.
 */
@Composable
private fun Times(progress: State<MovieProgress>, isFocused: Boolean, words: BarWords, modifier: Modifier) {
    val now = progress.value
    val length = now.durationMs ?: return
    val accent = MaterialTheme.colorScheme.primary
    val at = words.shown(now.positionMs)
    val said = stringResource(Res.string.movies_position, at, words.shown(length))
    // By whole minutes, what is left is from the minute shown.
    val left = length - if (words.isToTheMinute) now.positionMs / MINUTE_MS * MINUTE_MS else now.positionMs
    val share = if (length > 0) (now.positionMs.toFloat() / length).coerceIn(0f, 1f) else 0f
    // Around the row and not in it: nothing moves as the remote comes to it.
    val frame = if (isFocused) Modifier.drawBehind {
        val around = Offset(-FRAME.toPx(), 0f)
        val whole = Size(size.width + 2 * FRAME.toPx(), size.height)
        val round = CornerRadius(CadranRadius.RowMin.toPx())
        drawRoundRect(CadranColors.SurfaceActive, around, whole, round)
        drawRoundRect(accent, around, whole, round, Stroke(2.dp.toPx()))
    } else Modifier
    val isMarked = isFocused || now.isAimed
    Row(
        modifier.then(frame).testTag(MOVIE_TIMES_TAG).clearAndSetSemantics {
            contentDescription = said
            selected = isFocused
            progressBarRangeInfo = ProgressBarRangeInfo(share, 0f..1f)
            if (now.isAimed) liveRegion = LiveRegionMode.Polite
        },
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        Text(at, color = if (isMarked) accent else CadranColors.Text, style = timeStyle(), maxLines = 1, softWrap = false)
        Spacer(
            Modifier.weight(1f).height(KNOB).drawBehind {
                val thick = (if (isFocused) FOCUSED_LINE else LINE).toPx()
                val top = (size.height - thick) / 2
                val round = CornerRadius(thick / 2)
                val x = size.width * share
                drawRoundRect(CadranColors.HairlineStrong, Offset(0f, top), Size(size.width, thick), round)
                drawRoundRect(accent, Offset(0f, top), Size(x, thick), round)
                val radius = (if (isFocused) size.height else SMALL_KNOB.toPx()) / 2
                drawCircle(if (now.isAimed) accent else CadranColors.Text, radius, Offset(x.coerceIn(radius, size.width - radius), size.height / 2))
            },
        )
        Text("−${words.shown(left.coerceAtLeast(0))}", color = CadranColors.TextSecondary, style = timeStyle(), maxLines = 1, softWrap = false)
    }
}

/** 23:45, or 23 min where nothing finer is known. */
@Composable
private fun BarWords.shown(positionMs: Long): String {
    if (!isToTheMinute) return shownPosition(positionMs)
    val minutes = (positionMs / MINUTE_MS).toInt()
    return if (minutes < 60) stringResource(Res.string.guide_minutes, minutes) else stringResource(Res.string.movies_hours_minutes, minutes / 60, minutes % 60)
}

/** What there is to say of a movie that is not moved in: where it is, and that it cannot be once that is known. */
@Composable
private fun WholeOnly(progress: State<MovieProgress>, canMove: Boolean?, words: BarWords, modifier: Modifier) = Row(modifier, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    Text(words.shown(progress.value.positionMs), color = CadranColors.Text, style = timeStyle(), maxLines = 1, softWrap = false)
    if (canMove == false) Text(
        stringResource(words.cannotMove), Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag(MOVIE_CANNOT_MOVE_TAG),
        color = CadranColors.TextSecondary, style = bannerLineStyle(13.sp), maxLines = 2, overflow = TextOverflow.Ellipsis,
    )
}

/** When it ends, read apart from where it is: said once the reader comes to it, and never by itself as its minutes go by. */
@Composable
private fun EndsAt(end: State<Instant?>) {
    val at = end.value ?: return
    Text(
        stringResource(Res.string.movies_ends_at, LocalFormats.current.time(at)), Modifier.testTag(MOVIE_END_TAG),
        color = CadranColors.TextSecondary, style = cadranText(14.sp).copy(fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false,
    )
}

/** Its digits have one width: the line beside does not move with them. */
@Composable
private fun timeStyle() = cadranText(16.sp).copy(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum")

private const val MINUTE_MS = 60_000L
private val LINE = 5.dp
private val FOCUSED_LINE = 8.dp
private val KNOB = 16.dp
private val SMALL_KNOB = 11.dp
private val FRAME = 10.dp
private val SIGN = 16.dp
private val BUTTON_HEIGHT = 25.dp

internal const val MOVIE_BAR_TAG = "movie-bar"
internal const val MOVIE_TIMES_TAG = "movie-times"
internal const val MOVIE_END_TAG = "movie-end"
internal const val MOVIE_HINT_TAG = "movie-hint"
internal const val MOVIE_CANNOT_MOVE_TAG = "movie-cannot-move"
