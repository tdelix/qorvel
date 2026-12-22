package io.github.zimbrel.qorvel.tv.vault

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.activity.compose.setContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlin.math.abs
import org.robolectric.Robolectric

/** The keys of the remote on a screen of the vault, and nothing else. */
@OptIn(ExperimentalTestApi::class)
internal class RemoteRobot(private val compose: ComposeTestRule) {
    val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()

    fun open(content: @Composable () -> Unit) {
        controller.get().setContent { InterfaceLanguage("fr") { QorvelTheme(content = content) } }
        compose.waitForIdle()
    }

    fun press(key: Key, times: Int = 1) = repeat(times) {
        compose.onNode(isFocused()).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    fun ok(times: Int = 1) = press(Key.DirectionCenter, times)

    fun back() {
        compose.runOnUiThread { controller.get().onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    fun shows(text: String) = compose.onNodeWithText(text, substring = true).performScrollTo().assertIsDisplayed()

    fun showsNot(text: String) = compose.onNodeWithText(text, substring = true).assertDoesNotExist()

    fun focusIsOn(text: String) = compose.onNode(isFocused()).assert(hasText(text, substring = true))

    private fun isOn(word: String) = compose.onAllNodes(isFocused() and hasText(word)).fetchSemanticsNodes().isNotEmpty()

    /** On the letters, nine in a row, from A where the remote is for each word; once a single word is left, the remote is on it. */
    fun word(word: String) {
        var at = 0
        for (letter in word) {
            val to = letter - 'a'
            press(if (to % 9 > at % 9) Key.DirectionRight else Key.DirectionLeft, abs(to % 9 - at % 9))
            press(if (to / 9 > at / 9) Key.DirectionDown else Key.DirectionUp, abs(to / 9 - at / 9))
            ok()
            at = to
            if (isOn(word)) break
        }
        // The start of others is the first of them, under the letters.
        if (!isOn(word)) press(Key.DirectionDown, 3 - at / 9)
        repeat(SUGGESTED) { if (!isOn(word)) press(Key.DirectionLeft) }
        focusIsOn(word)
        ok()
    }

    private companion object {
        const val SUGGESTED = 4
    }
}
