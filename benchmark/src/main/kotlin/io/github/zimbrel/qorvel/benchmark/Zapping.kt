package io.github.zimbrel.qorvel.benchmark

import android.view.KeyEvent
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By

/** As many as a budget on their slowest tenth takes. */
internal const val ZAPS = 20

/** Longer than a zap may take, and far more than a provider asks between two streams. */
private const val WATCHED_MS = 2_500L

private const val OPENED_MS = 60_000L

/** What the list takes to make room for the window. */
private const val KEY_MS = 1_000L

internal const val FINE_POLL_MS = 50L

/** Imports the channels to zap between as the only source of the app, then opens the first one, [prepared] in the list, and lets it play. */
internal fun MacrobenchmarkScope.watchFirstChannel(source: LocalSource, prepared: (channel: String) -> Unit = {}) {
    val (first, second) = LocalSource.ZAP_CHANNELS.keys.toList()
    importList(source.zapListAddress, By.text(first))
    prepared(first)
    openOnTheWholeScreen(first, other = second)
    device.awaitScreen("the stream of the first channel", OPENED_MS) { source.connections.openedSoFar() > 0 }
    Thread.sleep(2 * WATCHED_MS)
}

/**
 * Opens [channel], which the remote is on in the list: OK plays it in the window of the list, then on the whole screen, where [other],
 * which the list names too, is no longer seen.
 */
internal fun MacrobenchmarkScope.openOnTheWholeScreen(channel: String, other: String) {
    repeat(2) {
        device.pressDPadCenter()
        Thread.sleep(KEY_MS)
    }
    device.awaitScreen("$channel on the whole screen", OPENED_MS, FINE_POLL_MS) { !hasObject(By.text(other)) }
}

/** Has libVLC read [channel], which the remote is on in the list, by its menu: the engines are above its last two entries, libVLC the last of them. */
internal fun MacrobenchmarkScope.readWithLibVlc(channel: String) {
    holdKey(KeyEvent.KEYCODE_DPAD_CENTER, steps = LONG_PRESS_STEPS)
    device.awaitScreen("the menu of $channel", MENU_MS) { hasObject(By.text(MENU_ENTRY)) }
    // The last entry stays under the remote, however many there are.
    repeat(MENU_ENTRIES) { device.pressDPadDown() }
    repeat(2) { device.pressDPadUp() }
    device.pressDPadCenter()
    device.awaitScreen("the engines", MENU_MS) { hasObject(By.text("Media3")) }
    repeat(2) { device.pressDPadDown() }
    device.pressDPadCenter()
    device.awaitScreen("libVLC chosen for $channel", MENU_MS, FINE_POLL_MS) { hasObject(By.text("Engine of $channel: libVLC")) }
}

/** One that every channel has, whatever fits on the screen. */
private const val MENU_ENTRY = "Rename"

/** More than a menu has. */
private const val MENU_ENTRIES = 16
private const val MENU_MS = 10_000L

/** Longer than the half second a long press takes. */
private const val LONG_PRESS_STEPS = 16

/** Goes to the next channel, by its key, and watches it for a moment. */
internal fun MacrobenchmarkScope.zap() {
    device.pressKeyCode(KeyEvent.KEYCODE_CHANNEL_UP)
    Thread.sleep(WATCHED_MS)
}
