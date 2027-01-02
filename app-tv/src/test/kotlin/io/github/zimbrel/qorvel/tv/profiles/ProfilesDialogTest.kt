package io.github.zimbrel.qorvel.tv.profiles

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.tv.closeKeyboard
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import io.github.zimbrel.qorvel.tv.ui.DIALOG_MORE_ABOVE_TAG
import io.github.zimbrel.qorvel.tv.ui.DIALOG_MORE_BELOW_TAG
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import kotlin.time.Duration

/** What is still being looked at when the app is left opens nothing once it is back. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class ProfilesDialogTest {

    @get:Rule(order = 0)
    val app = SourceTestApp()

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val activity: ActivityController<ComponentActivity> = Robolectric.buildActivity(ComponentActivity::class.java)
    private val tried = CompletableDeferred<PinAttempt?>()
    private val created = CompletableDeferred<PinPass?>()
    private var shown = 0
    private var closed = 0

    /** A real one: nothing but a PIN makes it. */
    private val pass by lazy {
        val graph = app.start()
        runBlocking {
            graph.database.await()
            graph.createPin(graph.profile.filterNotNull().first().id, Pin.of("4711")!!).await()!!
        }
    }

    @After
    fun close() {
        activity.pause().stop().destroy()
    }

    private fun show(hasPin: Boolean) {
        // The profile that the PIN is of: that of another one shows nothing.
        open(ViewerProfile(pass.profileId, "Léa", uiLanguage = null, hasPin = hasPin))
        compose.onNode(hasText("Afficher les chaînes adultes")).performSemanticsAction(SemanticsActions.OnClick)
    }

    /** On the first of [profiles]. */
    private fun open(vararg profiles: ViewerProfile) = open(profiles.first(), flowOf(profiles.toList()))

    private fun open(current: ViewerProfile, profiles: Flow<List<ViewerProfile>>, deletion: Deferred<Boolean> = CompletableDeferred(true)) {
        val source = ProfilesSource(
            profiles, create = { _, _, _ -> CompletableDeferred(ProfileCreation.MADE) }, rename = { _, _, _ -> CompletableDeferred(true) },
            delete = { _, _ -> deletion }, pin = { PinSource({ tried.await() }, { Duration.ZERO }) }, createPin = { _, _ -> created },
            setPin = { _, _, _ -> CompletableDeferred(true) }, clearPin = { _, _ -> CompletableDeferred(true) }, cap = { _, _, _ -> CompletableDeferred(true) },
        )
        activity.setup().get().setContent {
            QorvelTheme { ProfilesDialog(current, source, showsAdults = false, onUse = { _, _ -> }, onDelete = {}, onAdults = { shown++ }, onClose = { closed++ }) }
        }
        compose.waitForIdle()
    }

    private fun isOn(text: String, of: String) = compose.onNode(hasText(text) and isFocused()).assert(hasContentDescription(of, substring = true))

    /** Asks for the one the remote is beside to be deleted, and says so in the window that asks. */
    private fun delete() {
        for (button in listOf("Modifier", "Supprimer", "Supprimer")) {
            compose.onNode(hasText(button) and (if (button == "Modifier") isFocused() else hasAnyAncestor(isDialog()))).performSemanticsAction(SemanticsActions.OnClick)
            compose.waitForIdle()
        }
    }

    /** Who has a PIN decides what is asked: nothing is offered before it is known, else an adult would be told to make its first one without that of the other. */
    @Test
    fun nothingIsOfferedBeforeTheProfilesAreRead() {
        val read = MutableStateFlow<List<ViewerProfile>?>(null)
        open(ANN, read.filterNotNull())
        compose.onNode(hasText("Profils")).assertExists()
        listOf("Ajouter un profil", "Ajouter un profil enfant", "Afficher les chaînes adultes").forEach { compose.onNode(hasText(it)).assertDoesNotExist() }
        read.value = listOf(ANN, KIM)
        compose.waitForIdle()
        compose.onNode(hasText("Ann")).assertIsFocused()
        compose.onNode(hasText("Afficher les chaînes adultes")).performSemanticsAction(SemanticsActions.OnClick)
        compose.onNode(hasText("Code PIN de « Kim »")).assertExists()
    }

    /** A reading that fails gives no profile at all, which the one in use makes impossible otherwise. */
    @Test
    fun aReadingThatFailsOffersNothing() {
        val read = MutableStateFlow(emptyList<ViewerProfile>())
        open(ANN, read)
        listOf("Ajouter un profil", "Ajouter un profil enfant", "Afficher les chaînes adultes").forEach { compose.onNode(hasText(it)).assertDoesNotExist() }
        read.value = listOf(ANN, KIM)
        compose.waitForIdle()
        compose.onNode(hasText("Ann")).assertIsFocused()
        compose.onNode(hasText("Afficher les chaînes adultes")).performSemanticsAction(SemanticsActions.OnClick)
        compose.onNode(hasText("Code PIN de « Kim »")).assertExists()
    }

    /** Nor does it take the remote, or what is known of the PINs. */
    @Test
    fun aReadingThatFailsLeavesTheProfilesThatShow() {
        val read = MutableStateFlow(listOf(ANN, KIM))
        open(ANN, read)
        press(Key.DirectionDown, 1)
        compose.onNode(hasText("Kim")).assertIsFocused()
        read.value = emptyList()
        compose.waitForIdle()
        compose.onNode(hasText("Ann")).assertExists()
        compose.onNode(hasText("Kim")).assertIsFocused()
        compose.onNode(hasText("Afficher les chaînes adultes")).performSemanticsAction(SemanticsActions.OnClick)
        compose.onNode(hasText("Code PIN de « Kim »")).assertExists()
    }

    /** What follows a deletion may be long to end: the remote went elsewhere meanwhile, and OK is meant for what it is on. */
    @Test
    fun theEndOfADeletionLeavesTheRemoteWhereItWent() {
        val profiles = MutableStateFlow(listOf(ANN, LEA))
        val deletion = CompletableDeferred<Boolean>()
        open(ANN, profiles, deletion)
        press(Key.DirectionDown, 1)
        press(Key.DirectionRight, 1)
        isOn("Modifier", of = "Léa")
        delete()
        profiles.value = listOf(ANN)
        compose.waitForIdle()
        compose.onNode(hasText("Ann")).assertIsFocused()
        press(Key.DirectionRight, 1)
        isOn("Modifier", of = "Ann")
        deletion.complete(true)
        compose.waitForIdle()
        isOn("Modifier", of = "Ann")
        press(Key.DirectionCenter, 1)
        compose.onNode(hasText("Renommer")).assertExists()
        assertEquals("not that of the profile in use, which closes", 0, closed)
    }

    /** Whichever is first: the button that had the remote is gone. */
    @Test
    fun aProfileThatGoesGivesTheRemoteToTheOneInUse() {
        val profiles = MutableStateFlow(listOf(ANN, NOE, LEA))
        open(LEA, profiles)
        press(Key.DirectionUp, 1)
        press(Key.DirectionRight, 1)
        isOn("Modifier", of = "Noé")
        delete()
        profiles.value = listOf(ANN, LEA)
        compose.waitForIdle()
        compose.onNode(hasText("Léa")).assertIsFocused()
    }

    @Test
    fun aProfileThatGoesTakesNoRemoteThatHadLeftIt() {
        val profiles = MutableStateFlow(listOf(ANN, NOE, LEA))
        open(ANN, profiles)
        press(Key.DirectionDown, 1)
        press(Key.DirectionRight, 1)
        delete()
        press(Key.DirectionDown, 1)
        isOn("Modifier", of = "Léa")
        profiles.value = listOf(ANN, LEA)
        compose.waitForIdle()
        isOn("Modifier", of = "Léa")
    }

    private fun has(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    /** In the window of the PIN once it is there: the one under it keeps something in focus too. */
    private fun press(key: Key, times: Int) = repeat(times) {
        val pin = compose.onAllNodes(hasTestTag(PIN_FIELD_TAG)).fetchSemanticsNodes().firstOrNull()?.root
        val isInFront = SemanticsMatcher("is in the window in front") { pin == null || it.root === pin }
        compose.onNode(isFocused() and isInFront).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    /** At the top and at the bottom of what scrolls, as long as there is more on that side. */
    @Test
    fun arrowsSayThatThereAreMoreProfiles() {
        open(*(1..9).map { ViewerProfile("$it", "Profil $it", uiLanguage = null, hasPin = false) }.toTypedArray())
        assertEquals("at the top", false to true, has(DIALOG_MORE_ABOVE_TAG) to has(DIALOG_MORE_BELOW_TAG))
        press(Key.DirectionDown, 6)
        assertEquals("half way", true to true, has(DIALOG_MORE_ABOVE_TAG) to has(DIALOG_MORE_BELOW_TAG))
        press(Key.DirectionDown, 6)
        assertEquals("at the end", true to false, has(DIALOG_MORE_ABOVE_TAG) to has(DIALOG_MORE_BELOW_TAG))
        compose.onNode(hasText("Profils")).assertIsDisplayed()
        press(Key.DirectionUp, 12)
        assertEquals("at the top again", false to true, has(DIALOG_MORE_ABOVE_TAG) to has(DIALOG_MORE_BELOW_TAG))
    }

    @Test
    fun noArrowWhereAllTheProfilesShow() {
        open(ViewerProfile("one", "Léa", uiLanguage = null, hasPin = false), ViewerProfile("two", "Noé", uiLanguage = null, hasPin = false))
        assertEquals(false to false, has(DIALOG_MORE_ABOVE_TAG) to has(DIALOG_MORE_BELOW_TAG))
    }

    private fun type(field: Int) {
        compose.onAllNodes(hasTestTag(PIN_FIELD_TAG))[field].performTextReplacement("4711")
        compose.onAllNodes(hasTestTag(PIN_FIELD_TAG))[field].performImeAction()
        compose.waitForIdle()
    }

    /** Half typed on the on-screen keyboard: neither tried nor lost, that keyboard is there again. */
    @Test
    fun enterDoesNotSendThePinOfAKeyboardThatWasClosed() {
        show(hasPin = true)
        press(Key.DirectionCenter, 1)
        compose.onNode(hasTestTag(PIN_FIELD_TAG)).performTextReplacement("47")
        compose.closeKeyboard(hasTestTag(PIN_FIELD_TAG))
        press(Key.Enter, 1)
        compose.onNode(hasText(WRONG)).assertDoesNotExist()
        compose.onNode(hasTestTag(PIN_FIELD_TAG)).performTextReplacement("4711")
        press(Key.Enter, 1)
        compose.runOnIdle { tried.complete(PinAttempt.Right(pass)) }
        compose.waitForIdle()
        assertEquals("the keyboard is open: it is its action", 1, shown)
    }

    /** The remote is on the button that sent it: the next try starts on the field, emptied. */
    @Test
    fun aWrongPinGivesTheRemoteBackToTheField() {
        show(hasPin = true)
        for (typed in listOf("47", "4711")) {
            compose.onNode(hasTestTag(PIN_FIELD_TAG)).performTextReplacement(typed)
            press(Key.DirectionDown, 1)
            press(Key.DirectionCenter, 1)
            if (typed.length == 4) compose.runOnIdle { tried.complete(PinAttempt.Wrong(Duration.ZERO)) }
            compose.waitForIdle()
            compose.onNode(hasText(WRONG)).assertExists()
            compose.onNode(hasTestTag(PIN_FIELD_TAG)).assertIsFocused()
        }
    }

    /** Gone to what gives up while the PIN is looked at, the remote is not taken from it: OK there would open the keyboard. */
    @Test
    fun aWrongPinLeavesTheRemoteOnWhatGivesUp() {
        show(hasPin = true)
        type(0)
        press(Key.DirectionDown, 1)
        press(Key.DirectionRight, 1)
        compose.onNode(hasText("Annuler")).assertIsFocused()
        compose.runOnIdle { tried.complete(PinAttempt.Wrong(Duration.ZERO)) }
        compose.waitForIdle()
        compose.onNode(hasText(WRONG)).assertExists()
        compose.onNode(hasText("Annuler")).assertIsFocused()
    }

    /** The answer comes with the app, before anything could be drawn again. */
    private fun leaveAndComeBack(answer: () -> Unit) {
        compose.runOnIdle {
            activity.pause().stop()
            activity.restart().resume()
            answer()
        }
        compose.waitForIdle()
    }

    @Test
    fun aPinFoundRightOnceTheAppIsBackShowsNothing() {
        show(hasPin = true)
        type(0)
        leaveAndComeBack { tried.complete(PinAttempt.Right(pass)) }
        assertEquals(0, shown)
        compose.onNode(hasTestTag(PIN_FIELD_TAG)).assertDoesNotExist()
    }

    @Test
    fun aPinMadeOnceTheAppIsBackShowsNothing() {
        show(hasPin = false)
        type(0)
        type(1)
        leaveAndComeBack { created.complete(pass) }
        assertEquals(0, shown)
        compose.onNode(hasText("Rien n’a été enregistré. Réessayez.")).assertDoesNotExist()
    }

    @Test
    fun aPinMadeInFrontShowsThem() {
        show(hasPin = false)
        type(0)
        type(1)
        compose.runOnIdle { created.complete(pass) }
        compose.waitForIdle()
        assertEquals(1, shown)
    }

    private companion object {
        val ANN = ViewerProfile("one", "Ann", uiLanguage = null, hasPin = false)
        val LEA = ViewerProfile("two", "Léa", uiLanguage = null, hasPin = false)
        val NOE = ViewerProfile("three", "Noé", uiLanguage = null, hasPin = false)
        val KIM = ViewerProfile("four", "Kim", uiLanguage = null, hasPin = true)
        const val WRONG = "Ce n’est pas le bon code."
    }
}
