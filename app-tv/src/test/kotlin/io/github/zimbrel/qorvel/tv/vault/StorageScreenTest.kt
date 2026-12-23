package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performTextInput
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.vault.PutOutcome
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.core.vault.WordsFault
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_storage_unknown_words
import kotlinx.coroutines.CompletableDeferred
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
    private val findings = mutableListOf<Pair<String, Boolean>>()
    private val storages = object : Storages {
        override suspend fun connect(origin: String, code: String, words: String): PutOutcome {
            connections += listOf(origin, code, words)
            restores.gate?.await()
            return puts.getOrElse(connections.size - 1) { PutOutcome.Done }
        }

        override suspend fun find(origin: String, words: String, isInPlace: Boolean): FoundReading {
            findings += origin to isInPlace
            return restores.read(origin, words)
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
        remote.shows("Cet appareil échange par coffre.example.org")
        remote.back()
        assertEquals(1, left)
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
        remote.shows("Cet appareil échange par coffre.example.org")
    }

    @Test
    fun aDeviceThatLostItsKeysIsToldBeforeItLeavesItsVault() {
        toTheDevices(VaultState.UNREADABLE)
        remote.shows("C’est sans retour")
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
        remote.shows("Cet appareil échange par")
    }

    @Test
    fun howTheExchangeGoesIsSaid() {
        val said = mapOf(
            SyncState.STOPPED to "Rien n’est échangé en ce moment", SyncState.EXCHANGING to "Échange en cours", SyncState.UP_TO_DATE to "Tout est à jour",
            SyncState.WAITING to "ne répond pas pour l’instant", SyncState.WRONG_CLOCK to "L’heure est fausse", SyncState.KEYRING_BEHIND to "ont changé",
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
