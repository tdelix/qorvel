package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.core.sync.DevicesAtStake
import io.github.zimbrel.qorvel.core.sync.KeyringIssue
import io.github.zimbrel.qorvel.core.sync.TakeBackOutcome
import io.github.zimbrel.qorvel.core.sync.TakeBackReading
import io.github.zimbrel.qorvel.core.backup.DevicesFrom
import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.core.vault.DevicesShown
import io.github.zimbrel.qorvel.core.vault.Doubt
import io.github.zimbrel.qorvel.core.vault.TakenOut
import io.github.zimbrel.qorvel.core.vault.WordsFault
import io.github.zimbrel.qorvel.tv.live.passOf
import io.github.zimbrel.qorvel.tv.profiles.PIN_FIELD_TAG
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The devices of a vault looked at, taken out and taken back with the keys of the remote alone. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-land-television-xhdpi")
class DevicesScreenTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val remote = RemoteRobot(compose)
    private val devices = FakeHouseholdDevices()
    private var lock: PinSource? = null
    private var isShown by mutableStateOf(true)
    private var toStorage = 0
    private var left = 0

    private fun open() = remote.open { if (isShown) DevicesScreen(devices, lock, onStorage = { toStorage++ }, onTop = { left++ }) }

    private fun change(change: DevicesShown.() -> DevicesShown) {
        devices.shown.value = devices.shown.value.change()
        compose.waitForIdle()
    }

    private fun openWith(issue: KeyringIssue) {
        change { copy(issue = issue) }
        open()
    }

    /** From the first line, down to the one of [name]. */
    private fun goTo(name: String) {
        repeat(8) { if (compose.onAllNodes(hasText(name, substring = true) and isFocused()).fetchSemanticsNodes().isEmpty()) remote.press(Key.DirectionDown) }
        remote.focusIsOn(name)
    }

    private fun withPin() {
        lock = PinSource(attempt = { PinAttempt.Right(passOf("p1")) }, waitLeft = { Duration.ZERO })
    }

    private fun typePin() {
        compose.onNodeWithTag(PIN_FIELD_TAG).performTextReplacement("4711")
        compose.onNodeWithTag(PIN_FIELD_TAG).performImeAction()
        compose.waitForIdle()
    }

    @Test
    fun eachDeviceSaysWhoLetItInAndWhetherItIsThere() {
        change { copy(members = members + FakeHouseholdDevices.PHONE.copy(id = "e5", name = "Ancien", isActive = false)) }
        open()
        remote.focusIsOn("Ajouter un appareil")
        goTo("Salon · Android TV · Cet appareil")
        remote.shows("Ajouté avec les 24 mots")
        goTo("Téléphone · Android")
        remote.focusIsOn("Ajouté depuis « Salon »")
        goTo("Cuisine")
        remote.focusIsOn("Ajouté depuis « Téléphone »")
        goTo("Ancien")
        remote.focusIsOn("N’a plus sa place")
        compose.onAllNodes(hasText("Ancien", substring = true) and hasClickAction()).assertCountEquals(0)
        remote.showsNot("L’heure de cet appareil")
        remote.back()
        assertEquals(1, left)
    }

    @Test
    fun aClockThatIsAheadIsSaidOnTheLineOfThisDevice() {
        change { copy(isClockAhead = true) }
        open()
        goTo("L’heure de cet appareil est en avance sur celle du stockage")
    }

    @Test
    fun aDeviceIsTakenOutOnceThatIsConfirmed() {
        open()
        goTo("Téléphone")
        for (leave in listOf({ remote.ok() }, { remote.back() })) {
            remote.ok()
            remote.shows("Retirer « Téléphone » du coffre ?")
            remote.shows("Ce qu’il contient déjà y reste.")
            remote.shows("les mots de passe de vos sources")
            remote.focusIsOn("Le garder")
            leave()
            remote.focusIsOn("Téléphone")
        }
        remote.ok()
        remote.press(Key.DirectionRight)
        remote.focusIsOn("Retirer du coffre")
        assertEquals(emptyList<String>(), devices.removals)
        remote.ok()
        assertEquals(listOf("b2"), devices.removals)
        remote.focusIsOn("Retrait demandé.")
        remote.showsNot("n’a plus sa place dans le coffre")
    }

    /** Whoever had the phone may have let another device in with it. */
    @Test
    fun thoseThatTheRemovedOneHadLetInAreLookedAtNext() {
        open()
        goTo("Téléphone")
        remote.ok()
        remote.press(Key.DirectionRight)
        remote.ok()
        devices.settle()
        compose.waitForIdle()
        remote.focusIsOn("Téléphone")
        compose.onNode(hasText("« Téléphone » n’a plus sa place dans le coffre.")).assertExists()
        compose.onNode(hasText("Ces appareils sont entrés dans le coffre par « Téléphone ».", substring = true)).assertExists()
        remote.press(Key.DirectionUp, 5)
        remote.focusIsOn("Cuisine")
        remote.ok()
        remote.shows("Retirer « Cuisine » du coffre ?")
        remote.back()
        remote.press(Key.DirectionUp, 5)
        remote.press(Key.DirectionDown)
        remote.focusIsOn("Les garder")
        remote.ok()
        compose.onNode(hasText("Les garder")).assertDoesNotExist()
        remote.focusIsOn("Ajouter un appareil")
        remote.showsNot("n’a plus sa place dans le coffre")
    }

    @Test
    fun aNameThatAnotherDeviceBearsIsSaid() {
        change { copy(members = members.map { it.copy(name = "TV") }) }
        open()
        remote.press(Key.DirectionDown, 2)
        remote.ok()
        remote.shows("Un autre appareil de la liste porte le même nom.")
    }

    @Test
    fun thisDeviceDoesNotTakeItselfOut() {
        open()
        goTo("Salon")
        remote.ok()
        remote.shows("Cet appareil ne peut pas se retirer lui-même.")
        remote.back()
        remote.focusIsOn("Salon")
    }

    @Test
    fun nobodyIsTakenOutWithoutAStorage() {
        change { copy(origin = null) }
        open()
        goTo("Téléphone")
        remote.ok()
        remote.shows("Sans stockage, aucun appareil ne peut être retiré du coffre.")
        remote.focusIsOn("Connecter un stockage")
        remote.ok()
        assertEquals(1, toStorage)
    }

    @Test
    fun aDeviceThatTheStorageDoesNotKnowAnyMoreChangesNothing() {
        change { copy(isRefused = true) }
        open()
        remote.focusIsOn("Rejoindre mon coffre")
        compose.onAllNodes(hasText("Téléphone", substring = true) and hasClickAction()).assertCountEquals(0)
        remote.ok()
        assertEquals(1, toStorage)
    }

    @Test
    fun aDeviceAloneSaysSo() {
        change { copy(members = members.take(1)) }
        open()
        remote.shows("Cet appareil est le seul du coffre.")
    }

    @Test
    fun withoutAVaultThereIsNobodyToShow() {
        change { DevicesShown(emptyList()) }
        open()
        remote.focusIsOn("Cet appareil n’a pas de coffre")
        remote.back()
        assertEquals(1, left)
    }

    @Test
    fun whatChangedTheVaultIsSaidWithTheWayOutOfIt() {
        for ((issue, text) in listOf(
            KeyringIssue(KeyringIssue.Kind.LEFT_OUT, setOf("b2")) to "« Téléphone » a retiré cet appareil du coffre.",
            KeyringIssue(KeyringIssue.Kind.LEFT_OUT) to "Quelqu’un a retiré cet appareil du coffre avec les 24 mots.",
            KeyringIssue(KeyringIssue.Kind.WORDS_NEEDED) to "rien ne dit lequel a raison",
            KeyringIssue(KeyringIssue.Kind.EARLIER) to "dans un état plus ancien",
            KeyringIssue(KeyringIssue.Kind.UNREADABLE) to "Le stockage a perdu la liste des appareils",
        )) {
            openWith(issue)
            remote.shows(text)
            remote.focusIsOn("Reprendre le coffre")
            compose.onAllNodes(hasText("Téléphone · ", substring = true) and hasClickAction()).assertCountEquals(0)
        }
    }

    @Test
    fun aDeviceComesBackOnlyOnceTheUserAgrees() {
        val issue = KeyringIssue(KeyringIssue.Kind.RETURNED, setOf("b2"))
        openWith(issue)
        remote.shows("Retiré du coffre, puis revenu : Téléphone.")
        remote.focusIsOn("Non")
        remote.ok()
        assertEquals(emptyList<KeyringIssue>(), devices.allowed)
        remote.focusIsOn("Reprendre le coffre")
        remote.shows("Rien n’est synchronisé tant que vous n’avez pas dit oui.")

        isShown = false
        compose.waitForIdle()
        isShown = true
        compose.waitForIdle()
        remote.focusIsOn("Non")
        remote.press(Key.DirectionRight)
        remote.focusIsOn("Oui, le laisser revenir")
        remote.ok()
        assertEquals(listOf(issue), devices.allowed)
    }

    private fun toTheDevicesAtStake(takenOut: TakenOut? = null) {
        if (takenOut != null) {
            val at = listOf(VaultDevice("b2", "Téléphone", "Android"), VaultDevice("c3", "Cuisine", "Fire TV"))
            devices.reading = TakeBackReading.Found(DevicesAtStake("v1", at, DevicesFrom.STORAGE, takenOut = takenOut))
        }
        openWith(KeyringIssue(KeyringIssue.Kind.LEFT_OUT, setOf("b2")))
        remote.ok()
        FakeWords.WORDS.forEach(remote::word)
    }

    private fun goOn() {
        goTo("Reprendre le coffre")
        remote.ok()
    }

    /** Whoever took this device out loses its place, unless the user says otherwise. */
    @Test
    fun theVaultIsTakenBackWithoutTheOneThatTookThisDeviceOut() {
        toTheDevicesAtStake(TakenOut("Téléphone", isByThere = true, setOf("b2")))
        remote.shows("« Téléphone » perd sa place")
        remote.focusIsOn("Perd sa place")
        assertEquals(0, devices.takenBack.size)
        goOn()
        assertEquals(listOf(FakeWords.WORDS.joinToString(" ") to setOf("b2")), devices.takenBack)
        remote.shows("Vous avez repris le coffre.")
    }

    @Test
    fun wordsThatTakeNothingBackSayWhy() {
        for ((why, text) in listOf(
            TakeBackOutcome.OtherWords to "Ces 24 mots ne sont pas ceux du coffre de cet appareil.",
            TakeBackOutcome.NothingToTake to "Il n’y a rien à reprendre",
            TakeBackOutcome.NoVault to "Cet appareil n’a pas de coffre",
        )) {
            devices.reading = TakeBackReading.Refused(why)
            toTheDevicesAtStake()
            remote.shows(text)
            remote.focusIsOn("Reprendre le coffre")
        }
        devices.reading = TakeBackReading.Refused(TakeBackOutcome.WrongWords(WordsFault.WrongCount(1)))
        toTheDevicesAtStake()
        remote.focusIsOn("1. orange")
        remote.back()
        remote.focusIsOn("Reprendre le coffre")
    }

    @Test
    fun aStorageThatTakesNothingChangesNothing() {
        for ((outcome, text) in listOf(TakeBackOutcome.Refused to "Le coffre n’a pas été repris. Les appareils à retirer ont pu déjà perdre leur accès au stockage.", null to "Le stockage n’a pas répondu. Le coffre est peut-être déjà repris, et les appareils à retirer ont pu perdre leur accès.")) {
            devices.outcome = outcome
            toTheDevicesAtStake()
            goOn()
            remote.shows(text)
        }
    }

    /** The storage may refuse it already: it would keep its place and no way to use it. */
    @Test
    fun aDeviceThatWasToLeaveIsNotProposedToStayAfterATryThatCameToNothing() {
        for (failure in listOf(TakeBackOutcome.Refused, null)) {
            devices.outcome = failure
            toTheDevicesAtStake()
            goTo("Téléphone")
            remote.ok()
            goOn()
            remote.ok()
            FakeWords.WORDS.forEach(remote::word)
            goOn()
            assertEquals(listOf(setOf("b2"), setOf("b2")), devices.takenBack.map { it.second })
            devices.takenBack.clear()
            devices.forget()
        }
    }

    /** Whoever let it in is out for the user: it goes too, and is kept by the answer to a question about it alone. */
    @Test
    fun aDeviceThatIsTakenOutTakesAlongThoseThatItLetIn() {
        val at = listOf(VaultDevice("b2", "Téléphone", "Android"), VaultDevice("c3", "Cuisine", "Fire TV"))
        devices.reading = TakeBackReading.Found(DevicesAtStake("v1", at, DevicesFrom.STORAGE, members = listOf(FakeHouseholdDevices.TV, FakeHouseholdDevices.PHONE, FakeHouseholdDevices.KITCHEN)))
        toTheDevicesAtStake()
        goTo("Téléphone")
        remote.ok()
        goOn()
        assertEquals(setOf("b2", "c3"), devices.takenBack.single().second)
        devices.takenBack.clear()
        devices.forget()

        toTheDevicesAtStake()
        goTo("Téléphone")
        remote.ok()
        goTo("Cuisine")
        remote.ok()
        remote.shows("Garder « Cuisine » dans le coffre ?")
        remote.press(Key.DirectionRight)
        remote.ok()
        goOn()
        assertEquals(setOf("b2"), devices.takenBack.single().second)
        assertEquals(mapOf("c3" to setOf(Doubt.GUEST)), devices.confirmed)
    }

    /** The user said that it stays before anything was doubted of it: that is no answer to what is doubted since. */
    @Test
    fun aYesIsWorthNothingForAnotherReasonThanThoseThatWereShown() {
        devices.outcome = TakeBackOutcome.Refused
        val at = listOf(VaultDevice("b2", "Téléphone", "Android"), VaultDevice("c3", "Cuisine", "Fire TV"))
        val members = listOf(FakeHouseholdDevices.TV, FakeHouseholdDevices.PHONE, FakeHouseholdDevices.KITCHEN)
        devices.reading = TakeBackReading.Found(DevicesAtStake("v1", at, DevicesFrom.STORAGE, returning = setOf("c3"), members = members))
        toTheDevicesAtStake()
        goTo("Cuisine")
        remote.ok()
        remote.press(Key.DirectionRight)
        remote.ok()
        goOn()
        assertEquals(mapOf("c3" to setOf(Doubt.RETURNING)), devices.confirmed)
        remote.ok()
        FakeWords.WORDS.forEach(remote::word)
        goTo("Téléphone")
        remote.ok()
        goOn()
        assertEquals("it is asked about first", 1, devices.takenBack.size)
        remote.shows("Garder « Cuisine » dans le coffre ?")
        remote.ok()
        goOn()
        assertEquals(setOf("b2", "c3"), devices.takenBack.last().second)
    }

    @Test
    fun aStorageThatTakesTooLongSaysSo() {
        devices.isTooSlow = true
        toTheDevicesAtStake()
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Le stockage n’a pas répondu comme prévu.", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        remote.focusIsOn("Reprendre le coffre")
    }

    @Test
    fun thoseThatTheWordsLeaveOutAreSaidBeforeTheySign() {
        val kept = listOf(VaultDevice("c3", "Cuisine", "Fire TV"))
        devices.reading = TakeBackReading.Found(DevicesAtStake("v1", kept, DevicesFrom.STORAGE, addedSince = listOf(VaultDevice("d4", "Chambre", "Android TV"))))
        toTheDevicesAtStake()
        remote.shows("Ajoutés après la dernière synchronisation commune, ils perdent aussi leur place : Chambre.")
        devices.reading = TakeBackReading.Found(DevicesAtStake("v1", kept, DevicesFrom.STORAGE, mayLeaveOthersOut = true))
        remote.back()
        remote.ok()
        FakeWords.WORDS.forEach(remote::word)
        remote.shows("Les appareils ajoutés après la dernière synchronisation commune perdent aussi leur place : ajoutez-les de nouveau.")
    }

    /** The PIN is typed as the app is left: its answer opens nothing to whoever comes back. */
    @Test
    fun aPinThatWasTypedBeforeTheAppWasLeftUnlocksNothing() {
        val flow = DevicesFlow(CoroutineScope(Dispatchers.Unconfined), devices)
        var done = 0
        flow.unlocked(hasPin = true) { done++ }
        flow.forget()
        flow.unlock()
        flow.unlocked(hasPin = true) { done++ }
        assertEquals(0, done)
    }

    @Test
    fun theWordsAreForgottenAsTheAppIsLeft() {
        toTheDevicesAtStake()
        remote.controller.pause().stop()
        remote.controller.restart().start().resume()
        compose.waitForIdle()
        remote.shows("Les mots tapés ont été oubliés quand vous avez quitté l’app.")
        remote.ok()
        remote.shows("Tapez le mot 1")
        assertEquals(0, devices.takenBack.size)
    }

    /** The answer of the storage comes once they are gone. */
    @Test
    fun whatComesAfterTheAppWasLeftIsNotShown() {
        val gate = CompletableDeferred<Unit>().also { devices.gate = it }
        toTheDevicesAtStake()
        remote.controller.pause().stop()
        remote.controller.restart().start().resume()
        gate.complete(Unit)
        compose.waitForIdle()
        remote.shows("Les mots tapés ont été oubliés")
        remote.focusIsOn("Reprendre le coffre")
    }

    @Test
    fun thePinIsAskedBeforeADeviceIsTakenOut() {
        withPin()
        open()
        goTo("Téléphone")
        remote.ok()
        remote.press(Key.DirectionRight)
        remote.ok()
        assertEquals(emptyList<String>(), devices.removals)
        typePin()
        assertEquals(listOf("b2"), devices.removals)

        // Whoever comes back to the app may be somebody else.
        remote.controller.pause().stop()
        remote.controller.restart().start().resume()
        compose.waitForIdle()
        goTo("Cuisine")
        remote.ok()
        remote.press(Key.DirectionRight)
        remote.ok()
        compose.onNodeWithTag(PIN_FIELD_TAG).assertExists()
        assertEquals(listOf("b2"), devices.removals)
    }

    @Test
    fun thePinIsAskedBeforeADeviceIsLetBackIn() {
        withPin()
        openWith(KeyringIssue(KeyringIssue.Kind.RETURNED, setOf("b2")))
        remote.press(Key.DirectionRight)
        remote.ok()
        compose.onNodeWithTag(PIN_FIELD_TAG).assertExists()
        assertEquals(0, devices.allowed.size)
    }

    @Test
    fun thePinIsAskedBeforeTheWordsAre() {
        withPin()
        openWith(KeyringIssue(KeyringIssue.Kind.UNREADABLE))
        remote.ok()
        typePin()
        remote.shows("Tapez le mot 1")
    }

    @Test
    fun aPinIsAskedOnlyInAHouseholdWithAChild() {
        val parent = ViewerProfile("p1", "Parent", null, hasPin = true)
        val child = ViewerProfile("p2", "Enfant", null, isChild = true, hasPin = true)
        assertNull(lockOfDevices(listOf(parent), parent))
        assertEquals("p1", lockOfDevices(listOf(parent, child), parent))
        assertEquals("p2", lockOfDevices(listOf(parent, child), child))
        assertNull(lockOfDevices(listOf(parent.copy(hasPin = false), child), parent.copy(hasPin = false)))
        assertNull(lockOfDevices(listOf(parent, child), null))
    }
}
