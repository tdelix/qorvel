package io.github.zimbrel.qorvel.mobile

import android.view.KeyEvent
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * The Menu key of an old phone or of a keyboard: the app has no menu of the system. An empty one is a window that nobody sees, which takes the
 * next touch and is all that a screen reader finds. Android 7 looks for something to show in it at the first press only: the next one opens it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 37], qualifiers = "w360dp-h740dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class MenuKeyTest : OpenedAppTest() {
    @Test
    fun itOpensNoWindowOverTheApp() {
        watch()
        val before = windows()
        (1..3).forEach { press ->
            listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP).forEach { activity.window.decorView.dispatchKeyEvent(KeyEvent(it, KeyEvent.KEYCODE_MENU)) }
            ShadowLooper.idleMainLooper()
            assertEquals("press $press", before, windows())
        }
    }

    /** Every window of the process, the panels of the system included; the SDK tells of them from Android 10 only. */
    private fun windows(): List<View> {
        val global = Class.forName("android.view.WindowManagerGlobal")
        val views = global.getDeclaredField("mViews").apply { isAccessible = true }
        return (views.get(global.getMethod("getInstance").invoke(null)) as List<*>).filterIsInstance<View>()
    }
}
