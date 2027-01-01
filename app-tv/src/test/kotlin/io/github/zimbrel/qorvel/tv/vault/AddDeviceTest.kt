package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import io.github.zimbrel.qorvel.core.vault.InvitationReading
import io.github.zimbrel.qorvel.core.vault.LetInOutcome
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A device added to the vault from the TV, with the keys of the remote alone. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-land-television-xhdpi")
class AddDeviceTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val remote = RemoteRobot(compose)
    private val devices = FakeHouseholdDevices()
    private var isShown by mutableStateOf(true)
    private var toStorage = 0

    /** A screen of its own each time. */
    private fun toTheChoice() {
        val turn = Any()
        remote.open { if (isShown) key(turn) { DevicesScreen(devices, onStorage = { toStorage++ }, onTop = {}) } }
        remote.focusIsOn("Ajouter un appareil")
        remote.ok()
    }

    private fun showCode(isTyped: Boolean) {
        toTheChoice()
        remote.shows("Comment l’autre appareil rejoint-il le coffre ?")
        remote.focusIsOn("Avec un code court")
        remote.shows("Pour une TV, ou pour une app qui n’est pas à jour, choisissez le code court.")
        if (!isTyped) {
            remote.press(Key.DirectionRight)
            remote.focusIsOn("Avec un QR code affiché ici")
        }
        remote.ok()
    }

    /** [guest] reads the code. */
    private fun come(guest: FakeHouseholdDevices.Guest) = comes(InvitationReading.Met(guest))

    private fun comes(reading: InvitationReading) {
        devices.coming.complete(reading)
        compose.waitForIdle()
    }

    private fun sayYes() {
        remote.focusIsOn("Non")
        remote.press(Key.DirectionRight)
        remote.focusIsOn("Oui, c’est le même")
        remote.ok()
    }

    private fun leaveTheApp() {
        remote.controller.pause().stop()
        remote.controller.restart().start().resume()
        compose.waitForIdle()
    }

    @Test
    fun aDeviceWithACameraIsAddedOnceTheUserSaidYes() {
        showCode(isTyped = false)
        assertEquals(listOf(false), devices.invitations)
        remote.shows("dans l’app QorveL d’un téléphone ou sur le site de QorveL")
        remote.shows("visez ce code")
        remote.shows("Il dure cinq minutes et ne sert qu’une fois.")
        compose.onNode(hasContentDescription("QR code à viser avec l’autre appareil")).assertExists()
        remote.focusIsOn("En attente de l’autre appareil.")
        val guest = devices.Guest()
        come(guest)
        remote.shows("« Chambre » affiche-t-il ce même code ?")
        remote.shows("042 917")
        remote.shows("il pourra lire tout le coffre")
        assertEquals("a yes alone adds it", 0, guest.asked)
        sayYes()
        assertEquals(1, guest.asked)
        remote.shows("« Chambre » a sa place dans le coffre.")
        remote.showsNot("Dites aussi oui sur l’autre appareil.")
        remote.focusIsOn("Les appareils de ce coffre")
        remote.ok()
        remote.focusIsOn("Ajouter un appareil")
        compose.onNode(hasText("Chambre · Android TV", substring = true)).assertExists()
        assertFalse(guest.isRefused)
    }

    @Test
    fun aDeviceWithoutACameraIsAddedByACodeToType() {
        showCode(isTyped = true)
        assertEquals(listOf(true), devices.invitations)
        remote.shows("Donnez l’adresse coffre.example.org")
        remote.shows("K7MP2 QX4Z9")
        come(devices.Guest())
        sayYes()
        remote.shows("Dites aussi oui sur l’autre appareil.")
    }

    /** What the camera of the other device reads is what the storage waits for. */
    @Test
    fun theQrCodeIsReadBack() {
        val modules = modulesOf(FakeHouseholdDevices.QR)
        val scale = 4
        val side = modules.width * scale
        val pixels = IntArray(side * side) { at -> if (modules[at % side / scale, at / side / scale]) 0xff000000.toInt() else -1 }
        assertEquals(FakeHouseholdDevices.QR, QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(side, side, pixels)))).text)
    }

    /** They are for the eyes of the user alone, or for whoever asks for them. */
    @Test
    fun noCodeIsReadAloudUnasked() {
        fun isSaidOnlyOnceAsked(text: String) = compose.onNode(hasText(text)).assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion)).assert(SemanticsMatcher.expectValue(SemanticsProperties.IsSensitiveData, true))
        showCode(isTyped = true)
        isSaidOnlyOnceAsked("K7MP2 QX4Z9")
        come(devices.Guest())
        isSaidOnlyOnceAsked("042 917")
        compose.onNode(hasText(FakeHouseholdDevices.QR, substring = true)).assertDoesNotExist()
    }

    @Test
    fun aNoAddsNothing() {
        for (say in listOf({ remote.ok() }, { remote.back() })) {
            showCode(isTyped = false)
            val guest = devices.Guest()
            come(guest)
            say()
            assertTrue(guest.isRefused)
            assertEquals(0, guest.asked)
            remote.shows("Rien n’a été ajouté.")
            remote.focusIsOn("Afficher un nouveau code")
            devices.coming = CompletableDeferred()
        }
        remote.ok()
        remote.focusIsOn("En attente de l’autre appareil.")
        assertEquals("the same way as before", listOf(false, false, false), devices.invitations)
    }

    @Test
    fun theQuestionIsTakenBackOnceTheOtherDeviceIsGone() {
        showCode(isTyped = false)
        val guest = devices.Guest()
        come(guest)
        guest.end.complete(Unit)
        compose.waitForIdle()
        remote.shows("Les cinq minutes sont passées, ou l’autre appareil a renoncé. Rien n’a été ajouté.")
        remote.showsNot("Oui, c’est le même")
        assertEquals(0, guest.asked)
    }

    @Test
    fun whatDoesNotLeadToADeviceSaysWhy() {
        for ((reading, text) in listOf(
            InvitationReading.Over to "Les cinq minutes sont passées",
            InvitationReading.Spoiled to "Ce qui est arrivé ne vient pas de l’autre appareil.",
            InvitationReading.Known to "Le coffre a déjà connu cet appareil",
        )) {
            devices.coming = CompletableDeferred()
            showCode(isTyped = false)
            comes(reading)
            remote.shows(text)
            remote.focusIsOn("Afficher un nouveau code")
        }
        devices.isUnreachable = true
        remote.ok()
        remote.shows("Le stockage n’a pas répondu comme prévu.")
    }

    @Test
    fun aCodeThatCannotBeAskedForYetSaysWhen() {
        devices.wait = 7.minutes + 1.seconds
        showCode(isTyped = false)
        remote.shows("Le stockage n’a pas répondu comme prévu.")
        remote.shows("Le stockage demande d’attendre : réessayez dans 8 min.")
        remote.showsNot("Trop d’erreurs")
        devices.wait = null
        remote.focusIsOn("Afficher un nouveau code")
        remote.ok()
        remote.focusIsOn("En attente de l’autre appareil.")
        remote.showsNot("demande d’attendre")
    }

    @Test
    fun aYesThatAddsNothingSaysWhy() {
        for ((outcome, text) in listOf(
            LetInOutcome.OVER to "Les cinq minutes sont passées",
            LetInOutcome.KNOWN to "Le coffre a déjà connu cet appareil",
            LetInOutcome.FULL to "Le coffre a déjà 128 appareils",
            LetInOutcome.KEYRING_BEHIND to "Les appareils du coffre ont changé",
            LetInOutcome.PIN_NEEDED to "Un adulte de cet appareil a un code PIN",
            LetInOutcome.NO_VAULT to "Cet appareil n’a pas de coffre",
        )) {
            devices.coming = CompletableDeferred()
            showCode(isTyped = false)
            come(devices.Guest(outcomes = arrayOf(outcome)))
            sayYes()
            remote.shows(text)
        }
    }

    @Test
    fun aYesIsSaidAgainWhenTheStorageDidNotAnswer() {
        showCode(isTyped = false)
        val guest = devices.Guest(outcomes = arrayOf(LetInOutcome.UNANSWERED, LetInOutcome.ADMITTED))
        come(guest)
        sayYes()
        remote.shows("Le stockage n’a pas répondu comme prévu.")
        remote.shows("042 917")
        sayYes()
        remote.shows("« Chambre » a sa place dans le coffre.")
        assertEquals(2, guest.asked)
    }

    /** It may have its place all the same: it is not said that nothing was added. */
    @Test
    fun aYesThatWasNotAnsweredLeavesADoubt() {
        for (leave in listOf({ remote.ok() }, { leaveTheApp() })) {
            devices.coming = CompletableDeferred()
            showCode(isTyped = false)
            val guest = devices.Guest(outcomes = arrayOf(LetInOutcome.UNANSWERED))
            come(guest)
            sayYes()
            leave()
            remote.shows("L’ajout de « Chambre » n’a pas abouti. S’il apparaît dans la liste des appareils, retirez-le")
            remote.showsNot("Rien n’a été ajouté")
            assertTrue(guest.isRefused)
        }
    }

    @Test
    fun aDeviceThatGotNoAccessIsTakenOutFromThere() {
        showCode(isTyped = false)
        come(devices.Guest(outcomes = arrayOf(LetInOutcome.ADMITTED_WITHOUT_TOKEN)))
        sayYes()
        remote.shows("n’a pas pu recevoir son accès au stockage")
        remote.focusIsOn("Retirer du coffre")
        remote.ok()
        remote.shows("Retirer « Chambre » du coffre ?")
        remote.press(Key.DirectionRight)
        remote.ok()
        assertEquals(listOf("d4"), devices.removals)
    }

    @Test
    fun aCodeIsWorthNothingOnceItIsLeft() {
        showCode(isTyped = true)
        assertEquals(1, devices.open)
        remote.back()
        assertEquals(0, devices.open)
        remote.shows("Comment l’autre appareil rejoint-il le coffre ?")

        remote.ok()
        assertEquals(1, devices.open)
        leaveTheApp()
        assertEquals(0, devices.open)
        remote.shows("Le code a été abandonné quand vous avez quitté l’app.")
        remote.focusIsOn("Ajouter un appareil")

        remote.ok(times = 2)
        assertEquals(1, devices.open)
        isShown = false
        compose.waitForIdle()
        assertEquals(0, devices.open)
    }

    @Test
    fun theQuestionIsForgottenAsTheAppIsLeft() {
        showCode(isTyped = false)
        val guest = devices.Guest()
        come(guest)
        leaveTheApp()
        assertTrue(guest.isRefused)
        remote.showsNot("042 917")
        remote.shows("Le code a été abandonné quand vous avez quitté l’app.")
    }

    /** It is all or nothing: the user is told what came of it. */
    @Test
    fun aYesThatWasGivenGoesToItsEndEvenAsTheAppIsLeft() {
        showCode(isTyped = false)
        val guest = devices.Guest()
        come(guest)
        val gate = CompletableDeferred<Unit>().also { devices.gate = it }
        sayYes()
        leaveTheApp()
        remote.back()
        assertFalse(guest.isRefused)
        gate.complete(Unit)
        compose.waitForIdle()
        remote.shows("« Chambre » a sa place dans le coffre.")
    }

    /** Whoever left the app before the answer came may not be who is back: they are asked nothing. */
    @Test
    fun aYesThatWasNotAnsweredIsNotAskedAgainOnceTheAppWasLeft() {
        showCode(isTyped = false)
        val guest = devices.Guest(outcomes = arrayOf(LetInOutcome.UNANSWERED))
        come(guest)
        val gate = CompletableDeferred<Unit>().also { devices.gate = it }
        sayYes()
        leaveTheApp()
        gate.complete(Unit)
        compose.waitForIdle()
        remote.showsNot("Oui, c’est le même")
        remote.shows("L’ajout de « Chambre » n’a pas abouti.")
        assertTrue(guest.isRefused)
        remote.focusIsOn("Ajouter un appareil")
    }

    /** Nothing says any more that it is there: the question goes, and the doubt stays. */
    @Test
    fun aYesIsNotToBeSaidAgainOnceTheOtherDeviceIsGone() {
        showCode(isTyped = false)
        val guest = devices.Guest(outcomes = arrayOf(LetInOutcome.UNANSWERED))
        come(guest)
        sayYes()
        remote.shows("042 917")
        guest.end.complete(Unit)
        compose.waitForIdle()
        remote.showsNot("Oui, c’est le même")
        remote.shows("L’ajout de « Chambre » n’a pas abouti.")
        assertEquals(1, guest.asked)
    }

    /** Wherever the way to add a device was left. */
    @Test
    fun whoeverComesBackToTheAppStartsAgainFromTheList() {
        val steps = listOf<Pair<String, () -> Unit>>(
            "the choice" to {},
            "a code" to { remote.ok() },
            "the comparison" to { remote.ok(); come(devices.Guest()) },
            "an answer" to { remote.ok(); come(devices.Guest()); remote.ok() },
            "a yes on its way" to { remote.ok(); come(devices.Guest()); devices.gate = CompletableDeferred(); sayYes() },
        )
        for ((name, goThere) in steps) {
            devices.coming = CompletableDeferred()
            toTheChoice()
            goThere()
            leaveTheApp()
            devices.gate?.complete(Unit)
            devices.gate = null
            compose.waitForIdle()
            val shown = devices.invitations.size
            remote.showsNot("Afficher un nouveau code")
            remote.focusIsOn("Ajouter un appareil")
            remote.ok()
            remote.shows("Comment l’autre appareil rejoint-il le coffre ?")
            assertEquals(name, shown, devices.invitations.size)
        }
    }

    @Test
    fun aCodeThatHasToWaitForAnotherOneSaysWhy() {
        devices.isUnderWay = true
        showCode(isTyped = false)
        remote.shows("Un autre ajout est encore en cours depuis cet appareil.")
    }

    @Test
    fun nobodyIsAddedWithoutAStorage() {
        devices.shown.value = devices.shown.value.copy(origin = null)
        toTheChoice()
        remote.shows("Un autre appareil rejoint le coffre par un stockage.")
        remote.focusIsOn("Connecter un stockage")
        remote.ok()
        assertEquals(1, toStorage)
    }
}
