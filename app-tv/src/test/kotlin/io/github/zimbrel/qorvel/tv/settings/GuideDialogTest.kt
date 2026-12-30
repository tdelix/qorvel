package io.github.zimbrel.qorvel.tv.settings

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.db.GuideOffer
import io.github.zimbrel.qorvel.core.overlay.GuideChannel
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Where the remote is while the guides are read, which takes a while where they are large. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class GuideDialogTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val offers = CompletableDeferred<List<GuideOffer>>()
    private var cancelled = 0
    private val chosen = mutableListOf<GuideChannel?>()

    private fun setContent() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            QorvelTheme { GuideDialog("Beta", { offers.await() }, isChosen = false, onChoose = { chosen += it }, onCancel = { cancelled++ }) }
        }
    }

    private fun show() {
        setContent()
        compose.waitForIdle()
    }

    private fun press(key: Key) {
        compose.onNode(isFocused()).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun read() {
        offers.complete(listOf(GuideOffer(GuideChannel("guide", "beta.example"), listOf("Beta"), host = null)))
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("beta.example", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
    }

    private fun assertOn(text: String) = compose.onNode(isFocused()).assert(hasText(text) or hasAnyDescendant(hasText(text)))

    @Test
    fun cancelHasTheRemoteUntilTheGuidesAreReadThenTheFirstOneDoes() {
        show()
        assertOn("Annuler")
        read()
        assertOn("Beta")
    }

    /** Read at once, they may be there before the window is. */
    @Test
    fun theFirstGuideHasTheRemoteWhenTheyAreReadBeforeTheWindowIsThere() {
        offers.complete(listOf(GuideOffer(GuideChannel("guide", "beta.example"), listOf("Beta"), host = null)))
        compose.mainClock.autoAdvance = false
        setContent()
        // Without the main looper, which attaches the window; what is read comes from another thread.
        repeat(20) {
            Thread.sleep(20)
            compose.mainClock.advanceTimeByFrame()
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertOn("Beta")
    }

    @Test
    fun okGivesUpWhileTheGuidesAreRead() {
        show()
        press(Key.DirectionCenter)
        assertEquals(1, cancelled)
    }

    /** The press that ends the text is not one on the guide it leads to. */
    @Test
    fun enterAfterTheTextLeadsToTheFirstGuideAndChoosesNone() {
        show()
        press(Key.DirectionUp)
        read()
        compose.onNode(hasSetTextAction()).performTextInput("bet")
        compose.waitForIdle()
        press(Key.Enter)
        assertOn("Beta")
        assertEquals(emptyList<GuideChannel?>(), chosen)
        press(Key.Enter)
        assertEquals(listOf<GuideChannel?>(GuideChannel("guide", "beta.example")), chosen)
    }

    /** The guides come while OK is down on what gives up: letting it go gives up. */
    @Test
    fun theRemoteStaysWhereOkIsDown() {
        show()
        compose.onNode(isFocused()).performKeyInput { keyDown(Key.DirectionCenter) }
        read()
        compose.onNode(isFocused()).performKeyInput { keyUp(Key.DirectionCenter) }
        compose.waitForIdle()
        assertEquals(1, cancelled)
        assertEquals(emptyList<GuideChannel?>(), chosen)
    }

    /** What is typed meanwhile filters what comes: the remote stays on it. */
    @Test
    fun theRemoteStaysOnTheTextItWentTo() {
        show()
        press(Key.DirectionUp)
        compose.onNode(isFocused()).assert(hasSetTextAction())
        read()
        compose.onNode(isFocused()).assert(hasSetTextAction())
    }
}
