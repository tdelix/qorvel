package io.github.zimbrel.qorvel.tv.movies

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.core.remote.actionOn
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.live_loading
import io.github.zimbrel.qorvel.resources.live_reconnecting
import io.github.zimbrel.qorvel.resources.live_refreshing
import io.github.zimbrel.qorvel.resources.live_error_stuck
import io.github.zimbrel.qorvel.resources.live_error_stuck_direct
import io.github.zimbrel.qorvel.resources.movies_paused
import io.github.zimbrel.qorvel.tv.currentQuitSignal
import io.github.zimbrel.qorvel.tv.live.hasStarted
import io.github.zimbrel.qorvel.tv.live.holdFor
import io.github.zimbrel.qorvel.tv.playsInFront
import io.github.zimbrel.qorvel.tv.PLAYER_TAG
import io.github.zimbrel.qorvel.tv.SubtitleLayer
import io.github.zimbrel.qorvel.tv.VideoPlayer
import io.github.zimbrel.qorvel.tv.device.inFront
import io.github.zimbrel.qorvel.tv.live.BANNER_MARGIN
import io.github.zimbrel.qorvel.tv.live.BannerItem
import io.github.zimbrel.qorvel.tv.live.LivePanel
import io.github.zimbrel.qorvel.tv.live.NOTICE_OPACITY
import io.github.zimbrel.qorvel.tv.live.NOTICE_RADIUS
import io.github.zimbrel.qorvel.tv.live.TRACKS_WIDTH
import io.github.zimbrel.qorvel.tv.live.TrackChoices
import io.github.zimbrel.qorvel.tv.live.TracksPanelView
import io.github.zimbrel.qorvel.tv.live.among
import io.github.zimbrel.qorvel.tv.live.openTracks
import io.github.zimbrel.qorvel.tv.live.step
import io.github.zimbrel.qorvel.tv.live.trackAt
import io.github.zimbrel.qorvel.tv.live.trackLines
import io.github.zimbrel.qorvel.tv.remote.GestureDetector
import io.github.zimbrel.qorvel.tv.remote.LocalRemoteControls
import io.github.zimbrel.qorvel.tv.remote.RemoteBack
import io.github.zimbrel.qorvel.tv.remote.rememberGestureDetector
import io.github.zimbrel.qorvel.tv.remote.remoteKeys
import io.github.zimbrel.qorvel.tv.ui.LocalLineKeys
import io.github.zimbrel.qorvel.tv.ui.OK_KEYS
import io.github.zimbrel.qorvel.tv.ui.inScreenMargin
import io.github.zimbrel.qorvel.tv.ui.rememberLineKeys
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import kotlin.math.abs
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * [movie] on the whole screen, from [startMs], its bar over it as it opens, while it is paused and at any key, then gone by itself. What the
 * keys do is what the remote is set to do in a movie: by default OK does what the button of the bar under the remote does, play and pause
 * as the bar shows, and asks again after a failure; Left and Right go from a button to the next, Up goes to the line of the time, where
 * Left and Right go back and on, and Down leaves it; an arrow only shows a bar that was hidden. Once the bar shows, Up and Down do that
 * whatever they are set to do. Back closes the bar a key called, then the movie. Back and the end of the movie are [onClose], told where it
 * was. What another device of the household may still be playing is not opened: that is said, and OK opens it. Behind the app,
 * the engine stops and its connection with it: in front again, the movie starts from where it stopped.
 *
 * @param announcedMs as that of [MoviePlayback].
 * @param onEnd the end of the movie, where it is not to do as Back.
 */
@Composable
internal fun MoviePlayerScreen(source: MoviePlayerSource, movie: MovieEntry, startMs: Long?, level: RenderLevel, announcedMs: Long? = null, onEnd: ((MovieProgress) -> Unit)? = null, onClose: (MovieProgress) -> Unit) {
    val context = LocalContext.current
    val engine = remember {
        source.chosen()
        source.engine(context)
    }
    DisposableEffect(engine) { onDispose { engine.release() } }
    LaunchedEffect(engine) { source.trackLanguages.collect { engine.setPreferredLanguages(it.audio, it.subtitles) } }
    var attempt by remember { mutableIntStateOf(0) }
    val playback = remember(engine, movie) { MoviePlayback(engine, source, movie, startMs, announcedMs = announcedMs) }
    val choices = remember(engine) { TrackChoices(engine) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val quit = currentQuitSignal()
    LaunchedEffect(playback, lifecycle, attempt, quit) {
        playsInFront(lifecycle.inFront(), quit, whenBehind = { engine.stop() }) {
            launch { choices.follow() }
            launch { holdFor(combine(playback.state, engine.hasStarted()) { state, hasStarted -> movie.takeIf { state.isOpening(hasStarted) } }, source.opening) }
            launch { holdFor(playback.state.map { state -> movie.takeIf { state.awaitsNews } }, source.awaitingNews) }
            source.whileFree(playback::setAside) { playback.run() }
        }
    }
    val state by playback.state.collectAsState()
    val progress = playback.progress.collectAsState()
    val isAimed by remember(progress) { derivedStateOf { progress.value.isAimed } }
    val currentClose by rememberUpdatedState(onClose)
    val currentEnd by rememberUpdatedState(onEnd ?: onClose)
    LaunchedEffect(state) { if (state == MovieScreenState.ENDED) currentEnd(playback.progress.value) }

    val offered by engine.tracks.collectAsState()
    val playing by engine.playing.collectAsState()
    val tracks = remember(offered, playing) { MovieTracks(offered, playing) }
    val bar = remember { MovieBarState() }
    var panel by remember { mutableStateOf<LivePanel<MovieEntry>?>(null) }
    // Those listed are no longer those of the stream.
    LaunchedEffect(offered) { panel = panel?.among(offered) }
    val canMove by remember(progress) { derivedStateOf { progress.value.canMove == true } }
    val buttons = movieButtons(canMove, tracks)
    // Asked again by each key: the one before may have moved the remote since this was drawn.
    fun isOnLine() = bar.isOnLine && canMove
    fun button() = bar.buttonAmong(buttons)
    fun isOnTracks() = !isOnLine() && button().isTracks
    LaunchedEffect(state) { if (state == MovieScreenState.PAUSED) bar.show() }
    LaunchedEffect(bar.isShown, bar.touches, state, isAimed, panel == null) {
        if (!bar.isShown || state != MovieScreenState.PLAYING || isAimed || panel != null) return@LaunchedEffect
        delay(BAR_SHOWN_FOR)
        bar.hide()
    }

    fun list(item: BannerItem) {
        panel = openTracks(movie, item, tracks.of(item), tracks.playing[item.kind])
    }
    fun press(on: MovieButton) = when (on) {
        MovieButton.BACK, MovieButton.FORWARD -> playback.skip(forward = on == MovieButton.FORWARD)
        MovieButton.PLAY -> playback.toggle()
        MovieButton.SOUND -> list(BannerItem.SOUND)
        MovieButton.SUBTITLES -> list(BannerItem.SUBTITLES)
    }
    fun moveInTheBar(keyCode: Int) = when (keyCode) {
        RemoteKeys.DPAD_LEFT, RemoteKeys.DPAD_RIGHT -> (keyCode == RemoteKeys.DPAD_RIGHT).let { if (isOnLine()) playback.move(forward = it) else bar.step(buttons, forward = it) }
        RemoteKeys.DPAD_UP -> bar.toLine(canMove)
        RemoteKeys.DPAD_DOWN -> bar.toLine(false)
        else -> bar.toLine(canMove && !isOnLine())
    }
    fun choosing(open: LivePanel<MovieEntry>, action: RemoteAction, keyCode: Int) {
        val step = open.step(open.trackLines, action, keyCode)
        panel = step.panel
        val chosen = step.chosen ?: return
        open.trackAt(chosen)?.let(choices::choose) ?: choices.turnSubtitlesOff()
    }
    // What the bar was as the key went down: the key itself calls it, or its time may run out meanwhile.
    var wasShown by remember { mutableStateOf(false) }
    var wasCalled by remember { mutableStateOf(false) }
    fun does(action: RemoteAction, keyCode: Int) {
        val open = panel
        when {
            open != null -> choosing(open, action, keyCode)
            action == RemoteAction.STOP -> if (keyCode == RemoteKeys.BACK && wasCalled) bar.hide() else currentClose(playback.progress.value)
            state == MovieScreenState.FAILED -> if (action == RemoteAction.PLAY_PAUSE) attempt++
            state == MovieScreenState.ELSEWHERE -> if (keyCode == RemoteKeys.DPAD_CENTER || action == RemoteAction.PLAY_PAUSE && keyCode != RemoteKeys.MEDIA_PAUSE) {
                playback.playAnyway()
                // Its wait is counted from now, not from the time it took to answer.
                source.chosen()
                attempt++
            }
            keyCode == RemoteKeys.DPAD_CENTER && action == RemoteAction.PLAY_PAUSE -> press(if (isOnLine()) MovieButton.PLAY else button())
            // Even those set to do something else: there is no other way from one list to the other.
            isOnTracks() && keyCode in SIDEWAYS -> bar.step(buttons, forward = keyCode == RemoteKeys.DPAD_RIGHT)
            else -> when (action) {
                RemoteAction.PLAY_PAUSE -> when (keyCode) {
                    RemoteKeys.MEDIA_PLAY -> playback.play(true)
                    RemoteKeys.MEDIA_PAUSE -> playback.play(false)
                    else -> playback.toggle()
                }
                RemoteAction.SEEK_BACK -> playback.move(forward = false)
                RemoteAction.SEEK_FORWARD -> playback.move(forward = true)
                RemoteAction.SEEK_TO_PERCENT -> RemoteKeys.DIGITS.indexOf(keyCode).takeIf { it >= 0 }?.let(playback::moveTo)
                RemoteAction.SHOW_PLAYBACK_BAR -> if (wasShown) moveInTheBar(keyCode)
                RemoteAction.MENU -> if (!isOnTracks()) buttons.firstOrNull { it.isTracks }?.let(bar::to)
                RemoteAction.AUDIO_TRACK -> list(BannerItem.SOUND)
                RemoteAction.SUBTITLES -> list(BannerItem.SUBTITLES)
                else -> Unit
            }
        }
    }
    val mapping = LocalRemoteControls.current.mapping
    val detector = rememberGestureDetector(
        mapping,
        onPress = { wasCalled = bar.isShown && bar.isCalled && playback.state.value != MovieScreenState.ELSEWHERE },
        onHeld = { action, keyCode ->
            if (panel == null) when (action) {
                RemoteAction.SEEK_BACK, RemoteAction.SEEK_FORWARD -> if (!isOnTracks() || keyCode !in SIDEWAYS) playback.move(forward = action == RemoteAction.SEEK_FORWARD, isHeld = true)
                RemoteAction.SHOW_PLAYBACK_BAR -> if (isOnLine() && keyCode in SIDEWAYS) playback.move(forward = keyCode == RemoteKeys.DPAD_RIGHT, isHeld = true)
                else -> Unit
            }
        },
        // Nothing else leads to the line: what Up and Down are set to do is for the picture alone.
        asShort = { keyCode, action -> if (keyCode in UPRIGHT && wasShown && panel == null && state.hasPicture) RemoteAction.SHOW_PLAYBACK_BAR else action },
    ) { action, keyCode -> does(action, keyCode) }
    // What the detector leaves to the panel, as to any list: Up and Down as they go down, OK as it comes up, a long OK being its own.
    fun panelKey(event: KeyEvent): Boolean {
        val open = panel ?: return false
        val keyCode = when (event.key) {
            Key.DirectionUp -> RemoteKeys.DPAD_UP.takeIf { event.type == KeyEventType.KeyDown }
            Key.DirectionDown -> RemoteKeys.DPAD_DOWN.takeIf { event.type == KeyEventType.KeyDown }
            in OK_KEYS -> RemoteKeys.DPAD_CENTER.takeIf { event.type == KeyEventType.KeyUp }
            Key.DirectionLeft, Key.DirectionRight -> null
            else -> return false
        }
        keyCode?.let { choosing(open, RemoteAction.NAVIGATE, it) }
        return true
    }
    fun choosing(keyCode: Int) {
        panel?.let { choosing(it, RemoteAction.NAVIGATE, keyCode) }
    }
    val panelKeys = rememberLineKeys(
        onOk = { choosing(RemoteKeys.DPAD_CENTER) }, onStep = { by -> repeat(abs(by)) { choosing(if (by < 0) RemoteKeys.DPAD_UP else RemoteKeys.DPAD_DOWN) } },
    )
    // The key that is down since it went down here.
    val down = remember { intArrayOf(0) }
    // Any key calls the bar, whatever it does, but Back; and but the rest of a long press that led here.
    fun calls(event: KeyEvent) {
        val keyCode = GestureDetector.mappable(event.nativeKeyEvent.keyCode)
        if (event.type != KeyEventType.KeyDown || keyCode == null || keyCode == RemoteKeys.BACK) return
        if (event.nativeKeyEvent.repeatCount == 0) {
            down[0] = keyCode
            wasShown = bar.isShown
        } else if (down[0] != keyCode) return
        bar.call()
    }
    // Over the panel, the keys move in it as in any list, whatever they were given to do in a movie.
    val remoteContext = if (panel != null) RemoteContext.BROWSE else RemoteContext.VOD_PLAYER
    RemoteBack(remoteContext, detector)
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    var barHeight by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current
    var room by remember { mutableStateOf(Rect.Zero) }
    val buttonsAt = remember { mutableStateMapOf<MovieButton, Rect>() }
    val title = remember(movie) { movie.title }
    val showsBar = bar.isShown && state.hasPicture
    Box(
        Modifier.fillMaxSize().background(Color.Black).testTag(PLAYER_TAG)
            .onPreviewKeyEvent { calls(it); false }
            .remoteKeys(remoteContext, detector)
            .onKeyEvent { panelKey(it) }
            .focusRequester(focus).focusable(),
        Alignment.Center,
    ) {
        VideoPlayer(engine, keepScreenOn = state != MovieScreenState.PAUSED && state != MovieScreenState.ELSEWHERE, Modifier.fillMaxSize()) { picture ->
            SubtitleLayer(engine, raisedBy = if (showsBar) barHeight + BANNER_MARGIN + BAR_MARGIN else 0.dp, picture.inScreenMargin())
        }
        Sign(state, playback, attempt)
        Box(Modifier.fillMaxSize().inScreenMargin().onGloballyPositioned { room = it.boundsInRoot() }) {
            if (showsBar) MovieBar(
                title, progress, isPaused = state == MovieScreenState.PAUSED, tracks, buttons, button().takeUnless { isOnLine() },
                stepsWithArrows = SIDEWAYS.all { mapping.actionOn(RemoteContext.VOD_PLAYER, it, Gesture.SHORT) == RemoteAction.SHOW_PLAYBACK_BAR },
                onButton = {
                    bar.to(it)
                    bar.call()
                    press(it)
                },
                Modifier.align(Alignment.BottomCenter).padding(BANNER_MARGIN).onSizeChanged { barHeight = with(density) { it.height.toDp() } },
                opened = panel?.barButton,
                onPlaced = { of, at -> buttonsAt[of] = at },
            )
            panel?.let {
                val left = with(density) { panelLeft(buttonsAt[it.barButton], room, LocalLayoutDirection.current) }
                val place = Modifier.align(AbsoluteAlignment.BottomLeft).absolutePadding(left = left, top = LIST_TOP, bottom = barHeight + BANNER_MARGIN + LIST_MARGIN)
                CompositionLocalProvider(LocalLineKeys provides panelKeys) {
                    WithBoundedText { _ -> TracksPanelView(it, playing[it.of.kind], level, place) }
                }
            }
        }
    }
}

/** The button of the bar that opens it. */
internal val LivePanel<*>.barButton: MovieButton get() = if (of == BannerItem.SUBTITLES) MovieButton.SUBTITLES else MovieButton.SOUND

/** From the left of [room], where the list of the button [at] starts: both by the same edge, that of the [direction], within the bar. */
internal fun Density.panelLeft(at: Rect?, room: Rect, direction: LayoutDirection): Dp {
    if (at == null) return BANNER_MARGIN
    val aligned = if (direction == LayoutDirection.Ltr) at.left - room.left else at.right - room.left - TRACKS_WIDTH.toPx()
    return aligned.toDp().coerceAtMost(room.width.toDp() - BANNER_MARGIN - TRACKS_WIDTH).coerceAtLeast(BANNER_MARGIN)
}

/** What there is to say in the middle of the picture. A movie that played and waits, as after a move, says so only if it lasts. */
@Composable
private fun Sign(state: MovieScreenState, playback: MoviePlayback, attempt: Int) {
    var played by remember(playback, attempt) { mutableStateOf(false) }
    var isLong by remember(playback, attempt) { mutableStateOf(false) }
    LaunchedEffect(state, attempt) {
        isLong = false
        if (state == MovieScreenState.PLAYING) played = true
        if (!state.isWait) return@LaunchedEffect
        delay(WAIT_UNSAID)
        isLong = true
    }
    val sign = if (state.isWait && played && !isLong) null else when (state) {
        MovieScreenState.OPENING -> LocalCatalogueWords.current.opening
        MovieScreenState.HEARING -> if (playback.hasPlayed) Res.string.live_reconnecting else LocalCatalogueWords.current.opening
        MovieScreenState.WAITING -> Res.string.live_loading
        MovieScreenState.RECONNECTING -> Res.string.live_reconnecting
        MovieScreenState.PAUSED, MovieScreenState.HELD -> Res.string.movies_paused
        MovieScreenState.FAILED -> when (playback.stuck) {
            MoviePlayback.Stuck.CHANGE_OR_QUIT -> Res.string.live_error_stuck
            MoviePlayback.Stuck.QUIT -> Res.string.live_error_stuck_direct
            null -> LocalCatalogueWords.current.openFailed
        }
        MovieScreenState.REFRESHING -> Res.string.live_refreshing
        else -> null
    }
    if (state == MovieScreenState.ELSEWHERE) MovieSign(elsewhereNotice(playback.otherDevice))
    else if (sign != null) MovieSign(stringResource(sign))
}

/** Whether there is a movie for the bar to tell of. */
private val MovieScreenState.hasPicture: Boolean get() = this != MovieScreenState.FAILED && this != MovieScreenState.ELSEWHERE

private val MovieScreenState.isWait: Boolean
    get() = this == MovieScreenState.OPENING || this == MovieScreenState.WAITING || this == MovieScreenState.RECONNECTING || this == MovieScreenState.HELD || this == MovieScreenState.HEARING

/** [text] on a ground of its own, as the notices of the live screen: the picture under it may be as light as it is. */
@Composable
internal fun MovieSign(text: String) = WithBoundedText {
    val shape = RoundedCornerShape(NOTICE_RADIUS)
    Text(
        text,
        Modifier.padding(40.dp).background(CadranColors.Night.copy(alpha = NOTICE_OPACITY), shape).border(1.dp, CadranColors.HairlineStrong, shape)
            .padding(horizontal = 20.dp, vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag(MOVIE_SIGN_TAG),
        color = CadranColors.Text, style = cadranText(20.sp),
    )
}

/** How long the bar stays while the movie plays and no key is pressed. */
internal val BAR_SHOWN_FOR = 5.seconds
private val WAIT_UNSAID = 1.seconds
private val SIDEWAYS = listOf(RemoteKeys.DPAD_LEFT, RemoteKeys.DPAD_RIGHT)
private val UPRIGHT = listOf(RemoteKeys.DPAD_UP, RemoteKeys.DPAD_DOWN)

/** Between the bar and the subtitles above it. */
internal val BAR_MARGIN = 14.dp

/** Between the bar and the list of the tracks, and above it at least: it goes by past that. */
internal val LIST_MARGIN = 10.dp
internal val LIST_TOP = 22.dp

internal const val MOVIE_SIGN_TAG = "movie-sign"

/** Whether nothing of it is open, nor asked for. */
private val MovieScreenState.awaitsNews: Boolean get() = this == MovieScreenState.HEARING || this == MovieScreenState.ELSEWHERE

/** Whether the first picture of the movie is awaited, [hasStarted] telling whether it is there. */
private fun MovieScreenState.isOpening(hasStarted: Boolean): Boolean =
    this == MovieScreenState.OPENING || this == MovieScreenState.RECONNECTING || this == MovieScreenState.PLAYING && !hasStarted
