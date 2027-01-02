package io.github.zimbrel.qorvel.ui.movies

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.live_fullscreen
import io.github.zimbrel.qorvel.resources.live_leave_fullscreen
import io.github.zimbrel.qorvel.resources.live_loading
import io.github.zimbrel.qorvel.resources.live_play_action
import io.github.zimbrel.qorvel.resources.live_reconnecting
import io.github.zimbrel.qorvel.resources.movies_bar_pause
import io.github.zimbrel.qorvel.resources.movies_ends_at
import io.github.zimbrel.qorvel.resources.movies_paused
import io.github.zimbrel.qorvel.resources.movies_play
import io.github.zimbrel.qorvel.resources.movies_position
import io.github.zimbrel.qorvel.resources.movies_retry
import io.github.zimbrel.qorvel.resources.remote_do_seek_back
import io.github.zimbrel.qorvel.resources.remote_do_seek_forward
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.BackLabel
import io.github.zimbrel.qorvel.ui.HeightClass
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.LocalUiFormats
import io.github.zimbrel.qorvel.ui.ScreenAction
import io.github.zimbrel.qorvel.ui.Sign
import io.github.zimbrel.qorvel.ui.SignImage
import io.github.zimbrel.qorvel.ui.live.LocalPictureCover
import io.github.zimbrel.qorvel.ui.live.PictureCover
import io.github.zimbrel.qorvel.ui.live.TracksControl
import io.github.zimbrel.qorvel.ui.live.TracksMenu
import io.github.zimbrel.qorvel.ui.live.coversPicture
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.missingPlayerText
import io.github.zimbrel.qorvel.ui.rememberWindowSizeClass
import kotlin.time.Instant
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

/**
 * What plays the movies, for the screens.
 *
 * @param session the movie that plays, null when none does.
 * @param video draws its picture.
 * @param open closes whatever plays, then plays a movie from a place of it.
 * @param ended what has just come to its end, nothing having been opened since; [dismiss] is for a viewer who is done with it.
 * @param pictureAlone the window is the small one of the system, which no finger reaches inside.
 */
@Stable
class MoviePlaying(
    val session: MovieSession?,
    val video: @Composable (Modifier) -> Unit,
    val open: (movie: MovieTitle, startMs: Long?) -> Unit,
    val close: () -> Unit,
    val pictureAlone: Boolean = false,
    val ended: EndedTitle? = null,
    val dismiss: () -> Unit = close,
)

/** Whether the picture of [session] has the whole window: the viewer wants it so, or the window has no height for anything else. */
@Composable
fun isMovieWhole(session: MovieSession?): Boolean {
    if (session == null) return false
    val isWanted by session.fullscreen.collectAsState()
    return isWanted || rememberWindowSizeClass().height == HeightClass.SHORT
}

/** How long the controls stay over the picture once nothing touched them. */
private const val CONTROLS_STAY_MS = 4_000L

/** How long a movie that played may wait without a word. */
private const val WAIT_UNSAID_MS = 1_000L

/** The keys of a keyboard on a movie that plays, wherever the focus is among its controls. */
@Composable
internal fun Modifier.movieKeys(session: MovieSession): Modifier {
    val focus = remember(session) { FocusRequester() }
    LaunchedEffect(session) { focus.requestFocus() }
    return onKeyEvent { event ->
        val act: () -> Unit = when (event.key) {
            Key.Spacebar, Key.MediaPlayPause -> session::toggle
            Key.MediaPlay -> ({ session.play(true) })
            Key.MediaPause -> ({ session.play(false) })
            Key.DirectionLeft, Key.MediaRewind -> ({ session.move(forward = false) })
            Key.DirectionRight, Key.MediaFastForward -> ({ session.move(forward = true) })
            else -> return@onKeyEvent false
        }
        if (event.type == KeyEventType.KeyDown) {
            session.showControls(true)
            act()
        }
        true
    }.focusRequester(focus).focusable()
}

/** The picture in the whole window, its controls over it for a moment. [onBack] is there for a movie that has none: one that cannot be played, or that waits for the viewer. */
@Composable
internal fun WholePicture(session: MovieSession, isAlone: Boolean, tracks: TracksMenu, picture: @Composable (Modifier) -> Unit, onBack: () -> Unit, modifier: Modifier) {
    val state by session.state.collectAsState()
    val areShown by session.controls.collectAsState()
    val isAimed = session.progress.collectAsState().value.isAimed
    LaunchedEffect(session, state, areShown, isAimed) {
        if (state != MovieScreenState.PLAYING || !areShown || isAimed) return@LaunchedEffect
        delay(CONTROLS_STAY_MS)
        session.showControls(false)
    }
    val cover = remember(session) { PictureCover() }
    CompositionLocalProvider(LocalPictureCover provides cover) { Box(modifier.fillMaxSize().background(Color.Black)) {
        picture(Modifier.fillMaxSize())
        if (!isAlone && (areShown || state != MovieScreenState.PLAYING)) MovieControls(
            session, tracks,
            Modifier.align(Alignment.BottomCenter).coversPicture().background(CadranColors.Banner.copy(alpha = 0.85f))
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
            isNamed = true,
        )
        if (!isAlone && (state == MovieScreenState.FAILED || state == MovieScreenState.ELSEWHERE)) Box(
            Modifier.align(Alignment.TopStart).windowInsetsPadding(WindowInsets.safeDrawing).heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClick = onBack).padding(horizontal = 16.dp),
            Alignment.Center,
        ) { BackLabel() }
    } }
}

/** What is said over the picture while it does not play, and what may be done of it. A movie that waits, as after a move, says so only if it lasts. */
@Composable
internal fun MovieNotice(session: MovieSession, isAlone: Boolean) {
    val state by session.state.collectAsState()
    var isUnsaid by remember(session, state) { mutableStateOf(state == MovieScreenState.WAITING) }
    LaunchedEffect(session, state) {
        delay(WAIT_UNSAID_MS)
        isUnsaid = false
    }
    if (state == MovieScreenState.ELSEWHERE) return Elsewhere(session, isAlone)
    Box(Modifier.fillMaxSize().padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }, Alignment.Center) {
        val said = when (state) {
            MovieScreenState.OPENING -> session.movie.words.opening
            MovieScreenState.HEARING -> if (session.hasPlayed) Res.string.live_reconnecting else session.movie.words.opening
            MovieScreenState.WAITING -> if (isUnsaid) return@Box else Res.string.live_loading
            MovieScreenState.RECONNECTING -> Res.string.live_reconnecting
            MovieScreenState.PAUSED, MovieScreenState.HELD -> Res.string.movies_paused
            MovieScreenState.FAILED -> session.movie.words.playFailed
            MovieScreenState.PLAYING, MovieScreenState.ENDED, MovieScreenState.ELSEWHERE -> return@Box
        }
        val missing = if (state == MovieScreenState.FAILED) missingPlayerText() else null
        Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            BasicText(missing ?: stringResource(said), style = text(15, CadranColors.Text, align = TextAlign.Center))
            if (state == MovieScreenState.FAILED && !isAlone && missing == null) ScreenAction(stringResource(Res.string.movies_retry), session::retry)
        }
    }
}

/** Another device may be playing it: the way to play it here stays in sight, whatever the size of the text. */
@Composable
private fun Elsewhere(session: MovieSession, isAlone: Boolean) = Column(
    Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
) {
    BasicText(
        saidElsewhere(session.otherDevice), Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).semantics { liveRegion = LiveRegionMode.Polite },
        style = text(15, CadranColors.Text, align = TextAlign.Center),
    )
    if (!isAlone) ScreenAction(stringResource(Res.string.movies_play), session::playAnyway)
}

/** Where the movie is, and what moves it: nothing for one that cannot be played, or that waits for the viewer. [isNamed] where its title is not on the screen already. */
@Composable
internal fun MovieControls(session: MovieSession, tracks: TracksMenu, modifier: Modifier = Modifier, isNamed: Boolean = false) {
    val state by session.state.collectAsState()
    if (state == MovieScreenState.FAILED || state == MovieScreenState.ELSEWHERE) return
    val progress by session.progress.collectAsState()
    val isShort = rememberWindowSizeClass().height == HeightClass.SHORT
    val isWhole by session.fullscreen.collectAsState()
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        if (isNamed) BasicText(session.movie.title, style = text(16, CadranColors.Text, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
        TimeLine(session, session.movie.title, progress.positionMs, progress.durationMs, progress.canMove == true, { session.goTo(it) })
        if (progress.canMove == false) BasicText(stringResource(session.movie.words.cannotMove), style = text(13, CadranColors.TextSecondary))
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
            val moves = progress.canMove != false
            // Time goes the same way whatever the way of reading.
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                if (moves) MovieControl(Sign.SEEK_BACK, stringResource(Res.string.remote_do_seek_back)) { session.skip(forward = false) }
                val isStill = state != MovieScreenState.PLAYING
                MovieControl(if (isStill) Sign.PLAY else Sign.PAUSE, stringResource(if (isStill) Res.string.live_play_action else Res.string.movies_bar_pause), session::toggle)
                if (moves) MovieControl(Sign.SEEK_FORWARD, stringResource(Res.string.remote_do_seek_forward)) { session.skip(forward = true) }
                TracksControl(tracks)
                if (!isShort) MovieControl(
                    if (isWhole) Sign.LEAVE_FULLSCREEN else Sign.FULLSCREEN, stringResource(if (isWhole) Res.string.live_leave_fullscreen else Res.string.live_fullscreen),
                ) { session.showWhole(!isWhole) }
            }
        }
    }
}

@Composable
private fun MovieControl(sign: Sign, label: String, onClick: () -> Unit) = Box(
    Modifier.heightIn(min = 48.dp).widthIn(min = 56.dp).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label },
    Alignment.Center,
) { SignImage(sign, CadranColors.Text, 28.sp) }

/**
 * What plays as a line, which a finger, or the screen reader, takes to any place of it: [onGo] is told of it once, where the finger leaves it.
 *
 * @param of what plays, the line beginning anew with another.
 * @param isMovable whether it can be moved in.
 * @param shown how a place of it is written.
 * @param onHeld told as soon as a finger comes on the line, and once it left it, after [onGo].
 * @param before stands at the start of the line, as [after] at its end.
 */
@Composable
internal fun TimeLine(
    of: Any,
    name: String,
    positionMs: Long,
    durationMs: Long?,
    isMovable: Boolean,
    onGo: (positionMs: Long) -> Unit,
    shown: @Composable (positionMs: Long) -> String = { shownPosition(it) },
    onHeld: (Boolean) -> Unit = {},
    before: @Composable () -> Unit = {},
    after: @Composable () -> Unit = {},
) {
    val length = durationMs?.takeIf { it > 0 }
    val canMove = length != null && isMovable
    val go by rememberUpdatedState(onGo)
    // Given up with what is under the finger, were it to become one that is not moved in meanwhile.
    var dragged by remember(of, length, canMove) { mutableStateOf<Float?>(null) }
    val told by rememberUpdatedState(onHeld)
    val at = length?.let { dragged?.times(it)?.toLong() ?: positionMs } ?: positionMs
    val end = rememberEnd { length?.let { it - at } }
    val fraction = if (length == null) 0f else (at.toFloat() / length).coerceIn(0f, 1f)
    val accent = LocalUiAppColors.current.accent
    // To the minute: the screen reader is not to tell each second of a line it is on.
    val said = length?.let { stringResource(Res.string.movies_position, shown(at / MINUTE_MS * MINUTE_MS), shown(it)) }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        val touched = if (!canMove) Modifier else Modifier.pointerInput(of, length) {
            detectTapGestures { go((it.x / size.width * length).toLong()) }
        }.pointerInput(of, length) {
            detectHorizontalDragGestures(
                onDragStart = { dragged = (it.x / size.width).coerceIn(0f, 1f) },
                // Asked for once, where the finger leaves it.
                onDragEnd = { dragged?.let { to -> go((to * length).toLong()) }; dragged = null },
                onDragCancel = { dragged = null },
            ) { change, _ -> dragged = (change.position.x / size.width).coerceIn(0f, 1f) }
        }.pointerInput(of, length) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                try {
                    told(true)
                    // In the last pass: what the finger does as it leaves is done by then.
                    do { val event = awaitPointerEvent(PointerEventPass.Final) } while (event.changes.any { it.pressed })
                } finally {
                    told(false)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            before()
            Canvas(
                Modifier.weight(1f).height(48.dp).then(touched).semantics {
                    contentDescription = name
                    if (said != null) {
                        stateDescription = said
                        progressBarRangeInfo = ProgressBarRangeInfo((at / MINUTE_MS * MINUTE_MS).toFloat() / length, 0f..1f)
                    }
                    if (canMove) setProgress { to -> go((to.coerceIn(0f, 1f) * length).toLong()); true }
                },
            ) {
                val knob = 8.dp.toPx()
                val middle = size.height / 2
                val room = size.width - knob * 2
                val here = knob + room * fraction
                drawLine(CadranColors.HairlineStrong, Offset(knob, middle), Offset(size.width - knob, middle), 4.dp.toPx(), StrokeCap.Round)
                if (length != null) drawLine(accent, Offset(knob, middle), Offset(here, middle), 4.dp.toPx(), StrokeCap.Round)
                if (canMove) drawCircle(accent, knob, Offset(here, middle))
            }
            after()
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
            BasicText(shown(at), style = text(13, CadranColors.Text))
            EndsAt(end, Modifier.weight(1f))
            length?.let { BasicText(shown(it), style = text(13, CadranColors.TextSecondary)) }
        }
    }
}

/** When the movie ends, beside its length: it follows the finger along the line. */
@Composable
private fun EndsAt(end: State<Instant?>, modifier: Modifier) = Box(modifier, Alignment.CenterEnd) {
    end.value?.let { BasicText(stringResource(Res.string.movies_ends_at, LocalUiFormats.current.time(it)), style = text(13, CadranColors.TextSecondary, align = TextAlign.End)) }
}

private const val MINUTE_MS = 60_000L
