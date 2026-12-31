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
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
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
    private var isShown by mutableStateOf(true)
    private var toStorage = 0
    private var left = 0

    private fun open() = remote.open { if (isShown) DevicesScreen(devices, onStorage = { toStorage++ }, onTop = { left++ }) }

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

    /** Whoever had the phone may have let another device in with it: the user is asked at once, and until there is an answer, wherever the screen was left. */
    @Test
    fun thoseThatTheRemovedOneHadLetInAreAskedAboutUntilTheUserAnswers() {
        open()
        goTo("Téléphone")
        remote.ok()
        remote.press(Key.DirectionRight)
        remote.ok()
        val question = hasText("Ces appareils sont entrés dans le coffre par « Téléphone ».", substring = true)
        compose.onNode(question).assertExists()
        devices.settle()
        compose.waitForIdle()
        remote.focusIsOn("Téléphone")
        compose.onNode(hasText("« Téléphone » n’a plus sa place dans le coffre.")).assertExists()
        compose.onNode(question).assertExists()

        showAgain()
        remote.focusIsOn("Ajouter un appareil")
        remote.showsNot("n’a plus sa place dans le coffre")
        compose.onNode(question).assertExists()
        remote.press(Key.DirectionUp, 2)
        remote.focusIsOn("Cuisine")
        remote.ok()
        remote.shows("Retirer « Cuisine » du coffre ?")
        remote.back()
        remote.press(Key.DirectionUp, 5)
        remote.press(Key.DirectionDown)
        remote.focusIsOn("Les garder")
        remote.ok()
        compose.onNode(question).assertDoesNotExist()
        remote.focusIsOn("Ajouter un appareil")
        showAgain()
        compose.onNode(question).assertDoesNotExist()
    }

    private fun theOneAskedToLeaveLetThisDeviceIn() {
        change { copy(hosts = listOf(FakeHouseholdDevices.PHONE)) }
        open()
        remote.shows(HOST_ASKED)
        remote.focusIsOn("Le garder")
        remote.back()
        showAgain()
        remote.shows(HOST_ASKED)
        remote.focusIsOn("Le garder")
    }

    @Test
    fun theHostAskedToLeaveIsAskedAboutUntilItIsKept() {
        theOneAskedToLeaveLetThisDeviceIn()
        remote.ok()
        remote.showsNot(HOST_ASKED)
        remote.focusIsOn("Ajouter un appareil")
        assertEquals(emptyList<String>(), devices.removals)
    }

    @Test
    fun theHostAskedToLeaveLeavesOnceThatIsSaidAgain() {
        theOneAskedToLeaveLetThisDeviceIn()
        remote.press(Key.DirectionRight)
        remote.focusIsOn("Retirer du coffre")
        remote.ok()
        remote.showsNot(HOST_ASKED)
        assertEquals(listOf("b2"), devices.removals)
    }

    private fun showAgain() {
        for (shown in listOf(false, true)) {
            isShown = shown
            compose.waitForIdle()
        }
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
        // An adult got a PIN since the list was shown.
        devices.isPinNeeded = true
        remote.ok()
        remote.shows("il est demandé avant de laisser revenir un appareil. Recommencez.")
        assertEquals(emptyList<KeyringIssue>(), devices.allowed)
        devices.isPinNeeded = false
        remote.focusIsOn("Oui, le laisser revenir")
        remote.ok()
        remote.showsNot("Recommencez.")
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
        toTheDevicesAtStake(TakenOut("Téléphone", isByThere = true, setOf("b2"), byId = "b2"))
        remote.shows("« Téléphone » perd sa place")
        remote.focusIsOn("Perd sa place")
        assertEquals(0, devices.takenBack.size)
        goOn()
        assertEquals(listOf(FakeWords.WORDS.joinToString(" ") to setOf("b2")), devices.takenBack)
        remote.shows("Vous avez repris le coffre.")
    }

    /** It is in the list as any other, and stays unless the user says otherwise. */
    @Test
    fun aHostAskedToLeaveIsNamedBeforeTheWordsSign() {
        devices.shown.value = devices.shown.value.copy(hosts = listOf(FakeHouseholdDevices.PHONE))
        toTheDevicesAtStake()
        remote.shows("Vous aviez demandé de retirer « Téléphone ».")
        goOn()
        assertEquals(listOf(emptySet<String>()), devices.takenBack.map { it.second })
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

    /** A former try, or a removal that was asked for, had the storage refuse it: that is said as it is kept, once the vault is taken back, and as long as it is so. */
    @Test
    fun aDeviceThatIsKeptWithoutItsAccessIsToBeAddedAgain() {
        val at = listOf(VaultDevice("b2", "Téléphone", "Android"), VaultDevice("c3", "Cuisine", "Fire TV"))
        devices.reading = TakeBackReading.Found(DevicesAtStake("v1", at, DevicesFrom.STORAGE, leaving = setOf("b2"), cut = setOf("b2")))
        toTheDevicesAtStake()
        goTo("Téléphone")
        remote.focusIsOn("Perd sa place")
        remote.showsNot("N’a plus accès au stockage")
        remote.ok()
        remote.focusIsOn("N’a plus accès au stockage : pour synchroniser, il devra être ajouté de nouveau.")
        goOn()
        assertEquals(emptySet<String>(), devices.takenBack.single().second)
        remote.shows("N’ont plus accès au stockage : Téléphone. Pour qu’ils synchronisent, ajoutez-les de nouveau.")
        change { copy(issue = null, cut = setOf("b2")) }
        goTo("Téléphone · Android")
        remote.focusIsOn("N’a plus accès au stockage")
    }

    /** The storage was asked to refuse it and did not answer: nothing says that it has no access any more. */
    @Test
    fun aDeviceThatTheStorageMayRefuseIsSaidToBeInDoubt() {
        val at = listOf(VaultDevice("b2", "Téléphone", "Android"), VaultDevice("c3", "Cuisine", "Fire TV"))
        devices.reading = TakeBackReading.Found(DevicesAtStake("v1", at, DevicesFrom.STORAGE, leaving = setOf("b2"), mayBeCut = setOf("b2")))
        toTheDevicesAtStake()
        goTo("Téléphone")
        remote.ok()
        remote.focusIsOn("N’a peut-être plus accès au stockage : s’il ne synchronise plus, il devra être ajouté de nouveau.")
        goOn()
        remote.shows("N’ont peut-être plus accès au stockage : Téléphone. S’ils ne synchronisent plus, ajoutez-les de nouveau.")
        change { copy(issue = null, mayBeCut = setOf("b2")) }
        goTo("Téléphone · Android")
        remote.focusIsOn("N’a peut-être plus accès au stockage")
        remote.showsNot("N’a plus accès au stockage")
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

    /** The user had taken out the one that let it in, which somebody else did meanwhile: it is not in the list, and its guest stays by an answer alone. */
    @Test
    fun theGuestOfOneThatIsOutMeanwhileIsKeptOnlyOnceThatIsConfirmed() {
        val at = listOf(VaultDevice("c3", "Cuisine", "Fire TV"))
        val members = listOf(FakeHouseholdDevices.TV, FakeHouseholdDevices.PHONE.copy(isActive = false), FakeHouseholdDevices.KITCHEN)
        devices.reading = TakeBackReading.Found(DevicesAtStake("v1", at, DevicesFrom.STORAGE, members = members, leaving = setOf("b2"), cameBy = setOf("c3")))
        toTheDevicesAtStake()
        goTo("Cuisine")
        remote.ok()
        remote.shows("Garder « Cuisine » dans le coffre ?")
        remote.shows("Vous avez retiré l’appareil qui avait ajouté celui-ci.")
        remote.press(Key.DirectionRight)
        remote.ok()
        goOn()
        assertEquals(emptySet<String>() to mapOf("c3" to setOf(Doubt.GUEST)), devices.takenBack.single().second to devices.confirmed)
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

    private companion object {
        const val HOST_ASKED = "Vous aviez demandé de retirer « Téléphone », qui a ajouté cet appareil. Le retirer quand même ?"
    }
}
