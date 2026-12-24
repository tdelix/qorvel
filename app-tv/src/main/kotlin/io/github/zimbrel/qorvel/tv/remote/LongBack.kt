package io.github.zimbrel.qorvel.tv.remote

import android.view.KeyEvent
import android.view.Window
import androidx.activity.OnBackPressedCallback
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * What a long Back does wherever it is pressed: what plays gets the whole screen, all that is over it closed; there already, or with
 * nothing playing, [onAsk] asks whether to leave the app.
 */
@Stable
class LongBack(private val onAsk: () -> Unit) {

    /**
     * Set by the screens over live as long as they are there: gives what plays the whole screen, and returns false where the question is
     * to be asked instead. Told whether a dialog was just closed: over the whole screen, closing it was the way back.
     */
    internal var toLive: ((fromDialog: Boolean) -> Boolean)? by mutableStateOf(null)

    /** Set by a screen with something to lose: true when it asks before it is left, or is not to be left now. Nothing else is done then. */
    internal var asksFirst: (() -> Boolean)? by mutableStateOf(null)

    /** What watches the window of the app, under the dialogs. */
    internal var main: LongBackCallback? = null

    fun press() = goOn(fromDialog = false)

    /** Held on a dialog since [downTime]: [onClose], as a short Back does, then as on the screen under it, where the key is let go. */
    internal fun pressOnDialog(downTime: Long, onClose: () -> Unit) {
        onClose()
        main?.take(downTime)
        goOn(fromDialog = true)
    }

    /** True when the system calls back for the release of the long Back that was just taken, which is then over. */
    internal fun isLetGo(): Boolean = main?.isLetGo() == true

    private fun goOn(fromDialog: Boolean) {
        if (asksFirst?.invoke() == true) return
        if (toLive?.invoke(fromDialog) != true) onAsk()
    }
}

/** What a long Back does wherever it is pressed; nothing where nobody says it. */
val LocalLongBack = staticCompositionLocalOf<LongBack?> { null }

/** Has a long Back ask [asksFirst] before it leaves the screen this is on ([LongBack.asksFirst]). */
@Composable
internal fun AsksBeforeLongBack(asksFirst: () -> Boolean) {
    val longBack = LocalLongBack.current ?: return
    val current by rememberUpdatedState(asksFirst)
    DisposableEffect(longBack) {
        val asks = { current() }
        longBack.asksFirst = asks
        onDispose { if (longBack.asksFirst === asks) longBack.asksFirst = null }
    }
}

/** A long Back on the dialog in [window]: it closes by [onClose], and then as on the screen under it; left to the dialog away from live. */
@Composable
internal fun LongBackThroughDialog(window: Window?, isEnabled: Boolean = true, onClose: () -> Unit) {
    val longBack = LocalLongBack.current
    LongBackThrough(window, isEnabled && longBack?.toLive != null) { downTime -> longBack?.pressOnDialog(downTime, onClose) }
}

/**
 * A long Back anywhere in [window]: [onLong], given when it went down, as soon as it has been held long enough, before it is let go, whichever screen has the
 * remote, those that leave Back to the system included. While [isEnabled] is false, Back is left as it is.
 *
 * The press is the window's own then: its release reaches what had it only as a cancelled one, which no screen takes for a Back.
 * Dialogs are windows of their own ([LongBackThroughDialog]). [onWatching] is given what watches this one, null once it no longer does.
 */
@Composable
internal fun LongBackThrough(window: Window?, isEnabled: Boolean, onWatching: (LongBackCallback?) -> Unit = {}, onLong: (downTime: Long) -> Unit) {
    val longPressMillis = LocalRemoteControls.current.timing.longPressMillis
    val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val enabled by rememberUpdatedState(isEnabled)
    val currentOnLong by rememberUpdatedState(onLong)
    DisposableEffect(window, longPressMillis, dispatcher) {
        val former = window?.callback
        if (window == null || former == null) return@DisposableEffect onDispose {}
        val watching = LongBackCallback(former, longPressMillis, dispatcher, { enabled }) { currentOnLong(it) }
        window.callback = watching
        onWatching(watching)
        onDispose {
            watching.forget()
            onWatching(null)
            if (window.callback === watching) window.callback = former
        }
    }
}

internal class LongBackCallback(
    private val inner: Window.Callback,
    private val longPressMillis: Long,
    private val dispatcher: OnBackPressedDispatcher?,
    private val isEnabled: () -> Boolean,
    private val onLong: (downTime: Long) -> Unit,
) : Window.Callback by inner {

    /** When the press taken as a long one went down; null while there is none. */
    private var taken: Long? = null

    /** When the last press this window saw from its start went down. */
    private var begun: Long? = null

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
            event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 -> {
                forget()
                begun = event.downTime
            }
            event.action == KeyEvent.ACTION_DOWN && event.eventTime - event.downTime >= longPressMillis && isEnabled() -> {
                take(event.downTime)
                // Held since a window that closed or was left meanwhile, it was that one's: what is left of it does nothing here.
                if (begun == event.downTime) onLong(event.downTime)
                return true
            }
            event.action == KeyEvent.ACTION_UP && isTaken -> {
                forget()
                return inner.dispatchKeyEvent(KeyEvent.changeFlags(event, event.flags or KeyEvent.FLAG_CANCELED))
            }
        }
        return inner.dispatchKeyEvent(event)
    }

    /** The press that went down at [downTime], here or on another window, is over for the screens of this one. */
    fun take(downTime: Long) {
        forget()
        taken = downTime
        dispatcher?.addCallback(release)
    }

    /** Whether a press is taken, which ends here. */
    fun isLetGo(): Boolean = (taken != null).also { if (it) forget() }

    /** No press is taken any more. */
    fun forget() {
        taken = null
        release.remove()
    }
}
