package io.github.zimbrel.qorvel.tv.profiles

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.CompletableDeferred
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

/** Which PINs the profiles ask for, and in which order, before what was chosen there. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class PinsAskedTest {

    @get:Rule(order = 0)
    val app = SourceTestApp()

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val activity: ActivityController<ComponentActivity> = Robolectric.buildActivity(ComponentActivity::class.java)

    /** By name, those whose PIN was asked for so far. */
    private val asked = mutableListOf<String>()

    /** What was done, with the profiles whose passes came with it. */
    private val done = mutableListOf<String>()

    private val names = listOf("Anna", "Paul", "Mia")

    /** Real ones: nothing but a PIN makes them. */
    private val passes: Map<String, PinPass> by lazy {
        val graph = app.start()
        val pin = Pin.of("4711")!!
        runBlocking {
            graph.database.await()
            names.forEach { check(graph.createProfile(it, pin).await().isMade) }
            graph.profiles().first { all -> names.all { name -> all.any { it.name == name } } }.filter { it.name in names }
                .associate { it.name to (graph.pin(it.id).attempt(pin) as PinAttempt.Right).pass }
        }
    }

    private fun profile(name: String, isChild: Boolean = false, hasPin: Boolean = false, cap: Int? = null) =
        ViewerProfile(passes.getValue(name).profileId, name, uiLanguage = null, isChild = isChild, hasPin = hasPin, ratingCap = cap)

    private fun nameOf(id: String) = names.first { passes.getValue(it).profileId == id }

    private fun said(what: String, vararg given: PinPass?) = CompletableDeferred(true).also { done += (listOf(what) + given.filterNotNull().map { nameOf(it.profileId) }).joinToString(" ") }

    @After
    fun close() {
        activity.pause().stop().destroy()
    }

    /** The first of [profiles] is the one in use. */
    private fun show(vararg profiles: ViewerProfile) {
        val source = ProfilesSource(
            flowOf(profiles.toList()),
            create = { _, _, pass -> said("create", pass); CompletableDeferred(ProfileCreation.MADE) },
            rename = { _, _, pass -> said("rename", pass) },
            delete = { _, given -> said("delete", *given.toTypedArray()) },
            pin = { id -> PinSource({ PinAttempt.Right(passes.getValue(nameOf(id))) }, { Duration.ZERO }).also { asked += nameOf(id) } },
            createPin = { _, given -> CompletableDeferred<PinPass?>().also { said("create PIN", *given.toTypedArray()); it.complete(null) } },
            setPin = { _, _, given -> said("set PIN", *given.toTypedArray()) },
            clearPin = { _, pass -> said("clear PIN", pass) },
            cap = { _, _, pass -> said("cap", pass) },
        )
        activity.setup().get().setContent {
            QorvelTheme {
                ProfilesDialog(
                    profiles.first(), source, showsAdults = false, onUse = { _, pass -> said("use", pass) },
                    onDelete = { given -> said("delete in use", *given.toTypedArray()) }, onAdults = { said("adults", it) }, onClose = {},
                )
            }
        }
        compose.waitForIdle()
    }

    private fun press(node: SemanticsMatcher) {
        val before = done.size
        compose.onAllNodes(node and hasClickAction()).onLast().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        // A single field: two are for a new PIN. The app closes the profiles once it uses another one, which nothing does here.
        while (done.size == before && compose.onAllNodes(hasTestTag(PIN_FIELD_TAG)).fetchSemanticsNodes().size == 1) {
            compose.onNode(hasTestTag(PIN_FIELD_TAG)).performTextReplacement("4711")
            compose.onNode(hasTestTag(PIN_FIELD_TAG)).performImeAction()
            compose.waitForIdle()
        }
    }

    private fun press(text: String) = press(hasText(text))

    private fun edit(name: String, action: String) {
        press(hasContentDescription("Modifier, $name"))
        press(action)
    }

    private fun newPin() {
        repeat(2) {
            compose.onAllNodes(hasTestTag(PIN_FIELD_TAG))[it].performTextReplacement("4711")
            compose.onAllNodes(hasTestTag(PIN_FIELD_TAG))[it].performImeAction()
        }
        compose.waitForIdle()
    }

    @Test
    fun anAdultWithoutAPinIsAskedForNone() {
        show(profile("Anna"), profile("Paul"))
        press("Paul")
        edit("Paul", "Supprimer")
        press("Supprimer")
        edit("Paul", "Créer un code PIN")
        newPin()
        assertEquals(emptyList<String>(), asked)
        assertEquals(listOf("use", "delete", "set PIN"), done)
    }

    /** To another profile, or to change a name, the PIN of an adult's opens nothing. */
    @Test
    fun anAdultIsAskedForItsOwnPinToGiveOneAlone() {
        show(profile("Anna", hasPin = true), profile("Paul"))
        press("Paul")
        edit("Paul", "Supprimer")
        press("Supprimer")
        assertEquals(emptyList<String>(), asked)
        edit("Paul", "Créer un code PIN")
        newPin()
        assertEquals(listOf("Anna"), asked)
        assertEquals(listOf("use", "delete", "set PIN Anna"), done)
    }

    /** Else its own would be made freely, and would then give the other adult another one. */
    @Test
    fun anAdultWithoutAPinIsAskedForThatOfTheOneWhoHasOne() {
        show(profile("Paul"), profile("Anna", hasPin = true), profile("Mia", isChild = true, hasPin = true))
        edit("Paul", "Créer un code PIN")
        newPin()
        edit("Anna", "Changer le code PIN")
        newPin()
        press("Afficher les chaînes adultes")
        newPin()
        assertEquals(listOf("Anna", "Anna", "Anna"), asked)
        assertEquals(listOf("set PIN Anna", "set PIN Anna", "create PIN Anna"), done)
        edit("Mia", "Changer le code PIN")
        newPin()
        assertEquals("a child's asks for none here", listOf("Anna", "Anna", "Anna"), asked)
        assertEquals("set PIN", done.last())
    }

    @Test
    fun theProfileToDeleteOrToFreeOfItsPinIsAskedForItsOwn() {
        show(profile("Anna", hasPin = true), profile("Paul", hasPin = true))
        edit("Paul", "Supprimer")
        press("Supprimer")
        edit("Paul", "Retirer le code PIN")
        assertEquals(listOf("Paul", "Paul"), asked)
        assertEquals(listOf("delete Paul", "clear PIN Paul"), done)
    }

    @Test
    fun aCapIsChangedWithThePinOfItsOwnProfileAlone() {
        show(profile("Anna", hasPin = true, cap = 12), profile("Paul", hasPin = true, cap = 12))
        edit("Paul", "Limite d’âge : 12 ans")
        press("Aucune")
        assertEquals(emptyList<String>(), asked)
        edit("Anna", "Limite d’âge : 12 ans")
        press("Aucune")
        assertEquals(listOf("Anna"), asked)
        assertEquals(listOf("cap", "cap Anna"), done)
    }

    @Test
    fun aFirstCapIsSetWithoutThePin() {
        show(profile("Anna", hasPin = true), profile("Paul"))
        edit("Anna", "Limite d’âge : Aucune")
        press("12 ans")
        assertEquals(emptyList<String>(), asked)
        assertEquals(listOf("cap"), done)
    }

    @Test
    fun aChildIsAskedForItsPinFirstThenForThatOfTheOtherProfile() {
        show(profile("Mia", isChild = true, hasPin = true), profile("Anna", hasPin = true), profile("Paul"))
        edit("Anna", "Supprimer")
        press("Supprimer")
        assertEquals(listOf("Mia", "Anna"), asked)
        assertEquals(listOf("delete Mia Anna"), done)
    }

    @Test
    fun aChildIsAskedForItsPinWhateverItWants() {
        show(profile("Mia", isChild = true, hasPin = true), profile("Anna", hasPin = true), profile("Paul"))
        edit("Paul", "Supprimer")
        press("Supprimer")
        edit("Mia", "Limite d’âge : Aucune")
        press("12 ans")
        press("Anna")
        assertEquals(listOf("Mia", "Mia", "Mia"), asked)
        assertEquals(listOf("delete Mia", "cap Mia", "use Mia"), done)
    }

    /** Once: its own is that of the one to delete. */
    @Test
    fun aChildDeletesItselfWithItsPinGivenOnce() {
        show(profile("Mia", isChild = true, hasPin = true), profile("Anna"))
        edit("Mia", "Supprimer")
        press("Supprimer")
        assertEquals(listOf("Mia"), asked)
        assertEquals(listOf("delete in use Mia"), done)
    }

    @Test
    fun theAdultChannelsAreAskedForWithThePinOfTheProfileInUse() {
        show(profile("Anna", hasPin = true), profile("Paul"))
        press("Afficher les chaînes adultes")
        assertEquals(listOf("Anna"), asked)
        assertEquals(listOf("adults Anna"), done)
    }
}
