package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_file_damaged
import io.github.zimbrel.qorvel.tv.remote.LocalLongBack
import io.github.zimbrel.qorvel.tv.remote.LongBack
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A vault taken back with its 24 words and the keys of the remote alone. Its words open nothing. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-land-television-xhdpi")
class RestoreTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val remote = RemoteRobot(compose)
    private val restores = FakeRestores()
    private var isShown by mutableStateOf(true)
    private var made = 0
    private var left = 0
    private val vault get() = restores.vaults.last()

    /** What a long Back asked away from the vault. */
    private var quitting = 0
    private val longBack = LongBack { quitting++ }

    private fun holdBack() {
        compose.runOnUiThread(longBack::press)
        compose.waitForIdle()
    }

    private fun open(state: VaultState) = remote.open {
        CompositionLocalProvider(LocalLongBack provides longBack) {
            if (isShown) VaultScreen(state, { FakeWords() }, restores, onMade = { made++ }, onTop = { left++ })
        }
    }

    private fun toTheFiles() {
        open(VaultState.NONE)
        remote.focusIsOn("Montrer les 24 mots")
        remote.press(Key.DirectionRight)
        remote.focusIsOn("J’ai déjà 24 mots")
        remote.ok()
        remote.shows("Choisir une sauvegarde")
        remote.focusIsOn("qorvel-3f0c7a52.qorvel")
    }

    private fun toTheDevices() {
        toTheFiles()
        remote.ok()
        FakeWords.WORDS.forEachIndexed { index, word ->
            remote.shows("Tapez le mot ${index + 1}")
            remote.word(word)
        }
    }

    private fun restore() {
        remote.press(Key.DirectionDown, 2)
        remote.focusIsOn("Restaurer le coffre")
        remote.ok()
    }

    /** The place is the one of before, without its keys: nothing is asked of the user but what a new device is asked. */
    @Test
    fun aDeviceThatLostItsKeysIsToldBeforeItLeavesItsVault() {
        open(VaultState.UNREADABLE)
        remote.focusIsOn("Reprendre le coffre")
        remote.ok()
        remote.shows("Choisir une sauvegarde")
        remote.back()
        remote.focusIsOn("Reprendre le coffre")
        assertEquals(0, left)
        remote.ok()
        remote.ok()
        FakeWords.WORDS.forEach(remote::word)
        remote.shows("C’est définitif")
        assertEquals("nothing is written before it was told", null, vault.without)
        restore()
        assertTrue(vault.isInPlace)
        assertEquals(1, made)
        remote.shows("Votre coffre est sur cet appareil")
    }

    private fun leaveTheApp() {
        remote.controller.pause().stop()
        remote.controller.start().resume()
        compose.waitForIdle()
    }

    @Test
    fun theVaultIsBackWithItsFileAndIts24Words() {
        toTheDevices()
        assertEquals(listOf("qorvel-3f0c7a52.qorvel" to FakeWords.WORDS.joinToString(" ")), restores.readings)
        remote.shows("Salon · Android TV")
        assertEquals("nothing is written before the devices were looked at", null, vault.without)
        restore()
        assertEquals(emptySet<String>(), vault.without)
        assertFalse(vault.isInPlace)
        assertEquals(1, made)
        assertTrue(vault.isClosed)
        remote.shows("Votre coffre est sur cet appareil")
        remote.back()
        assertEquals(1, left)
    }

    private fun toTheQuestion() {
        restores.toKeep = "Clé USB"
        toTheDevices()
        restore()
        assertEquals("the vault is back, whatever is answered", 1, made)
        remote.shows("Clé USB")
        remote.shows("celui de l’app")
        assertFalse("nothing is decided for the user", restores.isKept)
    }

    @Test
    fun theBackupsGoWhereTheVaultCameFromOnlyOnceItIsSaid() {
        toTheQuestion()
        remote.focusIsOn("Oui")
        remote.ok()
        assertTrue(restores.isKept)
        remote.shows("Votre coffre est sur cet appareil")
        remote.back()
        assertEquals(1, left)
    }

    @Test
    fun theBackupsStayWhereTheyGoWithANo() {
        toTheQuestion()
        remote.press(Key.DirectionRight)
        remote.focusIsOn("Non")
        remote.ok()
        assertFalse(restores.isKept)
        remote.shows("Votre coffre est sur cet appareil")
    }

    @Test
    fun backLeavesTheBackupsWhereTheyGo() {
        toTheQuestion()
        remote.back()
        assertFalse(restores.isKept)
        assertEquals(0, left)
        remote.shows("Votre coffre est sur cet appareil")
    }

    /** A key that is locked was good for the reading. */
    @Test
    fun aFolderThatTakesNoBackupIsToldAndTheVaultIsBackAllTheSame() {
        restores.places.isAccepting = false
        toTheQuestion()
        remote.ok()
        remote.shows("n’accepte pas les sauvegardes")
        assertFalse(restores.isKept)
        remote.press(Key.DirectionRight)
        remote.ok()
        remote.shows("Votre coffre est sur cet appareil")
        remote.showsNot("n’accepte pas les sauvegardes")
    }

    @Test
    fun aDeviceThatIsNotThereAnyMoreLosesItsPlace() {
        toTheDevices()
        remote.focusIsOn("Salon")
        remote.ok()
        remote.focusIsOn("Perd sa place")
        remote.ok()
        remote.focusIsOn("Garde sa place")
        remote.press(Key.DirectionDown)
        remote.ok()
        remote.press(Key.DirectionDown)
        remote.ok()
        assertEquals(setOf("b2"), vault.without)
    }

    @Test
    fun whatIsWrongWithTheWordsOrTheFileIsSaid() {
        restores.refusals = listOf(Opening.WrongWords, Opening.Refused(Res.string.vault_file_damaged))
        toTheDevices()
        remote.shows("ne vont pas ensemble")
        remote.press(Key.DirectionDown, 6)
        remote.focusIsOn("Réessayer")
        remote.ok()
        remote.shows("Ce fichier est abîmé")
        remote.ok()
        remote.shows("Les appareils de ce coffre")
        assertEquals(3, restores.readings.size)
    }

    @Test
    fun whyNothingIsRestoredIsSaid() {
        toTheDevices()
        val said = mapOf(
            RestoreOutcome.HAS_VAULT to "a déjà un coffre", RestoreOutcome.KNOWN_DEVICE to "connaît déjà cet appareil", RestoreOutcome.KEYS_NOT_KEPT to "stockage sécurisé",
            RestoreOutcome.CLOCK_REFUSED to "horloge", RestoreOutcome.DAMAGED to "abîmé", RestoreOutcome.NOT_PUBLISHED to "Vérifiez le réseau",
        )
        assertEquals(RestoreOutcome.entries.toSet() - RestoreOutcome.RESTORED, said.keys)
        for ((outcome, text) in said) {
            restores.outcome = outcome
            restore()
            remote.shows(text)
        }
        restores.isBroken = true
        restore()
        remote.shows("L’opération n’a pas abouti")
        assertEquals(0, made)
        assertFalse(vault.isClosed)
    }

    @Test
    fun backGoesOneStepBack() {
        toTheFiles()
        remote.ok()
        remote.word("orange")
        remote.shows("Tapez le mot 2")
        remote.back()
        remote.shows("Tapez le mot 1")
        remote.back()
        remote.shows("Choisir une sauvegarde")
        remote.back()
        remote.focusIsOn("Montrer les 24 mots")
        remote.showsNot("ne valent plus rien")
        assertEquals(0, left)
        remote.back()
        assertEquals(1, left)
    }

    /** They stay for another file, and are gone once a vault is read: either way, all 24 would have to be typed again. */
    @Test
    fun backAsksBeforeAllTheTypedWordsAreLost() {
        restores.refusals = listOf(Opening.Refused(Res.string.vault_file_damaged))
        toTheDevices()
        remote.shows("Ce fichier est abîmé")
        remote.back()
        remote.shows(QUESTION)
        remote.focusIsOn("Continuer")
        remote.ok()
        remote.shows("Choisir une sauvegarde")
        remote.focusIsOn("qorvel-3f0c7a52.qorvel")
        remote.ok()
        remote.shows("Les appareils de ce coffre")

        remote.back()
        remote.shows(QUESTION)
        // Once too many goes on.
        remote.back()
        remote.shows("Les appareils de ce coffre")
        assertFalse(vault.isClosed)
        remote.back()
        remote.press(Key.DirectionRight)
        remote.focusIsOn("Arrêter")
        remote.ok()
        assertTrue(vault.isClosed)
        remote.focusIsOn("Montrer les 24 mots")
        remote.showsNot("ne valent plus rien")
        assertEquals(0, left)
    }

    @Test
    fun aLongBackAsksBeforeTheTypedWordsAreLost() {
        toTheFiles()
        remote.ok()
        holdBack()
        assertEquals("nothing is typed yet", 1, quitting)
        remote.word("orange")
        remote.ok()
        // On the question too: it is not an answer.
        repeat(2) {
            holdBack()
            remote.shows(QUESTION)
            remote.showsNot("Tapez le mot")
            remote.focusIsOn("Continuer")
        }
        remote.ok()
        remote.shows("Tapez le mot 2")
        compose.onNode(hasText("a")).assertExists()
        remote.focusIsOn("A")

        holdBack()
        remote.press(Key.DirectionRight)
        remote.ok()
        remote.focusIsOn("Montrer les 24 mots")
        assertEquals(1, quitting)
        holdBack()
        assertEquals("nothing is left to lose", 2, quitting)
    }

    @Test
    fun aLongBackAsksOnADeviceThatLostItsKeysToo() {
        open(VaultState.UNREADABLE)
        remote.ok(2)
        remote.word("orange")
        holdBack()
        remote.shows(QUESTION)
        remote.press(Key.DirectionRight)
        remote.ok()
        remote.focusIsOn("Reprendre le coffre")
        assertEquals(0, quitting)
    }

    @Test
    fun theTypedWordsAreGoneOnceTheAppIsLeftDuringTheQuestion() {
        toTheDevices()
        remote.back()
        remote.shows(QUESTION)
        leaveTheApp()
        assertTrue(vault.isClosed)
        remote.shows("Les mots tapés ont été oubliés")
        remote.showsNot(QUESTION)
    }

    @Test
    fun theKeysAreGoneOnceTheAppOrTheScreenIsLeft() {
        toTheDevices()
        leaveTheApp()
        assertTrue(vault.isClosed)
        remote.shows("Les mots tapés ont été oubliés")
        remote.showsNot("Salon")
        remote.ok()
        FakeWords.WORDS.forEach(remote::word)
        assertFalse(vault.isClosed)
        isShown = false
        compose.waitForIdle()
        assertTrue(vault.isClosed)
    }

    /** What is read then is closed, whoever is left to look at it. */
    @Test
    fun leavingWhileItIsReadForgetsItToo() {
        val gate = CompletableDeferred<Unit>().also { restores.gate = it }
        toTheDevices()
        remote.shows("Un instant")
        leaveTheApp()
        gate.complete(Unit)
        compose.waitForIdle()
        assertTrue(vault.isClosed)
        remote.shows("Les mots tapés ont été oubliés")
        remote.showsNot("Salon")
    }

    @Test
    fun closingTheScreenWhileItIsReadForgetsItToo() {
        val gate = CompletableDeferred<Unit>().also { restores.gate = it }
        toTheDevices()
        isShown = false
        compose.waitForIdle()
        gate.complete(Unit)
        compose.waitForIdle()
        assertTrue(vault.isClosed)
    }

    /** The words of a new vault that were asked for just before do not come up behind. */
    @Test
    fun newWordsThatComeTooLateAreForgotten() {
        val gate = CompletableDeferred<Unit>()
        val words = FakeWords()
        remote.open {
            VaultScreen(
                VaultState.NONE,
                {
                    gate.await()
                    words
                },
                restores, onMade = {}, onTop = {},
            )
        }
        remote.ok()
        remote.press(Key.DirectionRight)
        remote.ok()
        gate.complete(Unit)
        compose.waitForIdle()
        assertTrue(words.isClosed)
        remote.back()
        remote.focusIsOn("Montrer les 24 mots")
    }

    /** What the dial lights: one tick for each word that is given, but for the one that is typed again. */
    @Test
    fun eachWordThatIsGivenCounts() {
        val typed = TypedWords()
        fun lit() = (1..24).filter(typed::isGiven)
        assertEquals(emptyList<Int>(), lit())
        FakeWords.WORDS.forEachIndexed { index, word ->
            assertEquals(index + 1, typed.place)
            typed.choose(word)
            assertEquals((1..index + 1).toList(), lit())
        }
        typed.correct(3)
        assertEquals(3, typed.place)
        assertEquals((1..24) - 3, lit())
        typed.back()
        assertEquals((1..24).toList(), lit())
    }

    /** It is all or nothing, and told once the app is back. */
    @Test
    fun leavingWhileItIsWrittenLetsItEnd() {
        toTheDevices()
        val gate = CompletableDeferred<Unit>().also { restores.gate = it }
        restore()
        remote.back()
        remote.shows("Un instant")
        leaveTheApp()
        remote.shows("Un instant")
        gate.complete(Unit)
        compose.waitForIdle()
        assertEquals(1, made)
        assertTrue(vault.isClosed)
        remote.shows("Votre coffre est sur cet appareil")
    }

    private companion object {
        const val QUESTION = "Arrêter la restauration du coffre"
    }
}
