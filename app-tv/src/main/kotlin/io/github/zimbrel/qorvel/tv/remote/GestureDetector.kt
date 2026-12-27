package io.github.zimbrel.qorvel.tv.remote

import android.os.SystemClock
import android.view.KeyEvent
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.KeyPress
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import io.github.zimbrel.qorvel.core.remote.RemoteStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Delays of the three gestures, adjustable. */
data class GestureTiming(
    val longPressMillis: Long = DEFAULT_LONG_PRESS_MILLIS,
    val doubleTapMillis: Long = DEFAULT_DOUBLE_TAP_MILLIS,
) {
    companion object {
        /**
         * The project's choice, not ViewConfiguration's long-press timeout: that one moved from 500 to
         * 400 ms across Android versions, and the threshold must not depend on the device.
         */
        const val DEFAULT_LONG_PRESS_MILLIS = 500L

        /** ViewConfiguration's double-tap timeout, the same on every version. */
        const val DEFAULT_DOUBLE_TAP_MILLIS = RemoteStore.DEFAULT_DOUBLE_PRESS_MILLIS
    }
}

/**
 * Turns KeyEvents into short, long and double presses and sends the action [mapping] resolves for
 * the screen's context to [onAction], with the key code.
 *
 * A key with neither a long nor a double press bound fires on press, without waiting. A double press
 * is only awaited where one is bound, since it delays the short press. A key the mapping
 * leaves to the screen ([RemoteAction.NAVIGATE]) or binds to nothing reaches the screen untouched.
 * Press durations are read from the events' own times; the double-press delay runs in [scope].
 * [onPress] is called as a key goes down, before any action of that press: what the viewer saw then may be gone once the
 * action comes. [onHeld] is told again and again of the action a key fired on press, as long as it is held. [takes] sees each action with its press before [onAction], which never hears of those it returns true for.
 * [asShort] gives what the short press of a key does from what [mapping] makes of it, as the key goes down and after [onPress]: for a screen that then needs the key.
 */
class GestureDetector(
    private val mapping: RemoteMapping,
    private val timing: GestureTiming,
    private val scope: CoroutineScope,
    private val onPress: () -> Unit = {},
    private val takes: (RemoteAction, KeyPress) -> Boolean = { _, _ -> false },
    private val onHeld: (RemoteAction, Int) -> Unit = { _, _ -> },
    private val asShort: (Int, RemoteAction?) -> RemoteAction? = { _, action -> action },
    private val onAction: (RemoteAction, Int) -> Unit,
) {

    /** How one press is handled, chosen when the key goes down. */
    private enum class Handling {
        /** Left to the screen: no gesture is bound, or the short press is the screen's own. */
        PASS,

        /** Only the short press is bound: fired on press, the rest of the press consumed. */
        IMMEDIATE,

        /** The short press is the screen's own but a long press is bound: captured at the threshold. */
        PASS_UNTIL_LONG,

        /** Long or double press bound: consumed, resolved at the threshold or on release. */
        TRACK,
    }

    private class Actions(val short: RemoteAction?, val long: RemoteAction?, val double: RemoteAction?)

    private class Press(val keyCode: Int, val downTime: Long, val handling: Handling, val actions: Actions, var resolved: Boolean = false)

    private class PendingDouble(val keyCode: Int, val actions: Actions, val job: Job)

    private var press: Press? = null
    private var pending: PendingDouble? = null

    /** True when the event is consumed: the screen and the system must not see it. */
    fun onKeyEvent(context: RemoteContext, event: KeyEvent): Boolean {
        val keyCode = normalized(event.keyCode)
        if (keyCode in SYSTEM_KEYS) return false
        return when (event.action) {
            KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) begin(context, keyCode, event.downTime) else onRepeat(keyCode, event)
            KeyEvent.ACTION_UP -> onRelease(keyCode, event)
            else -> false
        }
    }

    /**
     * [keyCode] let go, as the system reports it by a callback instead of its release: Back, since Android 16. The key went down here
     * first, and the press lasted from then; a short one where it did not.
     */
    fun tap(context: RemoteContext, keyCode: Int) {
        val now = SystemClock.uptimeMillis()
        val downTime = press?.takeIf { it.keyCode == normalized(keyCode) }?.downTime
            ?: now.also { onKeyEvent(context, KeyEvent(it, it, KeyEvent.ACTION_DOWN, keyCode, 0)) }
        onKeyEvent(context, KeyEvent(downTime, now, KeyEvent.ACTION_UP, keyCode, 0))
    }

    private fun begin(context: RemoteContext, keyCode: Int, downTime: Long): Boolean {
        pending?.let { first ->
            first.job.cancel()
            pending = null
            if (first.keyCode == keyCode) {
                emit(first.actions.double, keyCode, Gesture.DOUBLE)
                press = Press(keyCode, downTime, Handling.TRACK, first.actions, resolved = true)
                return true
            }
            emit(first.actions.short, first.keyCode, Gesture.SHORT)
        }
        onPress()
        val actions = Actions(
            short = asShort(keyCode, mapping.actionOn(context, keyCode, Gesture.SHORT)),
            long = mapping.actionOn(context, keyCode, Gesture.LONG),
            double = mapping.actionOn(context, keyCode, Gesture.DOUBLE),
        )
        val current = Press(keyCode, downTime, handlingOf(actions), actions)
        press = current
        return when (current.handling) {
            Handling.PASS, Handling.PASS_UNTIL_LONG -> false
            Handling.IMMEDIATE -> {
                emit(actions.short, keyCode, Gesture.SHORT)
                current.resolved = true
                true
            }
            Handling.TRACK -> true
        }
    }

    private fun onRepeat(keyCode: Int, event: KeyEvent): Boolean {
        val current = press?.takeIf { it.keyCode == keyCode } ?: return false
        if (current.handling == Handling.PASS) return false
        if (current.handling == Handling.IMMEDIATE) current.actions.short?.takeIf { it != RemoteAction.NONE }?.let { onHeld(it, keyCode) }
        if (current.resolved) return true
        if (isLong(event) && captures(current.actions.long)) {
            emit(current.actions.long, keyCode, Gesture.LONG)
            current.resolved = true
            return true
        }
        return current.handling == Handling.TRACK
    }

    /**
     * Drops the short press awaiting a second one, without emitting it: the detector is replaced or
     * its screen left, and a stale action must not reach the next one.
     */
    fun cancelPending() {
        pending?.job?.cancel()
        pending = null
    }

    private fun onRelease(keyCode: Int, event: KeyEvent): Boolean {
        val current = press?.takeIf { it.keyCode == keyCode } ?: return false
        press = null
        if (current.handling == Handling.PASS) return false
        if (current.resolved) return true
        // A canceled release (focus or window lost mid-press) is no gesture: nothing is emitted, and
        // the screen gets its release only when it had the press.
        if (event.isCanceled) return current.handling != Handling.PASS_UNTIL_LONG
        val actions = current.actions
        return when {
            isLong(event) && captures(actions.long) -> {
                emit(actions.long, keyCode, Gesture.LONG)
                true
            }
            current.handling == Handling.PASS_UNTIL_LONG -> false
            captures(actions.double) -> {
                awaitSecondPress(keyCode, actions)
                true
            }
            else -> {
                emit(actions.short, keyCode, Gesture.SHORT)
                true
            }
        }
    }

    private fun awaitSecondPress(keyCode: Int, actions: Actions) {
        val job = scope.launch {
            delay(timing.doubleTapMillis)
            pending = null
            emit(actions.short, keyCode, Gesture.SHORT)
        }
        pending = PendingDouble(keyCode, actions, job)
    }

    private fun isLong(event: KeyEvent) = event.eventTime - event.downTime >= timing.longPressMillis

    private fun emit(action: RemoteAction?, keyCode: Int, gesture: Gesture) {
        if (action == null || action == RemoteAction.NONE || action == RemoteAction.NAVIGATE) return
        if (!takes(action, KeyPress(keyCode, gesture))) onAction(action, keyCode)
    }

    companion object {
        /** The key of a mapping that the Android key [keyCode] is, null for those that never reach one. */
        fun mappable(keyCode: Int): Int? = normalized(keyCode).takeUnless { it in SYSTEM_KEYS || it == KeyEvent.KEYCODE_UNKNOWN }

        /** What [mapping] makes of a press, as it is felt: nothing where the screen has no use for it, and the short press of a key no longer reaches the screen once another gesture is bound. */
        fun felt(mapping: RemoteMapping, context: RemoteContext, keyCode: Int, gesture: Gesture): RemoteAction? {
            fun of(its: Gesture) = mapping.actionOn(context, keyCode, its)
            val action = of(gesture)
            return when {
                gesture == Gesture.SHORT && action == null && (captures(of(Gesture.LONG)) || captures(of(Gesture.DOUBLE))) -> RemoteAction.NONE
                // The first press is the screen's own: a second one is never waited for.
                gesture == Gesture.DOUBLE && captures(action) && of(Gesture.SHORT) == RemoteAction.NAVIGATE -> RemoteAction.NAVIGATE
                else -> action?.takeIf { serves(context, it) }
            }
        }

        /**
         * Keys the system keeps: never captured, even if a mapping names them.
         * Not KeyEvent.isSystem(): it also counts Back, Menu and the media keys, which the app maps.
         */
        private val SYSTEM_KEYS = setOf(
            KeyEvent.KEYCODE_HOME,
            KeyEvent.KEYCODE_POWER,
            KeyEvent.KEYCODE_SLEEP,
            KeyEvent.KEYCODE_WAKEUP,
            KeyEvent.KEYCODE_VOLUME_UP,
            KeyEvent.KEYCODE_VOLUME_DOWN,
            KeyEvent.KEYCODE_VOLUME_MUTE,
            KeyEvent.KEYCODE_APP_SWITCH,
            KeyEvent.KEYCODE_ASSIST,
            KeyEvent.KEYCODE_VOICE_ASSIST,
        )

        /** OK of generic remotes and keyboards: the navigation guard only knows DPAD_CENTER. */
        private val OK_EQUIVALENTS = setOf(KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A)

        private fun normalized(keyCode: Int) = if (keyCode in OK_EQUIVALENTS) RemoteKeys.DPAD_CENTER else keyCode

        /** A bound action, NONE included (it silences the key): NAVIGATE and null leave it to the screen. */
        private fun captures(action: RemoteAction?) = action != null && action != RemoteAction.NAVIGATE

        private fun handlingOf(actions: Actions): Handling = when {
            actions.short == RemoteAction.NAVIGATE ->
                if (captures(actions.long)) Handling.PASS_UNTIL_LONG else Handling.PASS
            captures(actions.long) || captures(actions.double) -> Handling.TRACK
            captures(actions.short) -> Handling.IMMEDIATE
            else -> Handling.PASS
        }
    }
}
