package io.github.zimbrel.qorvel.tv.remote

import android.view.KeyEvent
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.staticCompositionLocalOf

/** Those of the app; none where nothing counts them. */
internal val LocalRemoteTouches = staticCompositionLocalOf<RemoteTouches?> { null }

/**
 * Counts in [LocalRemoteTouches] each key that goes down in [window], before the window gives it to what has the focus: a key that
 * nothing takes counts too.
 */
@Composable
internal fun TouchedThrough(window: Window?) {
    val touches = LocalRemoteTouches.current
    DisposableEffect(window, touches) {
        val former = window?.callback
        if (window == null || touches == null || former == null) return@DisposableEffect onDispose {}
        val counting = CountingCallback(former, touches)
        window.callback = counting
        onDispose { if (window.callback === counting) window.callback = former }
    }
}

private class CountingCallback(private val inner: Window.Callback, private val touches: RemoteTouches) : Window.Callback by inner {
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) touches.touch()
        return inner.dispatchKeyEvent(event)
    }
}
