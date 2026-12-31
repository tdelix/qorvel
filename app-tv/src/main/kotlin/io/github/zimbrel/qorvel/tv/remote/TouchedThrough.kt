package io.github.zimbrel.qorvel.tv.remote

import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf

/** Those of the app; none where nothing counts them. */
internal val LocalRemoteTouches = staticCompositionLocalOf<RemoteTouches?> { null }

/**
 * Counts in [LocalRemoteTouches] each key that goes down in [window], before the window gives it to what has the focus: a key that
 * nothing takes counts too. A finger on it is told to [LocalFinger], where the device has one.
 */
@Composable
internal fun TouchedThrough(window: Window?) {
    val touches = LocalRemoteTouches.current
    val finger = LocalFinger.current
    DisposableEffect(window, touches, finger) {
        val former = window?.callback
        if (window == null || touches == null || former == null) return@DisposableEffect onDispose {}
        val counting = CountingCallback(former, touches, finger)
        window.callback = counting
        onDispose { if (window.callback === counting) window.callback = former }
    }
}

private class CountingCallback(private val inner: Window.Callback, private val touches: RemoteTouches, private val onFinger: (() -> Unit)?) : Window.Callback by inner {
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) touches.touch(isForTheApp = event.keyCode !in VOLUME_KEYS)
        return inner.dispatchKeyEvent(event)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        // Lifted, not put down: the gesture that goes back starts as a touch, which the system then takes away.
        if (onFinger != null && event.actionMasked == MotionEvent.ACTION_UP && event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER) {
            touches.touch()
            onFinger()
        }
        return inner.dispatchTouchEvent(event)
    }
}

private val VOLUME_KEYS = setOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_MUTE)

/** What a finger lifted from a window of the app does; null where there is none, as on a TV, and over what a finger can press. */
internal val LocalFinger = compositionLocalOf<(() -> Unit)?> { null }
