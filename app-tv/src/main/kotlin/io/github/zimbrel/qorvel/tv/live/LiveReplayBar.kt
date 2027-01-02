package io.github.zimbrel.qorvel.tv.live

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import io.github.zimbrel.qorvel.core.remote.actionOn
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.live_replay_back
import io.github.zimbrel.qorvel.resources.live_replay_cannot_move
import io.github.zimbrel.qorvel.resources.live_replay_forward
import io.github.zimbrel.qorvel.tv.movies.BarWords
import io.github.zimbrel.qorvel.tv.movies.LIST_MARGIN
import io.github.zimbrel.qorvel.tv.movies.LIST_TOP
import io.github.zimbrel.qorvel.tv.movies.MovieBar
import io.github.zimbrel.qorvel.tv.movies.MovieBarState
import io.github.zimbrel.qorvel.tv.movies.MovieButton
import io.github.zimbrel.qorvel.tv.movies.MovieProgress
import io.github.zimbrel.qorvel.tv.movies.MovieTracks
import io.github.zimbrel.qorvel.tv.movies.barButton
import io.github.zimbrel.qorvel.tv.movies.kind
import io.github.zimbrel.qorvel.tv.movies.movieButtons
import io.github.zimbrel.qorvel.tv.movies.panelLeft
import io.github.zimbrel.qorvel.tv.remote.GestureDetector
import io.github.zimbrel.qorvel.tv.ui.LineKeys
import io.github.zimbrel.qorvel.tv.ui.LocalLineKeys
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText

/** As the bar of a movie is told it. That it cannot be moved in is said only where its provider never lets it: what is not known yet, or locked, may be later. */
internal fun ReplayProgress.inTheBar() = MovieProgress(
    positionMs = at.inWholeMilliseconds,
    durationMs = length.inWholeMilliseconds,
    canMove = when (still) {
        null -> true
        ReplayStill.WHOLE_ONLY -> false
        ReplayStill.NOT_KNOWN_YET, ReplayStill.LOCKED -> null
    },
    aimsForward = aimsForward,
    isNamed = isAimed && aimsForward == null,
)

/**
 * What the keys of a replay do that is the screen's.
 *
 * @param play pauses, or plays again, or whatever leads to a picture where there is none, for the key it is given.
 * @param list shows what there is to choose of an item.
 * @param hide closes the bar, as [toLive] leaves the replay.
 * @param asOverTheLive does what the action does over the live, which the replay then leaves or lets another screen cover.
 */
internal class ReplayActs(val play: (keyCode: Int) -> Unit, val list: (BannerItem) -> Unit, val hide: () -> Unit, val toLive: () -> Unit, val asOverTheLive: (RemoteAction) -> Unit)

/**
 * What the remote does over a replay that has the whole screen: what it does in a movie, [RemoteContext.LIVE_TIMESHIFT], on the same bar, but
 * Back, which gives the live back, and the keys a player has no use for, which are those of the live. Whether the bar shows is the [LiveState.bannerVisible] of the screen: this holds what the remote is on in it.
 */
@Stable
internal class ReplayKeys(private val moves: ReplayMoves, private val tracks: () -> MovieTracks) {
    private val bar = MovieBarState()

    /** Whether the bar showed as the key went down: the key itself calls it, or its time may run out meanwhile. */
    var wasShown = false
        private set

    /** The key that is down since it went down here. */
    private var down = 0

    private val canMove: Boolean get() = moves.current?.canMove == true
    private val buttons: List<MovieButton> get() = movieButtons(canMove, tracks())
    private val isOnLine: Boolean get() = bar.isOnLine && canMove
    private val button: MovieButton get() = bar.buttonAmong(buttons)
    private val isOnTracks: Boolean get() = !isOnLine && button.isTracks

    /** What the remote is on of [buttons], null for the line, for a bar that is drawn: it can be moved in or not. */
    fun focusedOf(buttons: List<MovieButton>, canMove: Boolean): MovieButton? = bar.buttonAmong(buttons).takeUnless { bar.isOnLine && canMove }

    /** Back on play and pause, unless it is [onLine too][evenOnLine] where the remote is to stay. */
    fun rest(evenOnLine: Boolean) {
        if (evenOnLine || !bar.isOnLine) bar.to(MovieButton.PLAY)
    }

    fun to(button: MovieButton) = bar.to(button)

    /** True when [event] calls the bar, which [isShown] or not: any key does, whatever it does then, but Back; and but the rest of a long press that led here. */
    fun calls(event: KeyEvent, isShown: Boolean): Boolean {
        val keyCode = GestureDetector.mappable(event.nativeKeyEvent.keyCode)
        if (event.type != KeyEventType.KeyDown || keyCode == null || keyCode == RemoteKeys.BACK) return false
        if (event.nativeKeyEvent.repeatCount == 0) {
            down = keyCode
            wasShown = isShown
        } else if (down != keyCode) return false
        return true
    }

    /** Nothing else leads to the line: what Up and Down are set to do is for the picture alone. */
    fun asShort(keyCode: Int, action: RemoteAction?): RemoteAction? = if (keyCode in UPRIGHT && wasShown) RemoteAction.SHOW_PLAYBACK_BAR else action

    /** As [does], for a key that repeats as it is held. */
    fun held(action: RemoteAction, keyCode: Int) {
        when (action) {
            RemoteAction.SEEK_BACK, RemoteAction.SEEK_FORWARD -> if (!isOnTracks || keyCode !in SIDEWAYS) moves.move(forward = action == RemoteAction.SEEK_FORWARD, isHeld = true)
            RemoteAction.SHOW_PLAYBACK_BAR -> if (isOnLine && keyCode in SIDEWAYS) moves.move(forward = keyCode == RemoteKeys.DPAD_RIGHT, isHeld = true)
            else -> Unit
        }
    }

    /** @param isBarClosed whether Back found a bar to close. */
    fun does(action: RemoteAction, keyCode: Int, isBarClosed: Boolean, acts: ReplayActs) {
        when {
            action == RemoteAction.BACK_TO_LIVE || action == RemoteAction.STOP -> if (keyCode == RemoteKeys.BACK && isBarClosed) acts.hide() else acts.toLive()
            keyCode == RemoteKeys.DPAD_CENTER && action == RemoteAction.PLAY_PAUSE -> press(if (isOnLine) MovieButton.PLAY else button, acts)
            // Even those set to do something else: there is no other way from one list to the other.
            isOnTracks && keyCode in SIDEWAYS -> bar.step(buttons, forward = keyCode == RemoteKeys.DPAD_RIGHT)
            else -> when (action) {
                RemoteAction.PLAY_PAUSE, RemoteAction.PAUSE_LIVE -> acts.play(keyCode)
                RemoteAction.HIDE_OVERLAY_OR_CHANNEL_LIST -> if (wasShown) acts.hide() else acts.asOverTheLive(RemoteAction.CHANNEL_LIST)
                in OF_THE_LIVE -> acts.asOverTheLive(action)
                RemoteAction.SEEK_BACK -> moves.move(forward = false)
                RemoteAction.SEEK_FORWARD -> moves.move(forward = true)
                RemoteAction.SEEK_TO_PERCENT -> RemoteKeys.DIGITS.indexOf(keyCode).takeIf { it >= 0 }?.let { moves.moveToPercent(it * 10) }
                RemoteAction.SHOW_PLAYBACK_BAR -> if (wasShown) moveInTheBar(keyCode)
                RemoteAction.MENU -> if (!isOnTracks) buttons.firstOrNull { it.isTracks }?.let(bar::to)
                RemoteAction.AUDIO_TRACK -> acts.list(BannerItem.SOUND)
                RemoteAction.SUBTITLES -> acts.list(BannerItem.SUBTITLES)
                else -> Unit
            }
        }
    }

    fun press(on: MovieButton, acts: ReplayActs) = when (on) {
        MovieButton.BACK, MovieButton.FORWARD -> moves.skip(forward = on == MovieButton.FORWARD)
        MovieButton.PLAY -> acts.play(RemoteKeys.DPAD_CENTER)
        MovieButton.SOUND -> acts.list(BannerItem.SOUND)
        MovieButton.SUBTITLES -> acts.list(BannerItem.SUBTITLES)
    }

    private fun moveInTheBar(keyCode: Int) = when (keyCode) {
        RemoteKeys.DPAD_LEFT, RemoteKeys.DPAD_RIGHT -> (keyCode == RemoteKeys.DPAD_RIGHT).let { if (isOnLine) moves.move(forward = it) else bar.step(buttons, forward = it) }
        RemoteKeys.DPAD_UP -> bar.toLine(canMove)
        RemoteKeys.DPAD_DOWN -> bar.toLine(false)
        else -> bar.toLine(canMove && !isOnLine)
    }

    private companion object {
        val OF_THE_LIVE = setOf(
            RemoteAction.NEXT_CHANNEL, RemoteAction.PREVIOUS_CHANNEL, RemoteAction.LAST_CHANNEL, RemoteAction.CHANNEL_LIST, RemoteAction.GUIDE, RemoteAction.MINI_GUIDE,
            RemoteAction.SEARCH, RemoteAction.SWITCH_PROFILE, RemoteAction.EXIT,
        )
        val SIDEWAYS = listOf(RemoteKeys.DPAD_LEFT, RemoteKeys.DPAD_RIGHT)
        val UPRIGHT = listOf(RemoteKeys.DPAD_UP, RemoteKeys.DPAD_DOWN)
    }
}

/** Whether Left and Right move in the bar of a replay under this mapping. */
internal fun RemoteMapping.stepsInTheReplay(): Boolean =
    listOf(RemoteKeys.DPAD_LEFT, RemoteKeys.DPAD_RIGHT).all { actionOn(RemoteContext.LIVE_TIMESHIFT, it, Gesture.SHORT) == RemoteAction.SHOW_PLAYBACK_BAR }

/**
 * The bar of [replay] over its picture, that of a movie, while it [isShown], with the [panel] of its tracks above the button that opened it.
 * Where the replay is changes several times a second: only what shows it reads it.
 *
 * @param channelName the channel it is of, null once that one is gone from the list.
 * @param onHeld told whether the viewer is at something the bar shows, which is then to stay: a place he aims at, or a list.
 * @param onHeight how high the bar is.
 */
@Composable
internal fun ReplayBar(
    replay: LiveReplay,
    channelName: String?,
    moves: ReplayMoves,
    keys: ReplayKeys,
    tracks: MovieTracks,
    isShown: Boolean,
    isPaused: Boolean,
    panel: LivePanel<*>?,
    panelKeys: LineKeys,
    stepsWithArrows: Boolean,
    level: RenderLevel,
    onButton: (MovieButton) -> Unit,
    onHeld: (Boolean) -> Unit,
    onHeight: (Dp) -> Unit,
    modifier: Modifier,
) {
    val now = remember(moves) { moves.progress }.collectAsState(moves.current)
    val progress = remember(now) { derivedStateOf { now.value?.inTheBar() ?: MovieProgress() } }
    val isAimed by remember(now) { derivedStateOf { now.value?.isAimed == true } }
    val isToTheMinute by remember(now) { derivedStateOf { now.value?.isToTheMinute == true } }
    val canMove by remember(now) { derivedStateOf { now.value?.canMove == true } }
    val currentOnHeld by rememberUpdatedState(onHeld)
    LaunchedEffect(isAimed, panel == null) { currentOnHeld(isAimed || panel != null) }
    DisposableEffect(Unit) { onDispose { currentOnHeld(false) } }
    val density = LocalDensity.current
    var height by remember { mutableStateOf(0.dp) }
    var room by remember { mutableStateOf(Rect.Zero) }
    val buttonsAt = remember { mutableStateMapOf<MovieButton, Rect>() }
    Box(modifier.onGloballyPositioned { room = it.boundsInRoot() }) {
        if (isShown) {
            val buttons = movieButtons(canMove, tracks)
            MovieBar(
                replay.title ?: channelName.orEmpty(), progress, isPaused, tracks, buttons, keys.focusedOf(buttons, canMove), stepsWithArrows, onButton,
                Modifier.align(Alignment.BottomCenter).padding(BANNER_MARGIN).onSizeChanged {
                    height = with(density) { it.height.toDp() }
                    onHeight(height)
                },
                words = BarWords(
                    Res.string.live_replay_cannot_move, Res.string.live_replay_back, Res.string.live_replay_forward, isToTheMinute,
                    // The screen says it with the channel, as long as it knows that one.
                    saysTitle = channelName == null,
                ),
                about = { ReplayLine(listOfNotNull(channelName.takeIf { replay.title != null }, replay.aired()).joinToString(BANNER_SEPARATOR)) },
                opened = panel?.barButton,
                onPlaced = { of, at -> buttonsAt[of] = at },
            )
        }
        if (panel != null) {
            val left = with(density) { panelLeft(buttonsAt[panel.barButton], room, LocalLayoutDirection.current) }
            val place = Modifier.align(AbsoluteAlignment.BottomLeft).absolutePadding(left = left, top = LIST_TOP, bottom = height + BANNER_MARGIN + LIST_MARGIN)
            CompositionLocalProvider(LocalLineKeys provides panelKeys) {
                WithBoundedText { _ -> TracksPanelView(panel, tracks.playing[panel.of.kind], level, place) }
            }
        }
    }
}
