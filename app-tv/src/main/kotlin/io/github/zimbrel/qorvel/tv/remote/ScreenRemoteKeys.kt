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
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.core.remote.RemoteMapping

/** The default table with no override: one instance, so that it stays a stable key of remember. */
internal val DefaultMapping = RemoteMapping()

/**
 * A [GestureDetector] that lives as long as the screen, rebuilt when [mapping] or [timing] changes.
 * The detector replaced, or the screen left, drops its short press still awaiting a double one.
 * [onAction] receives the resolved action and the key code (a digit's value, for instance), but for [RemoteAction.QUIT], which goes to
 * [LocalLongBack]; [onPress] is told of each press as the key goes down.
 */
@Composable
fun rememberGestureDetector(
    mapping: RemoteMapping = LocalRemoteControls.current.mapping,
    timing: GestureTiming = LocalRemoteControls.current.timing,
    onPress: () -> Unit = {},
    onAction: (RemoteAction, Int) -> Unit,
): GestureDetector {
    val scope = rememberCoroutineScope()
    val currentOnAction by rememberUpdatedState(onAction)
    val currentOnPress by rememberUpdatedState(onPress)
    // The app's question, whichever screen the press was on.
    val longBack by rememberUpdatedState(LocalLongBack.current)
    val detector = remember(mapping, timing, scope) {
        GestureDetector(mapping, timing, scope, { currentOnPress() }) { action, keyCode ->
            if (action == RemoteAction.QUIT) longBack?.invoke() else currentOnAction(action, keyCode)
        }
    }
    DisposableEffect(detector) { onDispose { detector.cancelPending() } }
    return detector
}

/** Declares the screen's remote context: its keys go through [detector] before its children see them. */
fun Modifier.remoteKeys(context: RemoteContext, detector: GestureDetector): Modifier =
    onPreviewKeyEvent { detector.onKeyEvent(context, it.nativeKeyEvent) }

/**
 * Back for a screen under [remoteKeys]. From Android 16, for an app that targets it, the system takes the release of Back for itself: the
 * key goes down to the screen, then the system calls back as it is let go, before the screen sees a cancelled release. [detector] then
 * ends the press it saw go down, long and double ones included; a callback with no key before it, a back gesture, is a short press.
 * Below Android 16 the key comes whole and this is not called.
 */
@Composable
fun RemoteBack(context: RemoteContext, detector: GestureDetector) = BackHandler { detector.tap(context, RemoteKeys.BACK) }
