package io.github.zimbrel.qorvel.tv.device

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.device.LevelProposal
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The proposal names both levels, starts on the refusal, and only a press on the other button changes the level. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class LevelProposalDialogTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val answers = mutableListOf<String>()

    private fun show() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            QorvelTheme {
                LevelProposalDialog(LevelProposal(RenderLevel.RICH, RenderLevel.STANDARD), onAccept = { answers += "accept" }, onRefuse = { answers += "refuse" })
            }
        }
    }

    @Test
    fun itNamesTheLevelInUseAndTheLevelProposedAndTheRemoteStartsOnTheRefusal() {
        show()

        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Not now")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText("(level Rich)", substring = true)).assertExists()
        compose.onNode(hasText("The Standard level", substring = true)).assertExists()
        compose.onNodeWithText("Not now").assertIsFocused()
        assertEquals(emptyList<String>(), answers)
        val asked = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle)).fetchSemanticsNodes().map { it.config[SemanticsProperties.PaneTitle] }
        assertTrue("read as it comes, with what it proposes: $asked", asked.any { "(level Rich)" in it })
    }

    @Test
    fun theTwoButtonsAnswerOnceEach() {
        show()
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Not now")).fetchSemanticsNodes().isNotEmpty() }

        // The remote starts on the refusal: Right reaches the other answer.
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithText("Switch to Standard").assertIsFocused()
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionLeft) }
        compose.onNodeWithText("Not now").assertIsFocused()
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionCenter) }

        assertEquals(listOf("accept", "refuse"), answers)
    }
}
