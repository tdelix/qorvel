package io.github.zimbrel.qorvel.benchmark

import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import androidx.test.platform.app.InstrumentationRegistry

/**
 * [keyCode] held down as a remote does: pressed, then repeated [steps] times, [periodMs] apart, then released. The `input` shell
 * command has no held key: it sends a long press as the three events at once, which the app takes for a short one. Each event waits
 * until the app has taken it, so a screen that is slow is not buried under the repeats.
 */
internal fun holdKey(keyCode: Int, steps: Int, periodMs: Long = REPEAT_MS) {
    val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
    val down = SystemClock.uptimeMillis()
    fun send(action: Int, repeat: Int) = check(
        automation.injectInputEvent(KeyEvent(down, SystemClock.uptimeMillis(), action, keyCode, repeat, 0, -1, 0, 0, InputDevice.SOURCE_DPAD), true),
    ) { "Key $keyCode not sent" }
    send(KeyEvent.ACTION_DOWN, 0)
    for (repeat in 1..steps) {
        Thread.sleep(periodMs)
        send(KeyEvent.ACTION_DOWN, repeat)
    }
    send(KeyEvent.ACTION_UP, 0)
}

/** A remote's key repeat. */
private const val REPEAT_MS = 50L
