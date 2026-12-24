package io.github.zimbrel.qorvel.tv.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_channel_name
import io.github.zimbrel.qorvel.resources.menu_rename
import io.github.zimbrel.qorvel.resources.settings_copy_ask
import io.github.zimbrel.qorvel.resources.settings_copy_ask_message
import io.github.zimbrel.qorvel.resources.settings_copy_delete
import io.github.zimbrel.qorvel.tv.organize.Answer
import io.github.zimbrel.qorvel.tv.organize.Question
import io.github.zimbrel.qorvel.tv.organize.QuestionDialog
import io.github.zimbrel.qorvel.tv.profiles.AdviceDialog
import io.github.zimbrel.qorvel.tv.profiles.DeleteDialog
import io.github.zimbrel.qorvel.tv.profiles.EditDialog
import io.github.zimbrel.qorvel.tv.profiles.NewPinDialog
import io.github.zimbrel.qorvel.tv.profiles.PIN_FIELD_TAG
import io.github.zimbrel.qorvel.tv.settings.Choice
import io.github.zimbrel.qorvel.tv.settings.ChoiceDialog
import io.github.zimbrel.qorvel.tv.settings.ConfirmDialog
import io.github.zimbrel.qorvel.tv.settings.MessageDialog
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Left in the dialogs: it goes to what is there, and where nothing is, it closes them as Back does. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class CadranDialogTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private var isOpen by mutableStateOf(true)

    /** What the dialogs did, one word for each. */
    private val done = mutableListOf<String>()

    private val cancel = {
        done += "cancel"
        isOpen = false
    }

    private fun does(what: String): () -> Unit = { done += what }

    private fun show(direction: LayoutDirection = LayoutDirection.Ltr, dialog: @Composable () -> Unit) {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) { QorvelTheme { if (isOpen) dialog() } }
        }
        compose.waitForIdle()
    }

    // Any: a Key is a value class, which no vararg takes.
    private fun press(vararg keys: Any, millis: Long = 50) = keys.forEach { key ->
        compose.onAllNodes(isFocused() and hasAnyAncestor(isDialog())).onFirst().performKeyInput { pressKey(key as Key, millis) }
        compose.waitForIdle()
    }

    private fun assertOn(text: String) =
        compose.onNode(isFocused() and hasAnyAncestor(isDialog()) and (hasText(text) or hasAnyDescendant(hasText(text)))).assertExists()

    private fun assertClosed() = assertEquals(listOf("cancel"), done)

    private fun assertOpen() = assertEquals(emptyList<String>(), done)

    @Composable
    private fun Confirm() = ConfirmDialog(Res.string.settings_copy_ask, Res.string.settings_copy_ask_message, Res.string.settings_copy_delete, cancel, does("confirm"))

    /** What is read of the window as it opens. */
    private fun asked(): String =
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle) and hasAnyAncestor(isDialog())).fetchSemanticsNodes()
            .mapNotNull { it.config.getOrNull(SemanticsProperties.PaneTitle) }.single()

    /** The words of a window are read as it opens: the button that has the remote says its own alone. */
    private fun assertAsks(vararg texts: String) {
        val said = asked()
        texts.forEach { text ->
            assertTrue(said, text in said)
            compose.onNode(hasText(text)).assertExists("read as it shows")
        }
    }

    @Test
    fun aQuestionIsReadAloudWithWhatItEntails() {
        show { Confirm() }
        val texts = compose.onAllNodes(hasAnyAncestor(isDialog()) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes()
            .flatMap { it.config[SemanticsProperties.Text] }.map { it.text }
        assertAsks(texts[0], texts[1])
    }

    @Test
    fun aMessageIsReadAloud() {
        show { MessageDialog("Titre", "Message", cancel) }
        assertAsks("Titre", "Message")
        assertEquals("a rest between the two", "Titre. Message", asked())
    }

    @Test
    fun theDeletionOfAProfileIsReadAloudWithItsName() {
        show { DeleteDialog(LEA, does("delete"), cancel) }
        assertAsks("Supprimer « Léa » ?")
        assertTrue(asked(), asked().startsWith("Supprimer « Léa » ? "))
    }

    @Test
    fun theTitlesOfAChoiceOfAFieldAndOfAPinAreReadAloud() {
        var asked by mutableStateOf(0)
        show {
            when (asked) {
                0 -> ChoiceDialog("Marge", listOf(Choice(1, "1 %"), Choice(2, "2 %")), 2, onChoose = {}, cancel)
                1 -> QuestionDialog(Question(Res.string.menu_rename, "Alpha", Res.string.ask_channel_name, "", Answer.NAME), onSave = {}, cancel)
                else -> NewPinDialog("Code", onSave = {}, cancel)
            }
        }
        listOf("Marge", "Alpha", "Code").forEachIndexed { index, title ->
            asked = index
            compose.waitForIdle()
            assertAsks(title)
        }
    }

    @Test
    fun leftGivesUpAQuestionFromAnyOfItsButtonsInAColumn() {
        show { Confirm() }
        press(Key.DirectionDown)
        assertOn("Effacer")
        press(Key.DirectionLeft)
        assertClosed()
    }

    @Test
    fun leftClosesAMessage() {
        show { MessageDialog("Titre", "Message", cancel) }
        press(Key.DirectionLeft)
        assertClosed()
    }

    @Test
    fun leftClosesTheActionsOfAProfile() {
        show { EditDialog(LEA, does("rename"), does("pin"), null, null, does("delete"), cancel) }
        press(Key.DirectionDown, Key.DirectionLeft)
        assertClosed()
    }

    /** In a row, it goes from a button to the one before, and closes from the first one alone. */
    @Test
    fun leftGoesAlongButtonsInARowThenCloses() {
        show { DeleteDialog(LEA, does("delete"), cancel) }
        press(Key.DirectionRight)
        assertOn("Supprimer")
        press(Key.DirectionLeft)
        assertOpen()
        assertOn("Annuler")
        press(Key.DirectionLeft)
        assertClosed()
    }

    @Test
    fun leftOnTheAdviceOfAPinDoesNotMakeOne() {
        show { AdviceDialog(LEA, does("make"), cancel) }
        press(Key.DirectionLeft)
        assertClosed()
    }

    /** Held, it stops at the first button: the window under it is not to have the rest of the press either. */
    @Test
    fun leftHeldGoesToTheFirstButtonAndNoFurther() {
        show { DeleteDialog(LEA, does("delete"), cancel) }
        press(Key.DirectionRight)
        press(Key.DirectionLeft, millis = 1_500)
        assertOpen()
        assertOn("Annuler")
    }

    @Test
    fun rightToLeftItIsRightThatGoesBack() {
        show(LayoutDirection.Rtl) { DeleteDialog(LEA, does("delete"), cancel) }
        press(Key.DirectionLeft)
        assertOn("Supprimer")
        press(Key.DirectionLeft)
        assertOpen()
        press(Key.DirectionRight)
        assertOpen()
        assertOn("Annuler")
        press(Key.DirectionRight)
        assertClosed()
    }

    /** What sets a value is left by Back, or by the choice of one. */
    @Test
    fun leftDoesNothingInAChoiceOfAValue() {
        show { ChoiceDialog("Marge", listOf(Choice(1, "1 %"), Choice(2, "2 %")), 2, onChoose = { done += "choose" }, cancel) }
        press(Key.DirectionLeft)
        assertOpen()
        assertOn("2 %")
    }

    /** In a field, it goes from one character to the one before; what is typed is not kept once the question is closed. */
    @Test
    fun leftGoesThroughWhatIsTypedThenClosesAndSavesNothing() {
        show { QuestionDialog(Question(Res.string.menu_rename, null, Res.string.ask_channel_name, "", Answer.NAME), onSave = { done += "save" }, cancel) }
        compose.onNode(hasSetTextAction()).performTextInput("ab")
        press(Key.DirectionLeft, Key.DirectionLeft)
        assertOpen()
        press(Key.DirectionLeft)
        assertClosed()
    }

    @Test
    fun leftFromTheButtonsUnderAFieldGivesUpToo() {
        show { QuestionDialog(Question(Res.string.menu_rename, null, Res.string.ask_channel_name, "Alpha", Answer.NAME), onSave = { done += "save" }, cancel) }
        press(Key.DirectionDown)
        assertOn("Enregistrer")
        press(Key.DirectionLeft)
        assertClosed()
    }

    @Test
    fun aPinIsForgottenOnceClosedByLeft() {
        show { NewPinDialog("Code", onSave = { done += "save" }, cancel) }
        compose.onAllNodes(hasTestTag(PIN_FIELD_TAG)).onFirst().performTextInput("12")
        // The dots stand for the whole of it: Left goes past them all at once.
        press(Key.DirectionLeft)
        assertOpen()
        press(Key.DirectionLeft)
        assertClosed()
        isOpen = true
        compose.waitForIdle()
        compose.onNode(hasTestTag(PIN_FIELD_TAG) and hasText("••")).assertDoesNotExist()
    }

    private companion object {
        val LEA = ViewerProfile("lea", "Léa", uiLanguage = null)
    }
}
