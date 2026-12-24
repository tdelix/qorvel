package io.github.zimbrel.qorvel.tv.remote

import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.compose.setContent
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.zimbrel.qorvel.tv.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

/**
 * In a package that comes after `tv.device`, on purpose: the preparation of the app is one for the process, and the first test to open
 * `MainActivity` uses it up. The test of the bench opens it to see the bench run at launch, and must be that one.
 *
 * The Menu key on a screen that does not use it must not open the empty options panel of the system: it would take the focus from the
 * window of the activity, and the next key would go to it and do nothing.
 */
@RunWith(AndroidJUnit4::class)
class MenuKeyInstrumentedTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun theKeyAfterMenuActsAndTheWindowOfTheActivityKeepsTheFocus() {
        val arrows = AtomicInteger()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    val focus = remember { FocusRequester() }
                    LaunchedEffect(Unit) { focus.requestFocus() }
                    Box(
                        Modifier.fillMaxSize().focusRequester(focus).focusable().onKeyEvent {
                            if (it.key == Key.DirectionRight && it.type == KeyEventType.KeyDown) arrows.incrementAndGet()
                            false
                        },
                    )
                }
            }
            awaitFocused(scenario)
            // On API 24 the panel opens at the second press, not the first: both are made, each given the time to open it.
            repeat(2) {
                press(KeyEvent.KEYCODE_MENU)
                SystemClock.sleep(SETTLE_MS)
            }
            press(KeyEvent.KEYCODE_DPAD_RIGHT)
            SystemClock.sleep(SETTLE_MS)
            var hasFocus = false
            scenario.onActivity { hasFocus = it.window.decorView.hasWindowFocus() }
            assertTrue("the window of the activity lost the focus", hasFocus)
            assertEquals("arrows that reached the screen after Menu", 1, arrows.get())
        }
    }

    private fun press(code: Int) {
        instrumentation.sendKeySync(KeyEvent(KeyEvent.ACTION_DOWN, code))
        instrumentation.sendKeySync(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    private fun awaitFocused(scenario: ActivityScenario<MainActivity>) {
        val until = SystemClock.elapsedRealtime() + TIMEOUT_MS
        while (true) {
            var focused = false
            scenario.onActivity { focused = it.window.decorView.hasWindowFocus() }
            if (focused) break
            if (SystemClock.elapsedRealtime() > until) throw AssertionError("the activity never had the focus")
            SystemClock.sleep(POLL_MS)
        }
        // The first composition and its focus request.
        SystemClock.sleep(SETTLE_MS)
    }

    private companion object {
        const val SETTLE_MS = 700L
        const val POLL_MS = 100L
        const val TIMEOUT_MS = 20_000L
    }
}
