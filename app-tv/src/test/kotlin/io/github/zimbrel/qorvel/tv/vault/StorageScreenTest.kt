package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performTextInput
import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.vault.PutOutcome
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.core.vault.SeenDevices
import io.github.zimbrel.qorvel.core.vault.ShortCodes
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.core.vault.WordsFault
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_code_over
import io.github.zimbrel.qorvel.resources.vault_code_spoiled
import io.github.zimbrel.qorvel.resources.vault_storage_unknown_words
import kotlin.math.abs
import kotlinx.coroutines.CompletableDeferred
import org.jetbrains.compose.resources.StringResource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A storage connected or joined with the keys of the remote alone, but for what the keyboard of the device types. Its words and its code open nothing. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-land-television-xhdpi")
class StorageScreenTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val remote = RemoteRobot(compose)
    private val restores = FakeRestores()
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

    private fun devices() = SeenDevices("${others.size}", VaultDevice("a1", "Salon", "Android TV"), others)
    private val findings = mutableListOf<Pair<String, Boolean>>()
    private val typed = mutableListOf<Triple<String, String, Boolean>>()

    /** Why each short code led nowhere, before one leads to [met]. */
    private var meetings = listOf<StringResource>()
    private var met: Other? = null

    private inner class Other : OtherDevice {
        override val code = "042917"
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

    private val storages = object : Storages {
        override suspend fun connect(origin: String, code: String, words: String, seen: SeenDevices?, without: Set<String>): PutOutcome {
            if (others.isNotEmpty() && seen != devices()) return PutOutcome.DevicesToSee(devices())
            takenOut += without
            connections += listOf(origin, code, words)
            restores.gate?.await()
            return puts.getOrElse(connections.size - 1) { PutOutcome.Done }
        }

        override suspend fun find(origin: String, words: String, isInPlace: Boolean): FoundReading {
            findings += origin to isInPlace
            return restores.read(origin, words)
        }

        override suspend fun meet(origin: String, code: String, isInPlace: Boolean): Meeting {
            typed += Triple(origin, code, isInPlace)
            restores.gate?.await()
            return meetings.getOrNull(typed.size - 1)?.let(Meeting::Refused) ?: Meeting.Met(Other().also { met = it })
        }
    }

    private fun open(state: VaultState) = remote.open { if (isShown) StorageScreen(state, used, storages, onChanged = { changed++ }, onTop = { left++ }) }

    private fun type(text: String) {
        compose.onNode(isFocused() and hasSetTextAction()).performTextInput(text)
        compose.waitForIdle()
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
        type("coffre.example.org")
        remote.press(Key.DirectionDown)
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
        type("coffre.example.org")
        remote.press(Key.DirectionDown)
        remote.focusIsOn("Avec mes 24 mots")
        remote.press(Key.DirectionRight)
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
        remote.controller.start().resume()
        compose.waitForIdle()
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
        toTheWordsToConnect()
        words()
        remote.shows("Les appareils de ce coffre")
        remote.shows("Salon · Android TV")
        remote.focusIsOn("Chambre")
        assertEquals("nothing is sent before they were looked at", emptyList<List<String>>(), connections)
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
        type("coffre.example.org")
        remote.press(Key.DirectionDown)
        remote.ok()
        words()
        remote.shows("aucun coffre pour ces 24 mots")
        val said = mapOf(
            RestoreOutcome.HAS_VAULT to "a déjà un coffre", RestoreOutcome.KNOWN_DEVICE to "connaît déjà cet appareil", RestoreOutcome.KEYS_NOT_KEPT to "stockage sécurisé",
            RestoreOutcome.CLOCK_REFUSED to "horloge", RestoreOutcome.DAMAGED to "n’est pas le coffre de ces 24 mots", RestoreOutcome.NOT_PUBLISHED to "Vérifiez le réseau",
        )
        assertEquals(RestoreOutcome.entries.toSet() - RestoreOutcome.RESTORED, said.keys)
        for ((outcome, text) in said) {
            restores.outcome = outcome
            remote.press(Key.DirectionDown)
            remote.ok()
            join()
            remote.shows(text)
            assertTrue(vault.isClosed)
        }
        restores.isBroken = true
        remote.press(Key.DirectionDown)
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
        remote.ok()
        remote.focusIsOn("Salon")
        remote.focusIsOn("Perd sa place")
        join()
        assertEquals(setOf("a1"), vault.without)
    }

    @Test
    fun theWordsAreGoneOnceTheAppOrTheScreenIsLeft() {
        toTheDevices()
        leaveTheApp()
        assertTrue(vault.isClosed)
        remote.shows("Les mots tapés ont été oubliés")
        remote.press(Key.DirectionDown)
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
        type("coffre.example.org")
        remote.press(Key.DirectionDown)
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

    @Test
    fun aDeviceThatTheStorageDoesNotKnowAnyMoreTakesANewPlace() {
        used = UsedStorage("https://coffre.example.org", SyncState.REFUSED)
        open(VaultState.OPEN)
        remote.shows("Cet appareil se synchronisait par coffre.example.org")
        remote.focusIsOn("Rejoindre mon coffre")
        assertEquals("nothing is done by itself", emptyList<Any>(), findings)
        remote.ok()
        // The address is there already.
        remote.press(Key.DirectionDown)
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
            SyncState.REFUSED to "n’est plus reconnu par le stockage",
        )
        assertEquals(SyncState.entries.toSet(), said.keys)
        open(VaultState.OPEN)
        for ((state, text) in said) {
            used = UsedStorage("https://coffre.example.org", state)
            compose.waitForIdle()
            remote.shows(text)
        }
    }
}
