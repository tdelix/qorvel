package io.github.zimbrel.qorvel.benchmark

import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.TraceSectionMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.regex.Pattern

/**
 * The list made again after a gesture, on a list of 10 000 channels, from the menu of a channel until the list shows it: one
 * added to the favourites or taken out of them, and one hidden at the top of its country, before all the others. Timed by the sections
 * the app marks in the system trace: the whole of it, the channels arranged, the list written, the list read with the names that would
 * read the same told apart, and the lists of the screens. A list written anew is timed by the instrumented tests: no gesture on one
 * channel asks for it. Budgets: benchmark/budgets.tsv.
 */
@OptIn(ExperimentalMetricApi::class)
@RunWith(AndroidJUnit4::class)
class EffectiveListBenchmark {

    @get:Rule
    val benchmark = MacrobenchmarkRule()

    private val source = LocalSource()

    @After
    fun stopServing() = source.close()

    @Test
    fun listMadeAgainAfterAGesture() = measure { toggleFavourite() }

    @Test
    fun listMadeAgainAfterAHiddenChannel() = measure { hideChannel() }

    private fun measure(gesture: MacrobenchmarkScope.() -> Unit) {
        var imported = false
        benchmark.measureRepeated(
            packageName = PACKAGE,
            metrics = SECTIONS.map { TraceSectionMetric(it, TraceSectionMetric.Mode.Sum) },
            iterations = ITERATIONS,
            setupBlock = {
                if (!imported) {
                    importList(source.longListAddress, By.textStartsWith(LocalSource.LONG_LIST_NAME))
                    // The channels are classified, and the list made again, before the first measure.
                    awaitSettled(SETTLE_FLOOR_MS, SETTLE_MS)
                    imported = true
                }
            },
            measureBlock = gesture,
        )
    }

    private fun MacrobenchmarkScope.openMenu() {
        holdOk()
        device.awaitScreen("the menu of a channel", MENU_MS) { hasObject(By.text(ADD)) || hasObject(By.text(REMOVE)) }
    }

    /** Adds the channel the list is on to the favourites, or takes it out, by the first entry of its menu: one or the other. */
    private fun MacrobenchmarkScope.toggleFavourite() {
        openMenu()
        val adds = device.hasObject(By.text(ADD))
        device.pressDPadCenter()
        // The groups only show while the remote is among them: Left opens them over the channels, Right comes back to the same one.
        device.pressDPadLeft()
        device.awaitScreen("the groups", LIST_MS) { hasObject(By.textStartsWith(GROUPS_HELP)) }
        device.awaitScreen(if (adds) "the favourites" else "no favourites", LIST_MS) { hasObject(By.text(FAVOURITES)) == adds }
        device.pressDPadRight()
        device.awaitScreen("the channels", LIST_MS) { !hasObject(By.textStartsWith(GROUPS_HELP)) }
    }

    /**
     * OK held as a remote does: pressed, repeated once the press is long, then released. The `--longpress` of `input` sends the
     * three at once, which the app takes for a short press.
     */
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

    /** Hides the channel the list is on, the first of its group, by the line of its menu that holds what may be hidden, until the list no longer shows it. */
    private fun MacrobenchmarkScope.hideChannel() {
        openMenu()
        chooseBelow(Pattern.compile("$ADD|$REMOVE"), Pattern.compile(Pattern.quote(HIDINGS)))
        device.awaitScreen("what may be hidden", MENU_MS) { hasObject(By.text(HIDE)) }
        val name = checkNotNull(device.findObject(By.text(HIDE))) { "No entry hides the channel" }.text.removePrefix("Hide ")
        chooseBelow(Pattern.compile("Hide .+"), HIDE)
        device.awaitScreen("the list without $name", LIST_MS) { !hasObject(By.text(name)) }
    }

    /** OK on the entry [chosen] of a menu that opened on its first one, one of [first]: those above it are the keys down to it. */
    private fun MacrobenchmarkScope.chooseBelow(first: Pattern, chosen: Pattern) {
        val start = checkNotNull(device.findObjects(By.text(first)).minByOrNull { it.visibleBounds.top }) { "No entry $first" }.visibleBounds
        val top = checkNotNull(device.findObject(By.text(chosen))) { "No entry $chosen" }.visibleBounds.top
        val steps = device.findObjects(By.text(Pattern.compile(".+"))).count { it.visibleBounds.left == start.left && it.visibleBounds.top in start.top until top }
        repeat(steps) {
            device.pressDPadDown()
            Thread.sleep(KEY_MS)
        }
        device.pressDPadCenter()
    }

    private companion object {
        val SECTIONS = listOf(
            "EffectiveList.compute", "EffectiveList.arrange", "EffectiveList.write", "EffectiveList.read", "ChannelLists.of", "ChannelLists.withRecent",
        )
        const val ITERATIONS = 10
        const val ADD = "Add to favourites"
        const val REMOVE = "Remove from favourites"
        const val FAVOURITES = "Favourites"

        /** Under the groups while they show. */
        const val GROUPS_HELP = "Right: channels"

        /** The line of the menu that opens what may be hidden. */
        const val HIDINGS = "Hide…"

        /** That of a channel, not of its group, its country nor its theme. */
        val HIDE: Pattern = Pattern.compile("Hide (?!the ).+")
        const val KEY_MS = 300L

        // Ten thousand channels classified on the emulator, then the lists they ask for: waited for until the app is quiet, at the longest
        // as long as it was waited for without looking.
        const val SETTLE_FLOOR_MS = 15_000L
        const val SETTLE_MS = 60_000L
        /** Beyond the 500 ms of a long press. */
        const val HOLD_MS = 700L
        const val MENU_MS = 10_000L
        const val LIST_MS = 30_000L
    }
}
