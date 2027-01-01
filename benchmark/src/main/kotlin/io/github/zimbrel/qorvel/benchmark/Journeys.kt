package io.github.zimbrel.qorvel.benchmark

import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice

/** What the benches, the generation of the baseline profile and its comparison do alike in the app, by the keys of a remote alone. */

/** From the form of sources, imports the list of 1 000 channels and waits for its guide, which the app adds and reads by itself. */
internal fun MacrobenchmarkScope.importGuidedList(source: LocalSource) {
    typeAddress(source.guidedListAddress)
    device.pressDPadCenter()
    awaitProgrammes(LIST_MS + GUIDE_MS)
    Thread.sleep(SETTLE_MS)
}

/** The guide is read once the list is in; the programmes of the first channel are by the list. */
internal fun MacrobenchmarkScope.awaitProgrammes(limitMs: Long) =
    device.awaitScreen("the programmes of the guide", limitMs, POLL_MS) { hasObject(By.textStartsWith(LocalSource.PROGRAMME_NAME)) }

/** OK on the channel the list is on plays it in the window, the list staying as it is. */
internal fun MacrobenchmarkScope.playInTheWindow() {
    device.pressDPadCenter()
    Thread.sleep(PLAY_MS)
}

/** From the list, by the Guide key: the grid opens on the channel the list is on. */
internal fun MacrobenchmarkScope.openGuide() {
    device.pressKeyCode(KeyEvent.KEYCODE_GUIDE)
    // The list shows several programmes of the channel the remote is on, and only the one on air of every other. In the grid, a channel
    // may have a single one on the screen, a long one, but never all of them do, whatever the hour.
    device.awaitScreen("the grid of the guide", SCREEN_MS, POLL_MS) { channelsWithSeveralProgrammes() > 1 }
    Thread.sleep(SETTLE_MS)
}

/** Read from the titles on the screen, "Programme <channel>.<number>"; one that leaves the screen as it is read does not count. */
private fun UiDevice.channelsWithSeveralProgrammes(): Int =
    findObjects(By.textStartsWith(LocalSource.PROGRAMME_NAME)).mapNotNull { runCatching { it.text }.getOrNull() }.distinct()
        .groupingBy { it.removePrefix(LocalSource.PROGRAMME_NAME).substringBefore('.') }.eachCount().count { it.value > 1 }

/** Down along the first group and on, two groups ahead, then back up as far: the list ends where it began. */
internal fun MacrobenchmarkScope.scrollList() {
    holdKey(KeyEvent.KEYCODE_DPAD_DOWN, LIST_STEPS)
    repeat(GROUPS) { jumpGroup(KeyEvent.KEYCODE_CHANNEL_UP) }
    holdKey(KeyEvent.KEYCODE_DPAD_DOWN, LIST_STEPS)
    holdKey(KeyEvent.KEYCODE_DPAD_UP, LIST_STEPS)
    repeat(GROUPS) { jumpGroup(KeyEvent.KEYCODE_CHANNEL_DOWN) }
    holdKey(KeyEvent.KEYCODE_DPAD_UP, LIST_STEPS)
}

/** Down the channels, on two groups, along the time and back, then up as far: the grid ends where it began. */
internal fun MacrobenchmarkScope.scrollGuide() {
    holdKey(KeyEvent.KEYCODE_DPAD_DOWN, GUIDE_STEPS)
    repeat(GROUPS) { jumpGroup(KeyEvent.KEYCODE_CHANNEL_UP) }
    holdKey(KeyEvent.KEYCODE_DPAD_RIGHT, TIME_STEPS)
    holdKey(KeyEvent.KEYCODE_DPAD_LEFT, TIME_STEPS)
    repeat(GROUPS) { jumpGroup(KeyEvent.KEYCODE_CHANNEL_DOWN) }
    holdKey(KeyEvent.KEYCODE_DPAD_UP, GUIDE_STEPS)
}

/** In the grid, the sheet of the programme the remote is on, which a long OK opens: read down, its buttons tried, then closed. */
internal fun MacrobenchmarkScope.openTheSheet() {
    holdOk()
    Thread.sleep(PAUSE_MS)
    repeat(3) { pressThenWait { device.pressDPadDown() } }
    pressThenWait { device.pressDPadRight() }
    pressThenWait { device.pressDPadLeft() }
    pressThenWait { device.pressBack() }
}

/**
 * From the list, the groups unfolded over the channels and walked, then the rail, and its Films entry opened (empty, from a list of
 * channels): what a viewer meets between the screens. Left is the groups, Left again the rail; Down is Films; Left and Up go back to TV.
 */
internal fun MacrobenchmarkScope.openTheGroupsTheRailAndTheFilms() {
    pressThenWait { device.pressDPadLeft() }
    repeat(3) { pressThenWait { device.pressDPadDown() } }
    pressThenWait { device.pressDPadUp() }
    pressThenWait { device.pressDPadLeft() }
    pressThenWait { device.pressDPadDown() }
    pressThenWait { device.pressDPadCenter() }
    Thread.sleep(SETTLE_MS)
    pressThenWait { device.pressDPadLeft() }
    pressThenWait { device.pressDPadUp() }
    pressThenWait { device.pressDPadCenter() }
}

private fun pressThenWait(press: () -> Unit) {
    press()
    Thread.sleep(PAUSE_MS)
}

/** OK held as a remote does: pressed, repeated once the press is long, then released (`input --longpress` would send the three at once). */
private fun holdOk() {
    val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
    val down = SystemClock.uptimeMillis()
    fun send(action: Int, repeat: Int, flags: Int = 0) = check(
        automation.injectInputEvent(KeyEvent(down, SystemClock.uptimeMillis(), action, KeyEvent.KEYCODE_DPAD_CENTER, repeat, 0, -1, 0, flags, InputDevice.SOURCE_DPAD), true),
    ) { "OK not sent" }
    send(KeyEvent.ACTION_DOWN, 0)
    Thread.sleep(HOLD_MS)
    send(KeyEvent.ACTION_DOWN, 1, KeyEvent.FLAG_LONG_PRESS)
    send(KeyEvent.ACTION_UP, 0)
}

private fun MacrobenchmarkScope.jumpGroup(key: Int) {
    device.pressKeyCode(key)
    Thread.sleep(GROUP_MS)
}

private const val LIST_STEPS = 60
private const val GUIDE_STEPS = 80

/** Held longer than the guide waits to jump a day, which is then crossed more than once. */
private const val TIME_STEPS = 80
private const val GROUPS = 2
private const val GROUP_MS = 400L
private const val PAUSE_MS = 1_500L

/** Beyond the 500 ms of a long press. */
private const val HOLD_MS = 700L
private const val SETTLE_MS = 5_000L
private const val PLAY_MS = 5_000L
private const val LIST_MS = 180_000L
private const val GUIDE_MS = 600_000L
private const val SCREEN_MS = 30_000L
