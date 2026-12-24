package io.github.zimbrel.qorvel.tv.remote

import android.view.KeyEvent
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import kotlin.time.Duration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Each key of the remote that reaches the app, whatever it does and whichever window has it: what tells whether somebody is still
 * there. [elapsed] is the time since the device started, sleep included, never its hour.
 */
@Stable
class RemoteTouches(val elapsed: () -> Duration) {
    private val count = MutableStateFlow(0L)

    /** How many keys went down so far. */
    val presses: StateFlow<Long> = count.asStateFlow()

    /** When the last of them went down, in [elapsed] time; when they started to be counted before any. */
    @Volatile
    var lastAt: Duration = elapsed()
        private set

    fun touch() {
        lastAt = elapsed()
        count.update { it + 1 }
    }
}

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
