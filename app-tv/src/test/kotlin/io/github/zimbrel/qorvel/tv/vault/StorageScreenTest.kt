package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import io.github.zimbrel.qorvel.core.backup.AddedBy
import io.github.zimbrel.qorvel.core.backup.DevicesFrom
import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.vault.JoinReading
import io.github.zimbrel.qorvel.core.vault.Doubt
import io.github.zimbrel.qorvel.core.vault.PlacesChosen
import io.github.zimbrel.qorvel.core.vault.FreshKeys
import io.github.zimbrel.qorvel.core.vault.PutOutcome
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.core.vault.SeenDevices
import io.github.zimbrel.qorvel.core.vault.ShortCodes
import io.github.zimbrel.qorvel.core.vault.TakenOut
import io.github.zimbrel.qorvel.core.vault.VaultMember
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.core.vault.WordsFault
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_code_over
import io.github.zimbrel.qorvel.resources.vault_code_spoiled
import io.github.zimbrel.qorvel.resources.vault_keys_not_kept
import io.github.zimbrel.qorvel.resources.vault_shown_nobody
import io.github.zimbrel.qorvel.resources.vault_shown_used
import io.github.zimbrel.qorvel.resources.vault_storage_no_answer
import io.github.zimbrel.qorvel.resources.vault_storage_unknown_words
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import java.io.IOException
import kotlin.math.abs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.compose.resources.StringResource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A storage connected or joined with the keys of the remote alone, but for what the keyboard of the device types. Its words and its code open nothing. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-land-television-xhdpi")
class StorageScreenTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val remote = RemoteRobot(compose)
    private val restores = FakeRestores().apply { from = DevicesFrom.STORAGE }
    private var isShown by mutableStateOf(true)
    private var used by mutableStateOf<UsedStorage?>(null)
    private var changed = 0
    private var left = 0
    private val vault get() = restores.vaults.last()

    /** What each connection gives, then that it is done. */
    private var puts = listOf<PutOutcome>()
    private val connections = mutableListOf<List<String>>()

    /** Those of the vault with this one, and those that each connection took out. Nothing is sent before they were shown. */
    private var others = listOf<VaultDevice>()
    private val takenOut = mutableListOf<Set<String>>()
    private var members = listOf<VaultMember>()

    private fun devices() = SeenDevices("v1", "${others.size}", VaultDevice("a1", "Salon", "Android TV"), others, members)
    private val findings = mutableListOf<Pair<String, Boolean>>()
    private val typed = mutableListOf<Triple<String, String, Boolean>>()

    /** Why each short code led nowhere, before one leads to [met]. */
    private var meetings = listOf<StringResource>()
    private var met: Other? = null

    /** The QR codes that were shown, or why there is none. */
    private val codes = mutableListOf<Pair<FakeQrToRead, Boolean>>()
    private val shown get() = codes.last().first
    private var noCode: StringResource? = null

    private inner class Other(override val origin: String) : OtherDevice {
        override val code = "042917"
        override val asksUser = true
        var why: StringResource? = null
        var isBroken = false
        var isJoined = false
        var isRefused = false
        var isClosed = false

        override suspend fun join(): StringResource? {
            restores.gate?.await()
            if (isBroken) throw IllegalStateException("fictive")
            isJoined = why == null
            return why
        }

        override suspend fun refuse() {
            isRefused = true
        }

        override fun close() {
            isClosed = true
        }
    }

    private val hosts = MutableStateFlow(emptyList<VaultMember>())
    private val settled = mutableListOf<Pair<String, Boolean>>()
    private val storages = object : Storages {
        override val hosts = this@StorageScreenTest.hosts

        override suspend fun settleHost(host: String, isToLeave: Boolean) {
            settled += host to isToLeave
            this@StorageScreenTest.hosts.value = emptyList()
        }

        override suspend fun connect(origin: String, code: String, words: String, seen: SeenDevices?, without: Set<String>): PutOutcome {
            if (others.isNotEmpty() && seen != devices()) return PutOutcome.DevicesToSee(devices())
            takenOut += without
            connections += listOf(origin, code, words)
            restores.gate?.await()
            return puts.getOrElse(connections.size - 1) { PutOutcome.Done }
        }

        override suspend fun connect(origin: String, code: String, keys: FreshKeys): PutOutcome = error("nothing was made here")

        override suspend fun find(origin: String, words: String, isInPlace: Boolean): FoundReading {
            findings += origin to isInPlace
            return restores.read(origin, words)
        }

        override suspend fun meet(origin: String, code: String, isInPlace: Boolean): Meeting {
            typed += Triple(origin, code, isInPlace)
            restores.gate?.await()
            return meetings.getOrNull(typed.size - 1)?.let(Meeting::Refused) ?: Meeting.Met(Other(origin).also { met = it })
        }

        override suspend fun originOf(qrCode: String): CodeOrigin = error("a TV has no camera")

        override suspend fun scan(qrCode: String, isInPlace: Boolean): Meeting = error("a TV has no camera")

        override suspend fun showCode(isInPlace: Boolean): CodeShowing {
            noCode?.let { return CodeShowing.Refused(it) }
            return CodeShowing.Shown(FakeQrToRead("QORVEL:FICTIVE-${codes.size}").also { codes += it to isInPlace })
        }
    }

    private fun open(state: VaultState) = remote.open { if (isShown) StorageScreen(state, used, storages, onChanged = { changed++ }, onTop = { left++ }) }

    private fun type(text: String) {
        compose.onNode(isFocused() and hasSetTextAction()).performTextInput(text)
        compose.waitForIdle()
    }

    /** Past the QR code, which needs a phone. */
    private fun leaveTheCode() {
        remote.press(Key.DirectionDown, 2)
        remote.ok()
    }

    private fun words() = FakeWords.WORDS.forEach(remote::word)

    private fun toTheWordsToConnect() {
        open(VaultState.OPEN)
        remote.focusIsOn("Connecter un stockage")
        remote.ok()
        type("Coffre.example.org/")
        remote.press(Key.DirectionDown)
        type("fictive-code")
        remote.press(Key.DirectionDown)
        remote.focusIsOn("Continuer")
        remote.ok()
        remote.shows("Tapez le mot 1")
    }

    private fun toTheDevices(state: VaultState = VaultState.NONE) {
        open(state)
        remote.focusIsOn("Rejoindre mon coffre")
        remote.ok()
        leaveTheCode()
        type("coffre.example.org")
        remote.press(Key.DirectionDown)
        remote.press(Key.DirectionRight)
        remote.ok()
        words()
        remote.shows("Les appareils de ce coffre")
    }

    /** On the characters, eight in a row, from A where the remote is as they come. */
    private fun shortCode(code: String) {
        var at = 0
        for (character in code) {
            val to = ShortCodes.CHARACTERS.indexOf(character)
            remote.press(if (to % 8 > at % 8) Key.DirectionRight else Key.DirectionLeft, abs(to % 8 - at % 8))
            remote.press(if (to / 8 > at / 8) Key.DirectionDown else Key.DirectionUp, abs(to / 8 - at / 8))
            remote.focusIsOn("$character")
            remote.ok()
            at = to
        }
    }

    private fun toTheShortCode(state: VaultState = VaultState.NONE) {
        open(state)
        remote.ok()
        leaveTheCode()
        type("coffre.example.org")
        remote.press(Key.DirectionDown)
        remote.focusIsOn("Avec le code court d’un autre appareil")
        remote.ok()
        remote.shows("Tapez le code court affiché")
    }

    private fun join() {
        remote.press(Key.DirectionDown, 2)
        remote.focusIsOn("Rejoindre le coffre")
        remote.ok()
    }

    private fun leaveTheApp() {
        remote.controller.pause().stop()
        remote.controller.restart().start().resume()
        compose.waitForIdle()
    }

    private fun hostAskedToLeave() {
        used = UsedStorage("https://coffre.example.org", SyncState.UP_TO_DATE)
        hosts.value = listOf(VaultMember("b2", "Chambre", "Fire TV", isActive = true, isThisOne = false, addedBy = null))
        open(VaultState.OPEN)
        remote.shows("Vous aviez demandé de retirer « Chambre », qui a ajouté cet appareil. Le retirer quand même ?")
        remote.focusIsOn("Le garder")
    }

    @Test
    fun theHostAskedToLeaveIsKept() {
        hostAskedToLeave()
        remote.ok()
        assertEquals(listOf("b2" to false), settled)
        remote.showsNot("Vous aviez demandé")
        remote.shows("Cet appareil se synchronise par coffre.example.org")
        remote.focusIsOn("Fermer")
    }

    @Test
    fun theHostAskedToLeaveIsTakenOutOnceThatIsSaidAgain() {
        hostAskedToLeave()
        remote.press(Key.DirectionRight)
        remote.focusIsOn("Retirer du coffre")
        remote.ok()
        assertEquals(listOf("b2" to true), settled)
        remote.shows("Retrait demandé.")
    }

    /** What the devices disagree about is settled first: an answer would be about a vault that is not the one there. */
    @Test
    fun theHostIsNotAskedAboutAsLongAsTheDevicesDisagree() {
        hostAskedToLeave()
        used = UsedStorage("https://coffre.example.org", SyncState.KEYRING_BEHIND)
        compose.waitForIdle()
        remote.showsNot("Vous aviez demandé")
        remote.focusIsOn("Fermer")
        used = UsedStorage("https://coffre.example.org", SyncState.UP_TO_DATE)
        compose.waitForIdle()
        remote.focusIsOn("Le garder")
    }

    @Test
    fun aVaultGoesOnAStorage() {
        toTheWordsToConnect()
        words()
        assertEquals(listOf(listOf("https://coffre.example.org", "fictive-code", FakeWords.WORDS.joinToString(" "))), connections)
        assertEquals(1, changed)
        remote.shows("Cet appareil se synchronise par coffre.example.org")
        remote.back()
        assertEquals(1, left)
    }

    private fun toTheDevicesBeforeConnecting() {
        others = listOf(VaultDevice("b2", "Chambre", "Fire TV"), VaultDevice("c3", "Bureau", "Android TV"))
        lookBeforeConnecting()
        remote.shows("Salon · Android TV")
        remote.focusIsOn("Chambre")
        assertEquals("nothing is sent before they were looked at", emptyList<List<String>>(), connections)
    }

    private fun lookBeforeConnecting() {
        toTheWordsToConnect()
        words()
        remote.shows("Les appareils de ce coffre")
    }

    private fun connect() {
        remote.press(Key.DirectionDown, 2)
        remote.focusIsOn("Connecter un stockage")
        remote.ok()
    }

    /** What the words sign is believed everywhere: one that was stolen would keep its place. */
    @Test
    fun theOtherDevicesAreShownBeforeAVaultGoesOnAStorage() {
        toTheDevicesBeforeConnecting()
        remote.focusIsOn("Garde sa place")
        remote.ok()
        remote.focusIsOn("Perd sa place")
        connect()
        assertEquals(1, connections.size)
        assertEquals(listOf(setOf("b2")), takenOut)
        assertEquals(1, changed)
        remote.shows("Cet appareil se synchronise par coffre.example.org")
    }

    @Test
    fun backFromTheOtherDevicesSendsNothing() {
        toTheDevicesBeforeConnecting()
        remote.back()
        remote.focusIsOn("Coffre.example.org")
        assertEquals(emptyList<List<String>>(), connections)
        assertEquals(0, changed)
        assertEquals(0, left)
    }

    @Test
    fun theWordsAreGoneOnceTheAppIsLeftBeforeTheOtherDevices() {
        toTheDevicesBeforeConnecting()
        leaveTheApp()
        remote.showsNot("Les appareils de ce coffre")
        remote.shows("Les mots tapés ont été oubliés")
        assertEquals(emptyList<List<String>>(), connections)
    }

    @Test
    fun aDeviceToTakeOutIsStillSoOnceNoStorageAnswered() {
        puts = listOf(PutOutcome.NoAnswer)
        toTheDevicesBeforeConnecting()
        remote.ok()
        connect()
        remote.shows("pas répondu comme prévu")
        remote.press(Key.DirectionDown, 2)
        remote.focusIsOn("Continuer")
        remote.ok()
        remote.focusIsOn("Chambre")
        remote.focusIsOn("Perd sa place")
        connect()
        assertEquals(listOf(setOf("b2"), setOf("b2")), takenOut)
        assertEquals(1, changed)
    }

    /** Another device let one in, or left, while the user was looking. */
    @Test
    fun devicesThatChangedMeanwhileAreShownAgain() {
        toTheDevicesBeforeConnecting()
        remote.ok()
        others = others + VaultDevice("d4", "Cuisine", "Fire TV")
        connect()
        remote.shows("Cuisine · Fire TV")
        remote.focusIsOn("Chambre")
        remote.focusIsOn("Perd sa place")
        assertEquals(emptyList<List<String>>(), connections)
    }

    @Test
    fun aNewDeviceJoinsWithAnAddressAndItsWords() {
        toTheDevices()
        assertEquals(listOf("https://coffre.example.org" to false), findings)
        remote.shows("Salon · Android TV")
        assertEquals("nothing is written before the devices were looked at", null, vault.without)
        remote.ok()
        join()
        assertEquals(setOf("a1"), vault.without)
        assertFalse(vault.isInPlace)
        assertTrue(vault.isClosed)
        assertEquals(1, changed)
        remote.shows("Cet appareil se synchronise par coffre.example.org")
    }

    /** Adding a device is not to put the whole household out. */
    @Test
    fun theDevicesOfAStorageKeepTheirPlaceUnlessTheyAreTakenOut() {
        toTheDevices()
        remote.focusIsOn("Garde sa place")
        join()
        assertEquals(emptySet<String>(), vault.without)
    }

    /** This device knew that it was taken out, and the storage shows it again: it is named, and kept only once that is confirmed. */
    private fun toADeviceThatComesBack() {
        restores.returning = setOf("a1")
        restores.isUnlikeHeld = true
        toTheDevices()
        remote.shows("Le stockage ne montre pas ce que cet appareil savait du coffre. Vérifiez chaque appareil de la liste.")
        remote.shows("Déjà retiré de ce coffre, et de nouveau dans la liste : Salon.")
        remote.focusIsOn("Salon")
        remote.focusIsOn("Perd sa place")
        remote.focusIsOn("Déjà retiré de ce coffre")
    }

    @Test
    fun aDeviceThatWasTakenOutDoesNotComeBackWithTheStorage() {
        toADeviceThatComesBack()
        join()
        assertEquals(setOf("a1"), vault.without)
    }

    @Test
    fun aDeviceThatWasTakenOutIsKeptOnlyOnceThatIsConfirmedByItsName() {
        toADeviceThatComesBack()
        for (leave in listOf({ remote.ok() }, { remote.back() })) {
            remote.ok()
            remote.shows("Garder « Salon » dans le coffre ?")
            remote.shows("S’il a été perdu ou volé")
            remote.focusIsOn("Non, il perd sa place")
            leave()
            remote.focusIsOn("Salon")
            remote.focusIsOn("Perd sa place")
        }
        remote.ok()
        remote.press(Key.DirectionRight)
        remote.focusIsOn("Oui, il garde sa place")
        remote.ok()
        remote.focusIsOn("Salon")
        remote.focusIsOn("Garde sa place")
        join()
        assertEquals(emptySet<String>(), vault.without)
    }

    /** A former try had the storage refuse it: that is said as it is kept, and once this device has joined. */
    @Test
    fun aDeviceThatIsKeptWithoutItsAccessIsToBeAddedAgain() {
        restores.cut = setOf("a1")
        toTheDevices()
        remote.focusIsOn("N’a plus accès au stockage")
        join()
        remote.shows("N’ont plus accès au stockage : Salon.")
    }

    /** The user took out the one that had let it in, whoever did so in the end. */
    @Test
    fun oneThatCameByADeviceTakenOutIsKeptOnlyOnceThatIsConfirmedByItsName() {
        restores.members = listOf("z9" to null, "a1" to "z9", "b2" to "z9").map { (id, by) -> VaultMember(id, id, "tv", isActive = by != null, isThisOne = false, addedBy = by) }
        restores.formerChoice = PlacesChosen("v1", setOf("z9"), setOf("z9"))
        restores.cameBy = setOf("a1", "b2")
        toTheDevices()
        remote.focusIsOn("Salon")
        remote.focusIsOn("Perd sa place")
        remote.focusIsOn("Ajouté, directement ou non, par un appareil retiré")
        remote.ok()
        remote.shows("Garder « Salon » dans le coffre ?")
        remote.shows("Vous avez retiré l’appareil qui avait ajouté celui-ci.")
        remote.focusIsOn("Non, il perd sa place")
        remote.press(Key.DirectionRight)
        remote.ok()
        remote.focusIsOn("Garde sa place")
        join()
        assertEquals("the other one was not answered for", setOf("b2"), vault.without)
    }

    /** Whoever has the one that is taken out may have let the others in, even by way of one another. */
    @Test
    fun oneThatIsTakenOutTakesAlongAllThatItLetIn() {
        restores.chain()
        toTheDevices()
        remote.ok()
        for (name in listOf("Chambre", "Bureau")) {
            remote.press(Key.DirectionDown)
            remote.focusIsOn(name)
            remote.focusIsOn("Perd sa place")
            remote.focusIsOn(GUEST)
        }

        // Thought better of: they come back with it.
        remote.press(Key.DirectionUp, times = 2)
        remote.ok()
        for (name in listOf("Salon", "Chambre", "Bureau")) {
            remote.focusIsOn(name)
            remote.focusIsOn("Garde sa place")
            compose.onNode(isFocused()).assert(hasText(GUEST).not())
            remote.press(Key.DirectionDown)
        }
        remote.focusIsOn("Rejoindre le coffre")
        remote.ok()
        assertEquals(emptySet<String>(), vault.without)
    }

    @Test
    fun oneThatIsKeptByItsNameStaysWhateverBecomesOfTheOneThatLetItIn() {
        restores.chain()
        toTheDevices()
        remote.ok()
        remote.press(Key.DirectionDown)
        remote.ok()
        remote.shows("Garder « Chambre » dans le coffre ?")
        remote.shows("Vous avez retiré l’appareil qui avait ajouté celui-ci.")
        remote.press(Key.DirectionRight)
        remote.ok()
        remote.focusIsOn("Garde sa place")
        remote.press(Key.DirectionUp)
        remote.ok()
        remote.ok()
        remote.press(Key.DirectionDown)
        remote.focusIsOn("Garde sa place")
        remote.press(Key.DirectionDown)
        remote.focusIsOn("Perd sa place")
        remote.press(Key.DirectionDown)
        remote.focusIsOn("Rejoindre le coffre")
        remote.ok()
        assertEquals(setOf("a1", "c3") to mapOf("b2" to setOf(Doubt.GUEST)), vault.without to vault.confirmed)
    }

    /** The same before the vault of this device goes on a storage, once more when that came to nothing. */
    @Test
    fun oneThatIsTakenOutBeforeConnectingTakesAlongAllThatItLetIn() {
        restores.chain()
        members = restores.members + VaultMember("tv", "tv", "tv", isActive = true, isThisOne = true, addedBy = null)
        others = restores.devices
        puts = listOf(PutOutcome.NoAnswer)
        lookBeforeConnecting()
        remote.focusIsOn("Salon")
        remote.ok()
        remote.press(Key.DirectionDown)
        remote.focusIsOn(GUEST)
        remote.ok()
        remote.press(Key.DirectionRight)
        remote.ok()
        connect()
        assertEquals(setOf("a1", "c3"), takenOut.last())

        // Another one came by it meanwhile, and somebody else took it out.
        val late = VaultDevice("d4", "Garage", "Android TV", AddedBy.Device("Salon"))
        members = members.map { if (it.id == "a1") it.copy(isActive = false) else it } + VaultMember("d4", "d4", "tv", isActive = true, isThisOne = false, addedBy = "a1")
        others = restores.devices.drop(1) + late
        remote.shows("pas répondu comme prévu")
        remote.press(Key.DirectionDown, 2)
        remote.focusIsOn("Continuer")
        remote.ok()
        remote.focusIsOn("Chambre")
        remote.focusIsOn("Garde sa place")
        remote.press(Key.DirectionDown, times = 2)
        remote.focusIsOn("Garage")
        remote.focusIsOn("Perd sa place")
        remote.focusIsOn(GUEST)
        remote.press(Key.DirectionDown)
        remote.ok()
        assertEquals(setOf("c3", "d4"), takenOut.last())
    }

    @Test
    fun whoLetEachDeviceInIsSaidWhenItIsKnown() {
        restores.devices += VaultDevice("c3", "Bureau", "Android TV")
        toTheDevices()
        remote.focusIsOn("Ajouté avec les 24 mots")
        remote.press(Key.DirectionDown)
        remote.focusIsOn("Ajouté par « Salon »")
        remote.press(Key.DirectionDown)
        remote.focusIsOn("Bureau")
        compose.onNode(isFocused()).assert(hasText("Ajouté", substring = true).not())
    }

    /** The one that took this device out, with the one that it let in: why, and how to keep them, is said. */
    @Test
    fun whoeverTookThisDeviceOutIsKeptOnlyOnceThatIsConfirmedByItsName() {
        restores.takenOut = TakenOut("Salon", isByThere = true, setOf("a1", "b2"), byId = "a1")
        toTheDevices()
        remote.shows("« Salon » perd sa place, comme les appareils qu’il a ajoutés, car il a retiré cet appareil du coffre : pour en garder un, choisissez-le dans la liste.")
        remote.focusIsOn("Salon")
        remote.focusIsOn("Perd sa place")
        remote.ok()
        remote.shows("Garder « Salon » dans le coffre ?")
        remote.shows("Cet appareil a retiré le vôtre du coffre.")
        remote.focusIsOn("Non, il perd sa place")
        remote.press(Key.DirectionRight)
        remote.ok()
        remote.focusIsOn("Garde sa place")
        join()
        assertEquals("the one it let in is still to be confirmed", setOf("b2"), vault.without)
    }

    /** Nobody is said to lose a place that it keeps. */
    @Test
    fun whoeverTookThisDeviceOutIsSaidToLoseItsPlaceAsLongAsItDoes() {
        restores.takenOut = TakenOut("Salon", isByThere = true, setOf("a1", "b2"), byId = "a1")
        toTheDevices()
        remote.shows("« Salon » perd sa place, comme les appareils qu’il a ajoutés")
        fun keep() {
            remote.ok()
            remote.press(Key.DirectionRight)
            remote.ok()
            remote.focusIsOn("Garde sa place")
        }
        keep()
        remote.shows("Les appareils ajoutés par « Salon » perdent leur place")
        remote.showsNot("« Salon » perd sa place")
        remote.press(Key.DirectionDown)
        keep()
        remote.shows("« Salon » a retiré cet appareil du coffre.")
        remote.showsNot("Les appareils ajoutés par « Salon » perdent leur place")
    }

    /** All that is doubted of it, as the answer is for good. */
    @Test
    fun allThatIsDoubtedOfADeviceIsToldBeforeItIsKept() {
        restores.returning = setOf("a1")
        restores.takenOut = TakenOut("Salon", isByThere = true, setOf("a1", "b2"), byId = "a1")
        toTheDevices()
        remote.ok()
        remote.shows("Cet appareil en a déjà été retiré.")
        remote.shows("Cet appareil a retiré le vôtre du coffre.")
    }

    /** It was kept as one that whoever took this device out had let in: that it did so itself is news. */
    @Test
    fun aDeviceThatWasKeptForAnotherReasonIsAskedAboutAgainBeforeAnythingGoesOn() {
        restores.takenOut = TakenOut("Salon", isByThere = true, setOf("a1", "b2"), byId = "a1")
        restores.formerChoice = PlacesChosen("v1", setOf("a1", "b2"), emptySet(), confirmed = mapOf("a1" to setOf(Doubt.SUSPECT), "b2" to setOf(Doubt.SUSPECT)))
        toTheDevices()
        remote.focusIsOn("Salon")
        remote.focusIsOn("Garde sa place")
        join()
        remote.shows("Garder « Salon » dans le coffre ?")
        remote.shows("Cet appareil a retiré le vôtre du coffre.")
        remote.showsNot("a été ajouté par celui")
        remote.press(Key.DirectionRight)
        remote.ok()
        join()
        assertEquals(emptySet<String>() to setOf(Doubt.REMOVER), vault.without to vault.confirmed?.get("a1"))
    }

    @Test
    fun whoeverTookThisDeviceOutAndIsOutSinceIsNamedToo() {
        restores.takenOut = TakenOut("Bureau", isByThere = false, setOf("b2"))
        toTheDevices()
        remote.shows("Les appareils ajoutés par « Bureau » perdent leur place, car il a retiré cet appareil du coffre")
        remote.focusIsOn("Garde sa place")
        join()
        assertEquals(setOf("b2"), vault.without)
    }

    @Test
    fun whoeverTookThisDeviceOutAndLeftNobodyIsNamedAlone() {
        restores.takenOut = TakenOut("Bureau", isByThere = false, emptySet())
        toTheDevices()
        remote.shows("« Bureau » a retiré cet appareil du coffre.")
        join()
        assertEquals(emptySet<String>(), vault.without)
    }

    /** « Salon » may be in the wrong hands, or have had a guest that was: it is not set aside unasked, and nothing goes on before the answer. */
    @Test
    fun whoeverLetInTheOneThatTookThisDeviceOutIsAskedAboutBeforeAnythingGoesOn() {
        restores.takenOut = TakenOut("Bureau", isByThere = false, emptySet(), AddedBy.Device("Salon"), listOf("a1"))
        toTheDevices()
        remote.shows("« Bureau » a retiré cet appareil du coffre. « Bureau » avait été ajouté par « Salon ».")
        remote.focusIsOn("Garde sa place")
        join()
        remote.shows("Garder « Salon » dans le coffre ?")
        remote.shows("Cet appareil a ajouté celui qui a retiré le vôtre du coffre.")
        remote.focusIsOn("Non, il perd sa place")
        assertEquals("nothing went on", null, restores.vaults.last().without)
        remote.back()
        remote.focusIsOn("Salon")
        join()
        remote.focusIsOn("Non, il perd sa place")
        remote.press(Key.DirectionRight)
        remote.ok()
        remote.focusIsOn("Garde sa place")
        join()
        assertEquals("not asked again", emptySet<String>(), restores.vaults.last().without)
    }

    /** « Salon » let « Chambre » in, which let in the one that did it: the first may have used the second, whatever is said of that one. */
    /** Whoever chose its name may have taken that of another one. */
    @Test
    fun theQuestionTellsApartTwoDevicesOfTheSameName() {
        restores.devices = listOf(VaultDevice("a1", "Salon", "Android TV", AddedBy.Words), VaultDevice("b2", "salon ", "Fire TV", AddedBy.Device("Chambre")), VaultDevice("c3", "Chambre", "Android", AddedBy.Words))
        restores.takenOut = TakenOut("Bureau", isByThere = false, emptySet(), AddedBy.Device("salon "), listOf("b2", "c3"))
        toTheDevices()
        remote.press(Key.DirectionDown, 3)
        remote.focusIsOn("Rejoindre le coffre")
        remote.ok()
        remote.shows("Fire TV · Ajouté par « Chambre »")
        remote.shows("Un autre appareil de la liste porte le même nom.")
        remote.ok()
        remote.shows("Android · Ajouté avec les 24 mots")
        compose.onNode(hasText("porte le même nom", substring = true)).assertDoesNotExist()
    }

    @Test
    fun eachOneOnTheWayUpIsAskedAboutAfterAYes() = askedInTurn(isKept = true)

    @Test
    fun eachOneOnTheWayUpIsAskedAboutAfterANo() = askedInTurn(isKept = false)

    private fun askedInTurn(isKept: Boolean) {
        restores.takenOut = TakenOut("Bureau", isByThere = false, emptySet(), AddedBy.Device("Chambre"), listOf("b2", "a1"))
        toTheDevices()
        join()
        remote.shows("Garder « Chambre » dans le coffre ?")
        remote.focusIsOn("Non, il perd sa place")
        if (isKept) remote.press(Key.DirectionRight)
        remote.ok()
        remote.shows("Garder « Salon » dans le coffre ?")
        remote.focusIsOn("Non, il perd sa place")
        remote.back()
        remote.focusIsOn("Salon")
        join()
        remote.shows("Garder « Salon » dans le coffre ?")
        assertEquals("nothing went on", null, vault.without)
        remote.ok()
        remote.focusIsOn("Perd sa place")
        join()
        assertEquals(if (isKept) setOf("a1") else setOf("a1", "b2"), vault.without)
    }

    @Test
    fun whoeverLetInTheOneThatTookThisDeviceOutLosesItsPlaceByANo() {
        restores.takenOut = TakenOut("Bureau", isByThere = false, emptySet(), AddedBy.Device("Salon"), listOf("a1"))
        toTheDevices()
        join()
        remote.focusIsOn("Non, il perd sa place")
        remote.ok()
        remote.focusIsOn("Salon")
        remote.focusIsOn("Perd sa place")
        join()
        assertEquals(setOf("a1"), restores.vaults.last().without)
    }

    @Test
    fun howTheOneThatTookThisDeviceOutCameIsSaidInEachCase() {
        restores.takenOut = TakenOut("Salon", isByThere = true, setOf("a1", "b2"), AddedBy.Words, byId = "a1")
        toTheDevices()
        remote.shows("choisissez-le dans la liste. « Salon » avait été ajouté avec les 24 mots.")
    }

    @Test
    fun howTheOneThatIsOutSinceCameIsSaidToo() {
        restores.takenOut = TakenOut("Bureau", isByThere = false, setOf("b2"), AddedBy.Device("Salon"), listOf("a1"))
        toTheDevices()
        remote.shows("« Bureau » avait été ajouté par « Salon ».")
    }

    /** Past what nobody reads the user answers for it as for the others, and confirms it. */
    @Test
    fun whoeverTookThisDeviceOutOfASpoiledStorageIsAnsweredForAndConfirmed() {
        restores.takenOut = TakenOut("Chambre", isByThere = true, setOf("b2"))
        toASpoiledStorage()
        assertAnswers("Chambre · Fire TV", null)
        remote.press(Key.DirectionDown)
        remote.press(Key.DirectionRight)
        remote.ok()
        remote.shows("Garder « Chambre » dans le coffre ?")
        remote.focusIsOn("Non, il perd sa place")
    }

    private fun toASpoiledStorage() {
        restores.from = DevicesFrom.SPOILED_STORAGE
        restores.isEndUnreadable = true
        toTheDevices()
    }

    /** The remote is on the first answer for the first device, and goes down to the button that goes on. */
    private fun joinASpoiledOne() {
        remote.press(Key.DirectionDown, 2)
        remote.focusIsOn("Rejoindre le coffre")
        remote.ok()
    }

    /** Nothing tells which device tampered with it: the user answers for each of them, by one of two choices that are both to be read. */
    @Test
    fun theDevicesOfASpoiledStorageAreAnsweredForOneByOne() {
        toASpoiledStorage()
        remote.shows("Ce qui a été déposé en dernier sur le stockage est illisible")
        remote.shows("ne gardez que ceux que vous avez en main")
        // An answer given by mistake is to keep nobody in.
        remote.focusIsOn("Perd sa place")
        assertAnswers("Salon · Android TV", null)
        assertAnswers("Chambre · Fire TV", null)
        joinASpoiledOne()
        remote.shows("Répondez d’abord pour chaque appareil")
        assertEquals("nothing is written before the last answer", null, vault.without)
        remote.press(Key.DirectionUp)
        remote.press(Key.DirectionRight)
        remote.focusIsOn("Garde sa place")
        remote.ok()
        assertAnswers("Chambre · Fire TV", "Garde sa place")
        assertAnswers("Salon · Android TV", null)
        remote.press(Key.DirectionDown)
        remote.ok()
        assertEquals("one is still to answer for", null, vault.without)
        remote.press(Key.DirectionUp, 2)
        remote.focusIsOn("Perd sa place")
        remote.ok()
        assertAnswers("Salon · Android TV", "Perd sa place")
        remote.showsNot("Répondez d’abord pour chaque appareil")
        joinASpoiledOne()
        assertEquals(setOf("a1"), vault.without)
        assertEquals(1, changed)
    }

    /** In German, where it takes the most room, with all that can be said. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun whatTheDevicesAreAskedAboutForIsSeenWholeInLargerTexts() {
        restores.returning = setOf("a1")
        restores.isUnlikeHeld = true
        toTheAnswersInLargerTexts()
        remote.focusIsOn("Verliert seinen Platz")
        assertSeenWhole("Die Geräte dieses Tresors")
        assertSeenWhole("Was zuletzt auf dem Sync-Speicher abgelegt wurde")
        assertSeenWhole("Salon · Android TV")
        remote.press(Key.DirectionDown, 2)
        remote.focusIsOn("Dem Tresor beitreten")
        assertSeenWhole("Die Geräte dieses Tresors")
    }

    /** Nobody is taken out without a word of why. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun whoeverTookThisDeviceOutIsSeenWholeInLargerTexts() {
        restores.takenOut = TakenOut("Salon", isByThere = true, setOf("a1", "b2"), byId = "a1")
        toTheAnswersInLargerTexts()
        assertSeenWhole("weil es dieses Gerät aus dem Tresor entfernt hat")
        assertSeenWhole("Salon · Android TV")
    }

    private fun toTheAnswersInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        restores.from = DevicesFrom.SPOILED_STORAGE
        restores.isEndUnreadable = true
        remote.open { InterfaceLanguage("de") { StorageScreen(VaultState.NONE, used, storages, onChanged = {}, onTop = {}) } }
        remote.ok()
        leaveTheCode()
        type("coffre.example.org")
        remote.press(Key.DirectionDown, 2)
        remote.ok()
        words()
    }

    private fun assertSeenWhole(text: String) {
        val node = compose.onNode(hasText(text, substring = true))
        assertEquals("$text is cut", node.getUnclippedBoundsInRoot(), node.getBoundsInRoot())
    }

    /** Which answer is chosen for [device], heard as well as seen. */
    private fun assertAnswers(device: String, chosen: String?) {
        for (answer in listOf("Garde sa place", "Perd sa place")) {
            val node = compose.onNode(hasContentDescription("$device, $answer"))
            if (answer == chosen) node.assertIsSelected().assert(hasText("✓ $answer")) else node.assertIsNotSelected().assert(hasText(answer))
        }
    }

    @Test
    fun aDeviceThatWasTakenOutOfASpoiledStorageIsNamedAndConfirmedToo() {
        restores.returning = setOf("b2")
        restores.isUnlikeHeld = true
        toASpoiledStorage()
        remote.shows("de nouveau dans la liste : Chambre.")
        remote.press(Key.DirectionDown)
        remote.press(Key.DirectionRight)
        remote.ok()
        remote.shows("Garder « Chambre » dans le coffre ?")
        assertEquals(null, vault.without)
        remote.press(Key.DirectionRight)
        remote.ok()
        assertAnswers("Chambre · Fire TV", "Garde sa place")
        assertAnswers("Salon · Android TV", null)
    }

    /** What was answered before a failure is not asked again of those that leave. */
    @Test
    fun aDeviceOfASpoiledStorageThatWasTakenOutIsStillSoAfterAFailure() {
        toASpoiledStorage()
        remote.ok()
        remote.press(Key.DirectionDown)
        remote.press(Key.DirectionRight)
        remote.ok()
        restores.isBroken = true
        remote.press(Key.DirectionDown)
        remote.ok()
        remote.shows("L’opération n’a pas abouti")
        restores.isBroken = false
        remote.press(Key.DirectionDown)
        remote.press(Key.DirectionRight)
        remote.ok()
        assertAnswers("Salon · Android TV", "Perd sa place")
        assertAnswers("Chambre · Fire TV", null)
    }

    /** Its answers were for the devices that were shown then. */
    @Test
    fun whatWasAnsweredIsAskedAgainOnceTheDevicesOfASpoiledStorageChanged() {
        restores.formerChoice = PlacesChosen("v1", setOf("a1", "b2"), setOf("a1"))
        toASpoiledStorage()
        assertAnswers("Salon · Android TV", "Perd sa place")
        remote.back()
        restores.devices += VaultDevice("c3", "Bureau", "Android TV")
        remote.press(Key.DirectionDown)
        remote.press(Key.DirectionRight)
        remote.ok()
        assertAnswers("Salon · Android TV", null)
        assertAnswers("Bureau · Android TV", null)
    }

    /** The words that are typed find it, by the same app or a former launch of it: it may have the same devices. */
    @Test
    fun whatWasChosenForAVaultIsNotForAnotherOne() {
        toTheDevices()
        remote.ok()
        restores.isBroken = true
        join()
        remote.shows("L’opération n’a pas abouti")
        restores.isBroken = false
        restores.vault = "v2"
        restores.formerChoice = PlacesChosen("v1", setOf("a1", "b2"), setOf("a1"))
        remote.press(Key.DirectionDown)
        remote.press(Key.DirectionRight)
        remote.ok()
        remote.focusIsOn("Salon")
        remote.focusIsOn("Garde sa place")
    }

    private fun toTheRefusalOf(reading: JoinReading) {
        restores.refusals = listOf(checkNotNull(reading.asRefusal()))
        open(VaultState.NONE)
        remote.ok()
        leaveTheCode()
        type("coffre.example.org")
        remote.press(Key.DirectionDown)
        remote.press(Key.DirectionRight)
        remote.ok()
        words()
    }

    /** The words are good: they stay, for once the app is up to date. */
    @Test
    fun aVaultThatALaterVersionWroteAsksForAnUpdate() {
        toTheRefusalOf(JoinReading.NewerFormat)
        remote.shows("Une version plus récente de QorveL a écrit ce coffre. Mettez l’app à jour, puis recommencez.")
        remote.press(Key.DirectionDown)
        remote.press(Key.DirectionRight)
        remote.ok()
        remote.shows("Les appareils de ce coffre")
        assertEquals("the same ones, not typed again", 1, restores.readings.map { it.second }.toSet().size)
    }

    /** The words are not the ones any more: others are typed, at the same address. */
    @Test
    fun wordsThatChangedSinceAreToldAndTypedAnew() {
        toTheRefusalOf(JoinReading.FormerWords)
        remote.shows("Les 24 mots de ce coffre ont changé. Tapez les nouveaux.")
        remote.shows("Remettez-y une copie plus récente, ou mettez le coffre sur un autre stockage.")
        remote.press(Key.DirectionDown)
        remote.press(Key.DirectionRight)
        remote.ok()
        remote.shows("Tapez le mot 1")
    }

    @Test
    fun aDeviceThatLostItsKeysIsToldBeforeItLeavesItsVault() {
        toTheDevices(VaultState.UNREADABLE)
        remote.shows("C’est définitif")
        assertEquals(listOf(true), findings.map { it.second })
        join()
        assertTrue(vault.isInPlace)
    }

    /** Its token was lost with an answer: the same words lead back to the vault. */
    @Test
    fun aVaultThatIsThereAlreadyIsJoinedInPlace() {
        puts = listOf(PutOutcome.Exists)
        toTheWordsToConnect()
        words()
        remote.shows("Ce coffre est déjà sur le stockage")
        assertEquals(listOf("https://coffre.example.org" to true), findings)
        join()
        assertTrue(vault.isInPlace)
        assertEquals(1, changed)
    }

    @Test
    fun whyNothingIsConnectedIsSaid() {
        val said = listOf(
            PutOutcome.CodeRefused to "refuse ce code", PutOutcome.NoAnswer to "pas répondu comme prévu", PutOutcome.UnusableOrigin to "Cette adresse ne convient pas",
            PutOutcome.NotAStorage to "pas celle d’un stockage QorveL",
            PutOutcome.OtherWords to "pas ceux du coffre",
        )
        puts = said.map { it.first }
        toTheWordsToConnect()
        words()
        for ((index, text) in said.map { it.second }.withIndex()) {
            remote.shows(text)
            if (index == said.lastIndex) break
            // The words stay, for what is wrong is not them.
            remote.press(Key.DirectionDown, 2)
            remote.focusIsOn("Continuer")
            remote.ok()
        }
        remote.press(Key.DirectionDown, 2)
        remote.ok()
        remote.shows("Tapez le mot 1")
        assertEquals(0, changed)
    }

    @Test
    fun anAddressOrACodeThatIsMissingIsSaid() {
        open(VaultState.OPEN)
        remote.ok()
        type("http://192.168.1.20")
        remote.press(Key.DirectionDown, 2)
        remote.ok()
        remote.shows("Cette adresse ne convient pas")
        remote.back()
        remote.focusIsOn("Connecter un stockage")
        remote.showsNot("Cette adresse ne convient pas")
        assertEquals(0, left)
    }

    @Test
    fun wordsThatDoNotGoTogetherAreCorrected() {
        puts = listOf(PutOutcome.WrongWords(WordsFault.WrongChecksum))
        toTheWordsToConnect()
        words()
        remote.shows("ne vont pas ensemble")
        remote.press(Key.DirectionDown, 6)
        remote.focusIsOn("Réessayer")
        remote.ok()
        assertEquals(2, connections.size)
        assertEquals(1, changed)
    }

    /** The vault is read again before another try: it may have changed, or have taken this device in. */
    @Test
    fun whatStoppedAJoiningIsSaidAndTheVaultReadAgain() {
        restores.refusals = listOf(Opening.Refused(Res.string.vault_storage_unknown_words))
        open(VaultState.NONE)
        remote.ok()
        leaveTheCode()
        type("coffre.example.org")
        remote.press(Key.DirectionDown)
        remote.press(Key.DirectionRight)
        remote.ok()
        words()
        remote.shows("aucun coffre pour ces 24 mots")
        val said = mapOf(
            RestoreOutcome.HAS_VAULT to "a déjà un coffre", RestoreOutcome.KNOWN_DEVICE to "connaît déjà cet appareil", RestoreOutcome.KEYS_NOT_KEPT to "stockage sécurisé",
            RestoreOutcome.CLOCK_REFUSED to "horloge", RestoreOutcome.DAMAGED to "n’est pas le coffre de ces 24 mots", RestoreOutcome.NOT_PUBLISHED to "Vérifiez le réseau",
            RestoreOutcome.STORAGE_TOO_OLD to "Ce stockage est trop ancien", RestoreOutcome.OTHERS_OUT to "Les appareils retirés n’ont déjà plus accès au coffre",
            RestoreOutcome.OTHERS_MAY_BE_OUT to "n’ont peut-être déjà plus accès", RestoreOutcome.PIN_NEEDED to "Un adulte de cet appareil a un code PIN",
        )
        assertEquals(RestoreOutcome.entries.toSet() - RestoreOutcome.RESTORED, said.keys)
        for ((outcome, text) in said) {
            restores.outcome = outcome
            remote.press(Key.DirectionDown)
            remote.press(Key.DirectionRight)
            remote.ok()
            join()
            remote.shows(text)
            assertTrue(vault.isClosed)
        }
        restores.isBroken = true
        remote.press(Key.DirectionDown)
        remote.press(Key.DirectionRight)
        remote.ok()
        join()
        remote.shows("L’opération n’a pas abouti")
        assertTrue(vault.isClosed)
        assertEquals(said.size + 1, restores.vaults.size)
        assertEquals(0, changed)
    }

    /** The storage may refuse it already, though the vault still has it. */
    @Test
    fun aDeviceToTakeOutIsStillSoAfterAFailure() {
        toTheDevices()
        remote.ok()
        remote.focusIsOn("Perd sa place")
        restores.isBroken = true
        join()
        remote.shows("L’opération n’a pas abouti")
        restores.isBroken = false
        remote.press(Key.DirectionDown)
        remote.press(Key.DirectionRight)
        remote.ok()
        remote.focusIsOn("Salon")
        remote.focusIsOn("Perd sa place")
        join()
        assertEquals(setOf("a1"), vault.without)
    }

    private fun assertAllStayWithTheFirstOne() {
        remote.focusIsOn("Salon")
        remote.focusIsOn("Perd sa place")
        remote.ok()
        for (name in listOf("Salon", "Chambre", "Bureau")) {
            remote.focusIsOn(name)
            remote.focusIsOn("Garde sa place")
            compose.onNode(isFocused()).assert(hasText(GUEST).not())
            remote.press(Key.DirectionDown)
        }
        remote.focusIsOn("Rejoindre le coffre")
        remote.ok()
        assertEquals(emptySet<String>(), vault.without)
    }

    /** They left for no other reason than that one, and nothing is said any more of a device that was taken out. */
    @Test
    fun thoseThatWentWithAnotherOneStayWithItAfterAFailure() {
        restores.chain()
        toTheDevices()
        remote.ok()
        restores.outcome = RestoreOutcome.OTHERS_OUT
        remote.press(Key.DirectionDown, times = 3)
        remote.focusIsOn("Rejoindre le coffre")
        remote.ok()
        assertEquals(setOf("a1", "b2", "c3") to setOf("b2", "c3"), vault.without to vault.along)
        restores.outcome = RestoreOutcome.RESTORED
        remote.press(Key.DirectionDown)
        remote.press(Key.DirectionRight)
        remote.ok()
        assertAllStayWithTheFirstOne()
    }

    /** By a former launch of the app. */
    @Test
    fun thoseThatWentWithAnotherOneByAFormerTryStayWithItToo() {
        restores.chain()
        restores.formerChoice = PlacesChosen("v1", setOf("a1", "b2", "c3"), setOf("a1", "b2", "c3"), along = setOf("b2", "c3"))
        restores.cameBy = setOf("b2", "c3")
        toTheDevices()
        assertAllStayWithTheFirstOne()
    }

    private fun keepTheFirstOneThenFail() {
        toTheDevices()
        remote.focusIsOn("Perd sa place")
        remote.ok()
        remote.press(Key.DirectionRight)
        remote.ok()
        remote.focusIsOn("Garde sa place")
        restores.isBroken = true
        join()
        remote.shows("L’opération n’a pas abouti")
        restores.isBroken = false
        remote.press(Key.DirectionDown)
        remote.press(Key.DirectionRight)
        remote.ok()
        remote.focusIsOn("Salon")
    }

    /** One that is back in the list, or that took this device out: the user said by its name that it stays. */
    @Test
    fun aDeviceThatWasKeptByItsNameIsStillSoAfterAFailure() {
        restores.returning = setOf("a1")
        restores.takenOut = TakenOut("Salon", isByThere = true, setOf("a1", "b2"), byId = "a1")
        keepTheFirstOneThenFail()
        remote.focusIsOn("Garde sa place")
        join()
        assertEquals("the other one was not answered for", setOf("b2") to mapOf("a1" to setOf(Doubt.RETURNING, Doubt.REMOVER)), vault.without to vault.confirmed)
    }

    /** What was put there last cannot be read: nothing said of another list is worth anything there. */
    @Test
    fun aDeviceThatWasKeptByItsNameIsAskedAboutAgainOnASpoiledStorage() {
        restores.returning = setOf("a1")
        restores.formerChoice = PlacesChosen("v1", setOf("a1", "b2"), emptySet(), confirmed = mapOf("a1" to setOf(Doubt.RETURNING)))
        toASpoiledStorage()
        assertAnswers("Salon · Android TV", null)
        joinASpoiledOne()
        remote.shows("Répondez d’abord pour chaque appareil")
        assertEquals(null, vault.without)
    }

    /** The network is checked in another app, and the words are typed again. */
    @Test
    fun itIsStillSoOnceTheAppWasLeftMeanwhile() {
        toTheDevices()
        remote.ok()
        restores.outcome = RestoreOutcome.OTHERS_OUT
        join()
        leaveTheApp()
        remote.press(Key.DirectionDown)
        remote.press(Key.DirectionRight)
        remote.ok()
        words()
        remote.focusIsOn("Salon")
        remote.focusIsOn("Perd sa place")
    }

    /** By a former launch of the app: this device kept what was chosen. */
    @Test
    fun aDeviceThatWasToBeTakenOutByAFormerTryIsStillSo() {
        restores.formerChoice = PlacesChosen("v1", setOf("a1", "b2"), setOf("a1"))
        toTheDevices()
        remote.focusIsOn("Salon")
        remote.focusIsOn("Perd sa place")
    }

    @Test
    fun theWordsAreGoneOnceTheAppOrTheScreenIsLeft() {
        toTheDevices()
        leaveTheApp()
        assertTrue(vault.isClosed)
        remote.shows("Les mots tapés ont été oubliés")
        remote.press(Key.DirectionDown)
        remote.press(Key.DirectionRight)
        remote.ok()
        remote.shows("Tapez le mot 1")
        words()
        assertFalse(vault.isClosed)
        isShown = false
        compose.waitForIdle()
        assertTrue(vault.isClosed)
    }

    @Test
    fun aVaultThatComesOnceTheAppWasLeftIsClosed() {
        val gate = CompletableDeferred<Unit>().also { restores.gate = it }
        open(VaultState.NONE)
        remote.ok()
        leaveTheCode()
        type("coffre.example.org")
        remote.press(Key.DirectionDown)
        remote.press(Key.DirectionRight)
        remote.ok()
        words()
        remote.shows("Un instant")
        remote.back()
        leaveTheApp()
        gate.complete(Unit)
        compose.waitForIdle()
        assertTrue(vault.isClosed)
        remote.shows("Les mots tapés ont été oubliés")
    }

    @Test
    fun aVaultThatIsThereAlreadyIsNotShownOnceTheAppWasLeft() {
        val gate = CompletableDeferred<Unit>().also { restores.gate = it }
        puts = listOf(PutOutcome.Exists)
        toTheWordsToConnect()
        words()
        remote.shows("Un instant")
        leaveTheApp()
        gate.complete(Unit)
        compose.waitForIdle()
        remote.showsNot("Les appareils de ce coffre")
        remote.shows("Les mots tapés ont été oubliés")
        assertTrue(restores.vaults.all { it.isClosed })
        assertEquals(0, changed)
    }

    /** It is all or nothing, and told once the app is back. */
    @Test
    fun aConnectionGoesOnToItsEnd() {
        val gate = CompletableDeferred<Unit>().also { restores.gate = it }
        toTheWordsToConnect()
        words()
        leaveTheApp()
        remote.shows("Un instant")
        gate.complete(Unit)
        compose.waitForIdle()
        assertEquals(1, changed)
        remote.shows("Cet appareil se synchronise par")
    }

    @Test
    fun aDeviceJoinsWithTheShortCodeOfAnother() {
        toTheShortCode()
        shortCode("K7MP2QX4Z9")
        assertEquals(listOf(Triple("https://coffre.example.org", "K7MP2QX4Z9", false)), typed)
        remote.shows("042 917")
        remote.shows("L’autre appareil affiche-t-il ce même code")
        assertFalse("nothing goes on before a yes", met!!.isJoined)
        remote.focusIsOn("Non")
        remote.press(Key.DirectionRight)
        remote.focusIsOn("Oui, c’est le même")
        remote.ok()
        assertTrue(met!!.isJoined)
        assertTrue(met!!.isClosed)
        assertEquals(1, changed)
        remote.shows("Cet appareil se synchronise par coffre.example.org")
    }

    @Test
    fun codesThatDifferAddNothing() {
        toTheShortCode()
        shortCode("AAAAAAAAAA")
        remote.focusIsOn("Non")
        remote.ok()
        assertTrue(met!!.isRefused)
        assertTrue(met!!.isClosed)
        assertFalse(met!!.isJoined)
        remote.shows("Les codes diffèrent")
        remote.shows("Tapez le code court affiché")
        assertEquals(0, changed)
    }

    @Test
    fun aCodeThatLeadsNowhereIsTypedAnew() {
        meetings = listOf(Res.string.vault_code_over, Res.string.vault_code_spoiled)
        toTheShortCode(VaultState.UNREADABLE)
        shortCode("AAAAAAAAAA")
        remote.shows("ne mène plus à aucun appareil")
        shortCode("AAAAAAAAAA")
        remote.shows("ne vient pas de l’autre appareil")
        shortCode("AAAAAAAAAA")
        remote.shows("C’est définitif")
        assertEquals(listOf(true, true, true), typed.map { it.third })
        met!!.isBroken = true
        remote.press(Key.DirectionRight)
        remote.ok()
        remote.shows("L’opération n’a pas abouti")
        assertFalse("the yes can be said again", met!!.isClosed)
        met!!.isBroken = false
        met!!.why = Res.string.vault_code_over
        remote.press(Key.DirectionRight)
        remote.ok()
        remote.shows("ne mène plus à aucun appareil")
        assertTrue(met!!.isClosed)
        assertEquals(0, changed)
    }

    @Test
    fun theOtherDeviceIsToldWhenTheScreenGoes() {
        toTheShortCode()
        shortCode("AAAAAAAAAA")
        remote.shows("042 917")
        isShown = false
        compose.waitForIdle()
        assertTrue(met!!.isClosed)
        assertTrue(met!!.isRefused)
        assertFalse(met!!.isJoined)
    }

    /** The other device may never answer: Back is the way out, and nothing is asked once the app is left. */
    @Test
    fun theWaitForTheOtherDeviceCanBeGivenUp() {
        val gate = CompletableDeferred<Unit>().also { restores.gate = it }
        toTheShortCode()
        shortCode("AAAAAAAAAA")
        remote.shows("En attente de l’autre appareil")
        remote.back()
        remote.shows("Tapez le code court affiché")
        shortCode("AAAAAAAAAA")
        leaveTheApp()
        remote.shows("Le code court a été abandonné")
        gate.complete(Unit)
        compose.waitForIdle()
        assertEquals(null, met)

        shortCode("AAAAAAAAAA")
        restores.gate = CompletableDeferred()
        remote.press(Key.DirectionRight)
        remote.ok()
        remote.shows("En attente de l’autre appareil")
        remote.shows("042 917")
        remote.back()
        assertTrue(met!!.isClosed)
        assertFalse(met!!.isJoined)
        assertTrue("the other device is told", met!!.isRefused)
        assertEquals("what is on the device is to be read again", 1, changed)
        remote.back()
        remote.shows("Adresse du stockage")
    }

    private fun toTheCode(state: VaultState = VaultState.NONE) {
        open(state)
        remote.ok()
        remote.shows("visez ce code")
        remote.focusIsOn("En attente du téléphone")
        assertEquals(listOf("listen"), shown.running)
    }

    private fun answerByNetwork() {
        shown.isAnswered.value = true
        compose.waitForIdle()
        shown.heard.complete(CodeOutcome.Met(Other("https://coffre.example.org").also { met = it }))
        compose.waitForIdle()
    }

    /** Nothing is typed on the TV: a phone reads the code and says where the storage is. */
    @Test
    fun aDeviceJoinsByAQrCodeThatAPhoneReads() {
        toTheCode()
        shown.isAnswered.value = true
        compose.waitForIdle()
        remote.focusIsOn("Un téléphone a lu le code")
        remote.showsNot("Taper l’adresse")
        remote.showsNot("Code court ou 24 mots")
        answerByNetwork()
        remote.shows("042 917")
        remote.shows("Votre téléphone affiche-t-il ce même code ?")
        remote.shows("s’il demande de taper une adresse, répondez non")
        assertFalse("nothing goes on before a yes", met!!.isJoined)
        remote.focusIsOn("Non")
        remote.press(Key.DirectionRight)
        remote.ok()
        assertTrue(met!!.isJoined)
        assertEquals(1, changed)
        remote.shows("Cet appareil se synchronise par coffre.example.org")
    }

    /** The phone could not reach the TV: the same code goes on by the address, and nothing is listened to meanwhile. */
    @Test
    fun theAddressIsTypedWhereTheNetworkCarriesNothing() {
        toTheCode()
        val code = shown
        code.byAddress = { CodeOutcome.Met(Other(it).also { other -> met = other }) }
        remote.press(Key.DirectionDown)
        remote.focusIsOn("Taper l’adresse affichée sur le téléphone")
        remote.ok()
        assertEquals("a message would use the code up", listOf("keep"), code.running)
        type("http://192.168.1.20")
        remote.press(Key.DirectionDown)
        remote.focusIsOn("Continuer")
        remote.ok()
        remote.shows("Cette adresse ne convient pas")
        assertEquals(emptyList<String>(), code.typed)
        remote.press(Key.DirectionUp)
        compose.onNode(isFocused() and hasSetTextAction()).performTextReplacement("coffre.example.org")
        remote.press(Key.DirectionDown)
        remote.ok()
        assertEquals(listOf("https://coffre.example.org"), code.typed)
        assertEquals("the same code", 1, codes.size)
        remote.shows("042 917")
        remote.focusIsOn("Non")
        remote.press(Key.DirectionRight)
        remote.ok()
        assertTrue(met!!.isJoined)
    }

    /** The storage did not answer, or the address was another one: the code on the screen is good still. */
    @Test
    fun anAddressThatLeadsNowhereLeavesTheCodeGood() {
        toTheCode()
        val code = shown
        code.byAddress = { CodeOutcome.StillGood(Res.string.vault_shown_nobody) }
        remote.press(Key.DirectionDown)
        remote.ok()
        type("coffre.example.org")
        remote.press(Key.DirectionDown)
        remote.ok()
        remote.shows("n’attend à cette adresse")
        assertEquals(listOf("keep"), code.running)
        code.byAddress = { CodeOutcome.StillGood(Res.string.vault_storage_no_answer) }
        remote.ok()
        remote.shows("pas répondu comme prévu")
        assertEquals(2, code.typed.size)
        remote.back()
        remote.shows("visez ce code")
        assertEquals(listOf("listen"), code.running)
        assertFalse(code.isClosed)
        assertEquals(1, codes.size)
    }

    /** It was used up for nothing: the phone has another one to read, and it is told so. */
    @Test
    fun aCodeThatWasUsedUpGivesWayToANewOne() {
        toTheCode()
        val former = shown
        former.isAnswered.value = true
        former.heard.complete(CodeOutcome.Another(Res.string.vault_shown_used))
        compose.waitForIdle()
        assertTrue(former.isClosed)
        assertEquals(2, codes.size)
        assertFalse(shown.text == former.text)
        remote.shows("Ce code a servi sans aboutir")
        remote.focusIsOn("En attente du téléphone")
        assertEquals(listOf("listen"), shown.running)
    }

    @Test
    fun aCodeThatNobodyReadInTimeLeavesTheScreen() {
        toTheCode()
        shown.heard.complete(CodeOutcome.Expired)
        compose.waitForIdle()
        remote.shows("Le QR code a duré cinq minutes")
        remote.showsNot("visez ce code")
        assertEquals("nobody may be there", 1, codes.size)
        remote.focusIsOn("Afficher un nouveau QR code")
        remote.ok()
        assertEquals(2, codes.size)
        remote.shows("visez ce code")
    }

    @Test
    fun codesThatDifferUnderAQrCodeAddNothing() {
        toTheCode(VaultState.UNREADABLE)
        assertTrue(codes.single().second)
        answerByNetwork()
        remote.shows("C’est définitif")
        remote.focusIsOn("Non")
        remote.ok()
        assertTrue(met!!.isRefused)
        assertFalse(met!!.isJoined)
        remote.shows("Les codes diffèrent")
        remote.focusIsOn("Afficher un nouveau QR code")
        assertEquals(0, changed)
    }

    /** Whoever comes back to the app may be somebody else. */
    @Test
    fun theQrCodeIsGivenUpOnceTheAppOrTheScreenIsLeft() {
        toTheCode()
        val first = shown
        leaveTheApp()
        assertTrue(first.isGivenUp)
        assertEquals(emptyList<String>(), first.running)
        remote.shows("Le QR code a été abandonné")
        remote.ok()
        answerByNetwork()
        leaveTheApp()
        assertTrue(met!!.isRefused)
        remote.showsNot("042 917")
        remote.ok()
        val last = shown
        remote.back()
        assertTrue(last.isClosed)
        remote.focusIsOn("Rejoindre mon coffre")
        remote.ok()
        isShown = false
        compose.waitForIdle()
        assertTrue("even with the scope of the screen gone", shown.isGivenUp)
        assertEquals(0, changed)
    }

    /** The network that was listened to says so as it is closed: nobody asked anything of it. */
    @Test
    fun aCodeThatIsLeftNeverSaysThatItFailed() {
        toTheCode()
        shown.failingOnceLeft = IOException("closed")
        leaveTheCode()
        remote.shows("Adresse du stockage")
        remote.showsNot("n’a pas abouti")
    }

    /** Back from the address shows another code, then leads out. */
    @Test
    fun theShortCodeAndTheWordsAreAStepAway() {
        toTheCode()
        val first = shown
        leaveTheCode()
        assertTrue(first.isClosed)
        remote.shows("Adresse du stockage")
        remote.back()
        assertEquals(2, codes.size)
        remote.shows("visez ce code")
        remote.back()
        remote.focusIsOn("Rejoindre mon coffre")
        assertEquals(0, left)
    }

    /** Nothing to show: the way there was before is there at once, and Back leads out of it. */
    @Test
    fun aDeviceThatCannotShowACodeAsksForTheAddress() {
        noCode = Res.string.vault_keys_not_kept
        open(VaultState.NONE)
        remote.ok()
        remote.shows("Adresse du stockage")
        remote.back()
        remote.focusIsOn("Rejoindre mon coffre")
    }

    /** The code is whole beside what is said of it, and both ways out are in reach. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theQrCodeIsWholeInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        remote.open { InterfaceLanguage("de") { StorageScreen(VaultState.NONE, used, storages, onChanged = {}, onTop = {}) } }
        remote.ok()
        val code = compose.onNode(hasContentDescription("QR-Code zum Scannen", substring = true))
        assertEquals(code.getUnclippedBoundsInRoot(), code.getBoundsInRoot())
        remote.press(Key.DirectionDown, 2)
        remote.focusIsOn("Kurzer Code oder 24 Wörter")
        assertSeenWhole("Kurzer Code oder 24 Wörter")
    }

    @Test
    fun aDeviceThatTheStorageDoesNotKnowAnyMoreTakesANewPlace() {
        used = UsedStorage("https://coffre.example.org", SyncState.REFUSED)
        open(VaultState.OPEN)
        remote.shows("Cet appareil se synchronisait par coffre.example.org")
        remote.focusIsOn("Rejoindre mon coffre")
        assertEquals("nothing is done by itself", emptyList<Any>(), findings)
        remote.ok()
        leaveTheCode()
        // The address is there already.
        remote.press(Key.DirectionDown)
        remote.press(Key.DirectionRight)
        remote.focusIsOn("Avec mes 24 mots")
        remote.ok()
        words()
        assertEquals(listOf("https://coffre.example.org" to true), findings)
        remote.shows("C’est définitif")
        remote.showsNot("ne peut plus lire")
        join()
        assertTrue(vault.isInPlace)
        assertEquals(1, changed)
    }

    @Test
    fun howTheExchangeGoesIsSaid() {
        val said = mapOf(
            SyncState.STOPPED to "Aucune synchronisation en ce moment", SyncState.EXCHANGING to "Synchronisation en cours", SyncState.UP_TO_DATE to "Tout est synchronisé",
            SyncState.WAITING to "ne répond pas pour l’instant", SyncState.WRONG_CLOCK to "la synchronisation reprend seule", SyncState.KEYRING_BEHIND to "ont changé",
            SyncState.REFUSED to "n’est plus reconnu par le stockage", SyncState.YIELDING to "la suite viendra quand plus rien ne jouera",
        )
        assertEquals(SyncState.entries.toSet(), said.keys)
        open(VaultState.OPEN)
        for ((state, text) in said) {
            used = UsedStorage("https://coffre.example.org", state)
            compose.waitForIdle()
            remote.shows(text)
        }
    }

    private companion object {
        const val GUEST = "Ajouté, directement ou non, par un appareil retiré"
    }
}
