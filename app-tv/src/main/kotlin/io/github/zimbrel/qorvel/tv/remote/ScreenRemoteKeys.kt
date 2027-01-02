package io.github.zimbrel.qorvel.tv.remote

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.KeyPress
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.core.remote.RemoteMapping

/** The default table with no override: one instance, so that it stays a stable key of remember. */
internal val DefaultMapping = RemoteMapping()

/**
 * A [GestureDetector] that lives as long as the screen, rebuilt when [mapping] or [timing] changes.
 * The detector replaced, or the screen left, drops its short press still awaiting a double one.
 * [onAction] receives the resolved action and the key code (a digit's value, for instance), but for [RemoteAction.QUIT] and
 * [RemoteAction.BACK_TO_LIVE], which go to [LocalLongBack]; [onPress] is told of each press as the key goes down,
 * [onHeld] of the action of a key that has no other gesture, each time the held key repeats, and [asShort] is asked what a short press does.
 * While [givesLiveBack], the screen plays something else than the live: any press set to go back to live is then its own too, but a long Back.
 */
@Composable
fun rememberGestureDetector(
    mapping: RemoteMapping = LocalRemoteControls.current.mapping,
    timing: GestureTiming = LocalRemoteControls.current.timing,
    onPress: () -> Unit = {},
    onHeld: (RemoteAction, Int) -> Unit = { _, _ -> },
    asShort: (Int, RemoteAction?) -> RemoteAction? = { _, action -> action },
    givesLiveBack: () -> Boolean = { false },
    onAction: (RemoteAction, Int) -> Unit,
): GestureDetector {
    val scope = rememberCoroutineScope()
    val currentOnAction by rememberUpdatedState(onAction)
    val currentOnPress by rememberUpdatedState(onPress)
    val currentOnHeld by rememberUpdatedState(onHeld)
    val currentAsShort by rememberUpdatedState(asShort)
    val currentGivesLiveBack by rememberUpdatedState(givesLiveBack)
    // The app's, whichever screen the press was on.
    val longBack by rememberUpdatedState(LocalLongBack.current)
    val detector = remember(mapping, timing, scope) {
        GestureDetector(
            mapping, timing, scope, { currentOnPress() },
            takes = { action, press ->
                val isItsOwn = action == RemoteAction.BACK_TO_LIVE && press != KeyPress(RemoteKeys.BACK, Gesture.LONG) && currentGivesLiveBack()
                (!isItsOwn && isLongBack(action, press)).also { if (it) longBack?.press() }
            },
            onHeld = { action, keyCode -> currentOnHeld(action, keyCode) },
            asShort = { keyCode, action -> currentAsShort(keyCode, action) },
        ) { action, keyCode -> currentOnAction(action, keyCode) }
    }
    DisposableEffect(detector) { onDispose { detector.cancelPending() } }
    return detector
}

/** Whether [action] is what a long Back does, whichever key it was given to. A short Back called so is the screen's own: it is the way out of a paused live. */
private fun isLongBack(action: RemoteAction, press: KeyPress) =
    action == RemoteAction.QUIT || (action == RemoteAction.BACK_TO_LIVE && press != KeyPress(RemoteKeys.BACK, Gesture.SHORT))

/** Declares the screen's remote context: its keys go through [detector] before its children see them. */
fun Modifier.remoteKeys(context: RemoteContext, detector: GestureDetector): Modifier =
    onPreviewKeyEvent { detector.onKeyEvent(context, it.nativeKeyEvent) }

/**
 * Back for a screen under [remoteKeys]. From Android 16, for an app that targets it, the system takes the release of Back for itself: the
 * key goes down to the screen, then the system calls back as it is let go, before the screen sees a cancelled release. [detector] then
 * ends the press it saw go down, long and double ones included; a callback with no key before it, a back gesture, is a short press.
 * Below Android 16 the key comes whole and this is not called.
 *
 * The end of a long Back that led to this screen is none of its presses. Without [hasRemote], Back is for what is over the screen, even where the screen is made
 * anew under it.
 */
@Composable
fun RemoteBack(context: RemoteContext, detector: GestureDetector, hasRemote: Boolean = true) {
    val longBack = LocalLongBack.current
    BackHandler(enabled = hasRemote) { if (longBack?.isLetGo() != true) detector.tap(context, RemoteKeys.BACK) }
}
