package io.github.zimbrel.qorvel.tv.remote

import android.view.KeyEvent
import android.view.Window
import androidx.activity.OnBackPressedCallback
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf

/** What a long Back asks for wherever it is pressed, the question to leave the app; nothing where nobody asks it. */
val LocalLongBack = staticCompositionLocalOf<(() -> Unit)?> { null }

/**
 * A long Back anywhere in [window]: [onLong] as soon as it has been held long enough, before it is let go, whichever screen has the
 * remote, those that leave Back to the system included. While [isEnabled] is false, Back is left as it is.
 *
 * The press is the window's own then: its release reaches what had it only as a cancelled one, which no screen takes for a Back.
 * Dialogs are windows of their own: Back held on one stays theirs.
 */
@Composable
internal fun LongBackThrough(window: Window?, isEnabled: Boolean, onLong: () -> Unit) {
    val longPressMillis = LocalRemoteControls.current.timing.longPressMillis
    val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val enabled by rememberUpdatedState(isEnabled)
    val currentOnLong by rememberUpdatedState(onLong)
    DisposableEffect(window, longPressMillis, dispatcher) {
        val former = window?.callback
        if (window == null || former == null) return@DisposableEffect onDispose {}
        val watching = LongBackCallback(former, longPressMillis, dispatcher, { enabled }) { currentOnLong() }
        window.callback = watching
        onDispose {
            watching.forget()
            if (window.callback === watching) window.callback = former
        }
    }
}

internal class LongBackCallback(
    private val inner: Window.Callback,
    private val longPressMillis: Long,
    private val dispatcher: OnBackPressedDispatcher?,
    private val isEnabled: () -> Boolean,
    private val onLong: () -> Unit,
) : Window.Callback by inner {

    /** When the press taken as a long one went down; null while there is none. */
    private var taken: Long? = null

    /**
     * From Android 16, for an app that targets it, the system calls back as Back is let go, before this window sees the key: that call is
     * the end of the press already taken, and no screen is to have it.
     */
    private val release = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() = forget()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_BACK) return inner.dispatchKeyEvent(event)
        val isTaken = taken == event.downTime
        when {
            event.action == KeyEvent.ACTION_DOWN && isTaken -> return true
            event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 -> forget()
            event.action == KeyEvent.ACTION_DOWN && event.eventTime - event.downTime >= longPressMillis && isEnabled() -> {
                taken = event.downTime
                dispatcher?.addCallback(release)
                onLong()
                return true
            }
            event.action == KeyEvent.ACTION_UP && isTaken -> {
                forget()
                return inner.dispatchKeyEvent(KeyEvent.changeFlags(event, event.flags or KeyEvent.FLAG_CANCELED))
            }
        }
        return inner.dispatchKeyEvent(event)
    }

    /** No press is taken any more. */
    fun forget() {
        taken = null
        release.remove()
    }
}
