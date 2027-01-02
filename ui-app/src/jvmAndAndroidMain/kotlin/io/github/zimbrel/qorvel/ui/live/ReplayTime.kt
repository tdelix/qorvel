package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.guide_minutes
import io.github.zimbrel.qorvel.resources.live_replay_back
import io.github.zimbrel.qorvel.resources.live_replay_cannot_move
import io.github.zimbrel.qorvel.resources.live_replay_forward
import io.github.zimbrel.qorvel.resources.movies_hours_minutes
import io.github.zimbrel.qorvel.tv.live.ReplayStill
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.Sign
import io.github.zimbrel.qorvel.ui.movies.TimeLine
import io.github.zimbrel.qorvel.ui.movies.shownPosition
import kotlin.time.Duration.Companion.milliseconds
import org.jetbrains.compose.resources.stringResource

/**
 * Where the replay that [session] plays is, [name] being what is read of it: the line of a movie between the two buttons that go by a minute,
 * in the place of how far a live is. One that only plays whole keeps its line, which then is not to be touched, and says why. Nothing for a live.
 *
 * @param onHeld told whether the viewer is on his way to another place: what shows this is to stay meanwhile.
 */
@Composable
internal fun ReplayTime(session: LiveSession<*>, name: String, onHeld: (Boolean) -> Unit) {
    val moves = session.moves
    val now by remember(moves) { moves.progress }.collectAsState(moves.current)
    val progress = now ?: return
    val told by rememberUpdatedState(onHeld)
    var isTouched by remember(moves) { mutableStateOf(false) }
    val isHeld = isTouched || progress.isAimed
    LaunchedEffect(isHeld) { told(isHeld) }
    DisposableEffect(Unit) { onDispose { told(false) } }
    Column(Modifier.fillMaxWidth()) {
        TimeLine(
            moves, name, progress.at.inWholeMilliseconds, progress.length.inWholeMilliseconds, progress.canMove,
            onGo = { moves.moveTo(it.milliseconds) },
            shown = { if (progress.isToTheMinute) shownMinutes(it) else shownPosition(it) },
            onHeld = { isTouched = it; moves.hold(it) },
            before = { if (progress.canMove) Control(Sign.SEEK_BACK, stringResource(Res.string.live_replay_back)) { moves.skip(forward = false) } },
            after = { if (progress.canMove) Control(Sign.SEEK_FORWARD, stringResource(Res.string.live_replay_forward)) { moves.skip(forward = true) } },
        )
        if (progress.still == ReplayStill.WHOLE_ONLY) BasicText(stringResource(Res.string.live_replay_cannot_move), style = text(13, CadranColors.TextSecondary))
    }
}

/** How far the replay that [session] plays is, where there is no room for its line; nothing for a live. */
@Composable
internal fun ReplayShare(session: LiveSession<*>) {
    val moves = session.moves
    val now by remember(moves) { moves.progress }.collectAsState(moves.current)
    ProgressBar(now?.share)
}

/** A place that is known to the minute alone. */
@Composable
private fun shownMinutes(positionMs: Long): String {
    val minutes = positionMs.milliseconds.inWholeMinutes.toInt()
    return if (minutes < 60) stringResource(Res.string.guide_minutes, minutes) else stringResource(Res.string.movies_hours_minutes, minutes / 60, minutes % 60)
}

/**
 * Does what [key] does in a movie, while a replay plays and the channels are not over it: false for any other key, and over a live, whose
 * keys are left as they are. [isHeld] tells that the key repeats by itself.
 */
fun LiveSession<*>.takesReplayKey(key: Key, isHeld: Boolean): Boolean {
    val now = state.value
    if (now.replay == null || touch.value.list) return false
    when (key) {
        Key.Spacebar, Key.MediaPlayPause -> if (!isHeld) togglePause()
        Key.MediaPlay -> if (now.paused) togglePause()
        Key.MediaPause -> if (!now.paused) togglePause()
        in BACK, in FORWARD -> {
            if (moves.current?.canMove != true) return false
            moves.move(forward = key in FORWARD, isHeld)
        }
        else -> return false
    }
    touched(Touch.SHOW_CONTROLS)
    return true
}

private val BACK = setOf(Key.DirectionLeft, Key.MediaRewind)
private val FORWARD = setOf(Key.DirectionRight, Key.MediaFastForward)

/**
 * [replayKeys] where the picture has the window and nothing else may have the keyboard: once its controls are gone, a key would reach nothing.
 * This has it then, as long as [isReached]: over a live, and under the drawer, it is left where it is.
 */
@Composable
internal fun Modifier.replayKeysOfTheWindow(session: LiveSession<*>, isReached: Boolean, areControlsShown: Boolean): Modifier {
    val focus = remember(session) { FocusRequester() }
    val isInside = remember(session) { booleanArrayOf(false) }
    LaunchedEffect(session, isReached, areControlsShown) { if (isReached && !isInside[0]) focus.requestFocus() }
    return replayKeys(session).onFocusChanged { isInside[0] = it.hasFocus }.focusRequester(focus).focusable(isReached)
}

/** The keys of a replay, wherever the keyboard is among what is under this. */
@Composable
internal fun Modifier.replayKeys(session: LiveSession<*>): Modifier {
    val down = remember(session) { arrayOfNulls<Key>(1) }
    return onKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) {
            down[0] = null
            return@onKeyEvent false
        }
        val isHeld = down[0] == event.key
        down[0] = event.key
        val hasCommand = event.isCtrlPressed || event.isAltPressed || event.isMetaPressed || event.isShiftPressed
        !hasCommand && session.takesReplayKey(event.key, isHeld)
    }
}
