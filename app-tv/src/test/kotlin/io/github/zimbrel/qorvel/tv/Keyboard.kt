package io.github.zimbrel.qorvel.tv

import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onLast

/** Back while the on-screen keyboard is open: the window sees it on its way to the keyboard, which closes and keeps it. */
internal fun ComposeTestRule.closeKeyboard() {
    // In a dialog, the field of its window: that of the window under it may keep the focus there.
    val root: RootForTest? = onAllNodes(isFocused()).onLast().fetchSemanticsNode().root
    runOnIdle {
        val now = SystemClock.uptimeMillis()
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            (root as ViewRootForTest).view.dispatchKeyEventPreIme(KeyEvent(now, now, action, KeyEvent.KEYCODE_BACK, 0))
        }
    }
    waitForIdle()
}
