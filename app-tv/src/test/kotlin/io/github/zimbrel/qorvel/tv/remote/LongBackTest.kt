package io.github.zimbrel.qorvel.tv.remote

import android.view.KeyEvent
import android.view.Window
import androidx.activity.OnBackPressedCallback
import androidx.activity.OnBackPressedDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.lang.reflect.Proxy

/** A long Back on the window of the app, whichever screen has the remote: the threshold, what the screen still sees, Android 16's call. */
@RunWith(RobolectricTestRunner::class)
class LongBackTest {

    /** What the window gives on to the screen, in order: the action, whether cancelled, the repeat. */
    private val given = mutableListOf<String>()
    private var asked = 0
    private var isEnabled = true

    private val screen = Proxy.newProxyInstance(Window.Callback::class.java.classLoader, arrayOf(Window.Callback::class.java)) { _, method, args ->
        if (method.name == "dispatchKeyEvent") {
            val event = args[0] as KeyEvent
            given += "${if (event.action == KeyEvent.ACTION_DOWN) "down" else "up"}${if (event.isCanceled) " cancelled" else ""} ${event.repeatCount}"
            false
        } else {
            null
        }
    } as Window.Callback

    /** What the screen does of Back once the system calls back, from Android 16. */
    private val dispatcher = OnBackPressedDispatcher()
    private var backs = 0

    private val window = LongBackCallback(screen, 500, dispatcher, { isEnabled }) { asked++ }

    init {
        dispatcher.addCallback(object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                backs++
            }
        })
    }

    private fun down(downTime: Long, eventTime: Long = downTime, repeat: Int = 0) =
        window.dispatchKeyEvent(KeyEvent(downTime, eventTime, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, repeat))

    private fun up(downTime: Long, eventTime: Long) = window.dispatchKeyEvent(KeyEvent(downTime, eventTime, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0))

    @Test
    fun aShortBackReachesTheScreenAsItIs() {
        assertFalse(down(0))
        assertFalse(up(0, 100))
        assertEquals(listOf("down 0", "up 0"), given)
        assertEquals(0, asked)
    }

    /** At the threshold, before it is let go; what had the press sees it end without a gesture. */
    @Test
    fun aBackHeldAsksOnceAtTheThresholdAndItsReleaseIsNoBack() {
        down(0)
        down(0, 450, repeat = 1)
        assertEquals(0, asked)
        assertTrue(down(0, 500, repeat = 2))
        assertEquals(1, asked)
        assertTrue(down(0, 550, repeat = 3))
        up(0, 900)
        assertEquals(1, asked)
        assertEquals(listOf("down 0", "down 1", "up cancelled 0"), given)
    }

    /** From Android 16 the system calls back as the key is let go, before the window sees the release: that call is no Back for the screen. */
    @Test
    fun theCallOfTheSystemForTheReleaseOfABackHeldReachesNoScreen() {
        down(0)
        down(0, 500, repeat = 1)
        dispatcher.onBackPressed()
        assertEquals(0, backs)
        up(0, 900)
        assertEquals(listOf("down 0", "up 0"), given.map { it.replace(" cancelled", "") })
        // The next Back is the screen's.
        down(1_000)
        dispatcher.onBackPressed()
        assertEquals(1, backs)
    }

    /** The release is lost, as when another window took the focus: the next press is a new one. */
    @Test
    fun aPressWhoseReleaseIsLostDoesNotTakeTheNextOne() {
        down(0)
        down(0, 500, repeat = 1)
        down(2_000)
        dispatcher.onBackPressed()
        assertEquals(1, backs)
        assertFalse(up(2_000, 2_100))
        assertEquals(1, asked)
    }

    /** Held on a dialog that closed at the threshold, Back goes on repeating on the window under it: nothing more is asked there. */
    @Test
    fun aBackHeldSinceAnotherWindowAsksNothingHere() {
        assertTrue(down(0, 550, repeat = 3))
        assertTrue(down(0, 600, repeat = 4))
        up(0, 900)
        assertEquals(0, asked)
        assertEquals("a release no screen takes for a Back", listOf("up cancelled 0"), given)
        // The next one is this window's.
        down(1_000)
        down(1_000, 1_500, repeat = 1)
        assertEquals(1, asked)
    }

    /** From Android 16, the system calls back on the window that has the remote as the key is let go: the one under the dialog by then. */
    @Test
    fun theReleaseOfABackTakenOnAnotherWindowIsNoBackHere() {
        window.take(0)
        dispatcher.onBackPressed()
        assertEquals(0, backs)
        up(0, 900)
        dispatcher.onBackPressed()
        assertEquals(1, backs)
        assertEquals(0, asked)
    }

    @Test
    fun whileItIsNotEnabledBackStaysTheScreens() {
        isEnabled = false
        down(0)
        assertFalse(down(0, 600, repeat = 1))
        up(0, 700)
        assertEquals(0, asked)
        assertEquals(listOf("down 0", "down 1", "up 0"), given)
    }

    @Test
    fun otherKeysAreLeftAlone() {
        window.dispatchKeyEvent(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 0))
        window.dispatchKeyEvent(KeyEvent(0, 600, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 1))
        assertEquals(0, asked)
        assertEquals(listOf("down 0", "down 1"), given)
    }
}
