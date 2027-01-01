package io.github.zimbrel.qorvel.tv.ui

import android.view.KeyEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The on-screen keyboard closed by a key of its own, or by the Back that the system keeps since Android 16: the app is told of neither. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class RemoteTextFieldTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val state = TextFieldState()
    private val activity = Robolectric.buildActivity(ComponentActivity::class.java)
    private var isShown = false
    private var looks = 0
    private var asked = 0
    private var sent = 0

    private val keyboard = object : SoftwareKeyboardController {
        override fun show() {
            asked++
        }

        override fun hide() = Unit
    }

    @Before
    fun show() {
        activity.setup().get().setContent {
            CompositionLocalProvider(LocalShowsKeyboard provides { _: View -> isShown.also { looks++ } }, LocalSoftwareKeyboardController provides keyboard) {
                QorvelTheme { RemoteTextField(state, "Nom", onUp = { true }, onDown = { true }, onAction = { sent++ }, KeyboardOptions.Default) }
            }
        }
        compose.waitForIdle()
        compose.onNode(hasSetTextAction()).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
    }

    /** As the window sends it: on its way to the on-screen keyboard first, which the keys of a test do not go by. */
    private fun press(key: Key) {
        val node = compose.onNode(isFocused())
        val view = (node.fetchSemanticsNode().root as ViewRootForTest).view
        compose.runOnIdle { view.dispatchKeyEventPreIme(KeyEvent(KeyEvent.ACTION_DOWN, key.nativeKeyCode)) }
        node.performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    /** Opened by OK, used for [text], with keys that go through the app or not, then closed. */
    private fun typeThenClose(text: String, hasKeys: Boolean) {
        press(Key.DirectionCenter)
        isShown = true
        if (hasKeys) press(Key.DirectionRight) else pass()
        compose.runOnIdle { state.setTextAndPlaceCursorAtEnd(text) }
        isShown = false
    }

    private fun pass() {
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }

    /** Found closed by the very key that is to open it: nothing is drawn between the two. */
    @Test
    fun theFirstPressOpensAgainAKeyboardFoundClosed() {
        for (key in listOf(Key.DirectionCenter, Key.Enter)) {
            typeThenClose("half", hasKeys = true)
            val before = asked
            press(key)
            assertTrue("$key", asked > before)
            assertEquals("$key: half typed", 0, sent)
        }
    }

    /** As the PIN found wrong once the keyboard is closed: emptied by the app, nothing was typed since. */
    @Test
    fun enterOpensTheKeyboardOnAFieldThatWasEmptied() {
        for (key in listOf(Key.Enter, Key.NumPadEnter)) {
            typeThenClose("4711", hasKeys = true)
            pass()
            compose.runOnIdle { state.clearText() }
            val before = asked
            press(key)
            assertEquals("$key: nothing to send", 0, sent)
            assertTrue("$key", asked > before)
        }
    }

    @Test
    fun enterSendsNothingAfterAKeyboardThatNoKeyWentThrough() {
        typeThenClose("half", hasKeys = false)
        pass()
        press(Key.Enter)
        assertEquals("half typed", 0, sent)
        isShown = true
        pass()
        press(Key.Enter)
        assertEquals("it is open again: it is its action", 1, sent)
    }

    /** One that does not say it shows is never seen to close: it is not looked for behind another app. */
    @Test
    fun theKeyboardIsLookedForInFrontAlone() {
        press(Key.DirectionCenter)
        val opened = looks
        pass()
        assertTrue("in front", looks > opened)
        compose.runOnIdle { activity.pause().stop() }
        pass()
        val left = looks
        pass()
        assertEquals("behind", left, looks)
        compose.runOnIdle { activity.restart().resume() }
        pass()
        assertTrue("back in front", looks > left)
    }

    /** What takes the focus next would be pressed by the release. */
    @Test
    fun enterActsAsItIsLetGo() {
        press(Key.Enter)
        compose.onNode(isFocused()).performKeyInput { keyDown(Key.Enter) }
        compose.waitForIdle()
        assertEquals(0, sent)
        compose.onNode(isFocused()).performKeyInput { keyUp(Key.Enter) }
        compose.waitForIdle()
        assertEquals(1, sent)
    }
}
