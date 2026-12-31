package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import io.github.zimbrel.qorvel.core.vault.Doubt
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_file_damaged
import io.github.zimbrel.qorvel.tv.remote.LocalLongBack
import io.github.zimbrel.qorvel.tv.remote.LongBack
import io.github.zimbrel.qorvel.ui.vault.PATIENCE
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
    private var state by mutableStateOf(VaultState.NONE)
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

    private fun open(start: VaultState) {
        state = start
        remote.open {
            CompositionLocalProvider(LocalLongBack provides longBack) {
                if (isShown) VaultScreen(state, { FakeWords() }, restores, onMade = { made++ }, onTop = { left++ })
            }
        }
    }

    /** The device has a vault by another way than this screen, or has none any more. */
    private fun turnsInto(other: VaultState) {
        state = other
        compose.waitForIdle()
    }

    private fun toTheFiles() {
        open(VaultState.NONE)
        remote.focusIsOn("Créer un coffre")
        remote.press(Key.DirectionRight)
        remote.focusIsOn("Reprendre une sauvegarde")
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
        assertEquals("a backup may name a device that was sold since", setOf("a1", "b2"), vault.without)
        assertFalse(vault.isInPlace)
        assertEquals(1, made)
        assertTrue(vault.isClosed)
        remote.shows("Votre coffre est sur cet appareil")
        remote.back()
        assertEquals(1, left)
    }

    /** All of them are out already: only what the user says of one takes others along. */
    @Test
    fun oneThatIsTakenOutOfAnOldListTakesAlongThoseThatItLetIn() {
        val guest = "Ajouté, directement ou non, par un appareil retiré"
        restores.chain()
        toTheDevices()
        remote.press(Key.DirectionDown)
        remote.focusIsOn("Chambre")
        compose.onNode(isFocused()).assert(hasText(guest).not())
        remote.ok()
        remote.focusIsOn("Garde sa place")
        remote.press(Key.DirectionUp)
        remote.ok()
        remote.ok()
        remote.focusIsOn("Perd sa place")
        remote.press(Key.DirectionDown)
        remote.focusIsOn("Perd sa place")
        remote.focusIsOn(guest)
        remote.ok()
        remote.shows("Garder « Chambre » dans le coffre ?")
        remote.press(Key.DirectionRight)
        remote.ok()
        restore()
        assertEquals(setOf("a1", "c3") to mapOf("b2" to setOf(Doubt.GUEST)), vault.without to vault.confirmed)
    }

    /** The yes was for one that is out already, and says nothing of whoever let it in being taken out since. */
    @Test
    fun whatIsNewOfAKeptDeviceIsAskedBeforeAnythingIsRestored() {
        restores.chain()
        restores.returning = setOf("b2")
        toTheDevices()
        remote.press(Key.DirectionDown)
        remote.focusIsOn("Chambre")
        remote.ok()
        remote.shows(KEEP_THE_BEDROOM)
        remote.press(Key.DirectionRight)
        remote.ok()
        remote.focusIsOn("Garde sa place")
        remote.press(Key.DirectionUp)
        remote.ok()
        remote.ok()
        remote.focusIsOn("Perd sa place")
        remote.press(Key.DirectionDown, 3)
        remote.focusIsOn("Restaurer le coffre")
        remote.ok()
        remote.shows(KEEP_THE_BEDROOM)
        assertEquals("nothing is restored before the answer", null, vault.without)
        remote.press(Key.DirectionRight)
        remote.ok()
        remote.showsNot(KEEP_THE_BEDROOM)
        restore()
        assertEquals(setOf("a1", "c3") to mapOf("b2" to setOf(Doubt.RETURNING, Doubt.GUEST)), vault.without to vault.confirmed)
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

    /** The app reads the state again as soon as the vault is back. */
    @Test
    fun theQuestionStaysOnceTheDeviceIsSeenToHaveItsVault() {
        toTheQuestion()
        turnsInto(VaultState.OPEN)
        remote.shows("Clé USB")
        assertTrue("nothing secret is kept meanwhile", vault.isClosed)
        remote.focusIsOn("Oui")
        remote.ok()
        assertTrue(restores.isKept)
        remote.shows("Votre coffre est sur cet appareil")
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
    fun onlyTheDevicesThatAreChosenKeepTheirPlace() {
        toTheDevices()
        remote.shows("sauf ceux que vous choisissez de garder")
        remote.focusIsOn("Salon")
        remote.focusIsOn("Perd sa place")
        remote.ok()
        remote.focusIsOn("Garde sa place")
        remote.press(Key.DirectionDown)
        remote.focusIsOn("Perd sa place")
        remote.ok()
        remote.focusIsOn("Garde sa place")
        remote.ok()
        remote.focusIsOn("Perd sa place")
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
            RestoreOutcome.STORAGE_TOO_OLD to "Ce stockage est trop ancien", RestoreOutcome.OTHERS_OUT to "Les appareils retirés n’ont déjà plus accès au coffre",
            RestoreOutcome.OTHERS_MAY_BE_OUT to "n’ont peut-être déjà plus accès", RestoreOutcome.PIN_NEEDED to "Un adulte de cet appareil a un code PIN",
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
        remote.focusIsOn("Créer un coffre")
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
        remote.focusIsOn("Créer un coffre")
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
        remote.focusIsOn("Créer un coffre")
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

    private fun toASilentFolder() {
        restores.places.goTo(NETWORK)
        restores.places.silent = NETWORK
        open(VaultState.NONE)
        remote.press(Key.DirectionRight)
        remote.ok()
        remote.shows("Un instant")
    }

    private fun toTheFolderOfTheApp() {
        remote.focusIsOn("Choisir un dossier")
        remote.press(Key.DirectionRight)
        remote.focusIsOn("Utiliser le dossier de l’app")
        remote.ok()
    }

    /** A disk of the network whose server is off holds whoever asks: the backups may be in that of the app. */
    @Test
    fun aFolderThatNeverAnswersIsLeftForThatOfTheApp() {
        toASilentFolder()
        toTheFolderOfTheApp()
        compose.mainClock.advanceTimeBy(PATIENCE.inWholeMilliseconds + 100)
        compose.waitForIdle()
        remote.focusIsOn("qorvel-3f0c7a52.qorvel")
        remote.showsNot("Un instant")
        remote.showsNot("Utiliser le dossier de l’app")
    }

    @Test
    fun aFolderThatNeverAnswersIsLeftWithBack() {
        toASilentFolder()
        remote.back()
        remote.focusIsOn("Créer un coffre")
        remote.press(Key.DirectionRight)
        restores.places.silent = null
        remote.ok()
        compose.mainClock.advanceTimeBy(PATIENCE.inWholeMilliseconds + 100)
        remote.focusIsOn("qorvel-3f0c7a52.qorvel")
    }

    /** All 24 are typed, for another file: neither way out is to wait for the folder. */
    @Test
    fun theTypedWordsDoNotHoldBackBesideAFolderThatNeverAnswers() {
        restores.places.goTo(NETWORK)
        restores.refusals = listOf(Opening.Refused(Res.string.vault_file_damaged))
        toTheDevices()
        remote.shows("Ce fichier est abîmé")
        restores.places.silent = BackupPlace.Own
        remote.press(Key.DirectionUp)
        remote.focusIsOn("Utiliser le dossier de l’app")
        remote.ok()
        remote.shows("Un instant")
        holdBack()
        remote.shows(QUESTION)
        remote.back()
        remote.back()
        remote.shows(QUESTION)
        remote.press(Key.DirectionRight)
        remote.ok()
        remote.focusIsOn("Créer un coffre")
        assertEquals(0, quitting)
    }

    /** A key that is not read to its end is left, with the words, and what comes of it all the same opens nothing. */
    @Test
    fun aFileThatNeverEndsIsLeftWithItsWords() {
        val gate = CompletableDeferred<Unit>().also { restores.gate = it }
        toTheDevices()
        remote.shows("Un instant")
        remote.back()
        remote.shows("Choisir une sauvegarde")
        remote.showsNot("Un instant")
        restores.gate = null
        remote.ok()
        remote.shows("Les appareils de ce coffre")
        gate.complete(Unit)
        compose.waitForIdle()
        assertEquals("the one that came too late", listOf(false, true), restores.vaults.map { it.isClosed })
        remote.shows("Les appareils de ce coffre")
    }

    /** What is asked at the end is looked at first: until something is written, the vault is left as before. */
    @Test
    fun aFolderThatNeverTellsItsNameHoldsNobody() {
        toTheDevices()
        restores.isSilent = true
        restore()
        remote.shows("Un instant")
        remote.back()
        remote.shows(QUESTION)
        remote.press(Key.DirectionRight)
        remote.ok()
        remote.focusIsOn("Créer un coffre")
        assertEquals("nothing was written", null, vault.without)
        assertTrue(vault.isClosed)
        assertEquals(0, made)
    }

    @Test
    fun aFolderThatNeverTakesTheBackupsIsLeft() {
        toTheQuestion()
        restores.isSilent = true
        remote.ok()
        remote.shows("Un instant")
        remote.back()
        remote.shows("Votre coffre est sur cet appareil")
        assertFalse(restores.isKept)
        assertEquals(0, left)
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
        remote.focusIsOn("Créer un coffre")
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

    /** Nobody sees them any more, and they are of no use. */
    @Test
    fun theTypedWordsAreGoneOnceAVaultIsJoinedElsewhere() {
        toTheFiles()
        remote.ok()
        remote.word("orange")
        turnsInto(VaultState.OPEN)
        remote.shows("Votre coffre est sur cet appareil")
        turnsInto(VaultState.NONE)
        remote.showsNot("Tapez le mot")
        remote.focusIsOn("Créer un coffre")
    }

    @Test
    fun theKeysAreGoneOnceAVaultIsJoinedElsewhere() {
        toTheDevices()
        turnsInto(VaultState.OPEN)
        assertTrue(vault.isClosed)
        assertEquals(null, vault.without)
    }

    @Test
    fun whatIsReadOnceAVaultIsJoinedElsewhereIsClosed() {
        val gate = CompletableDeferred<Unit>().also { restores.gate = it }
        toTheDevices()
        turnsInto(VaultState.OPEN)
        gate.complete(Unit)
        compose.waitForIdle()
        assertTrue(vault.isClosed)
        turnsInto(VaultState.NONE)
        remote.focusIsOn("Créer un coffre")
    }

    /** The vault that is there may be the very one that is being written. */
    @Test
    fun aVaultThatIsThereWhileItIsWrittenLetsItEnd() {
        toTheDevices()
        val gate = CompletableDeferred<Unit>().also { restores.gate = it }
        restores.outcome = RestoreOutcome.HAS_VAULT
        restore()
        turnsInto(VaultState.OPEN)
        assertFalse(vault.isClosed)
        gate.complete(Unit)
        compose.waitForIdle()
        assertTrue("it was another one", vault.isClosed)
        assertEquals(0, made)
    }

    /** What was asked of a device that lost its keys is not what is asked of one without a vault. */
    @Test
    fun theKeysAreGoneOnceTheVaultThatCannotBeReadIsGone() {
        open(VaultState.UNREADABLE)
        remote.ok(2)
        FakeWords.WORDS.forEach(remote::word)
        remote.shows("C’est définitif")
        turnsInto(VaultState.NONE)
        assertTrue(vault.isClosed)
        remote.focusIsOn("Créer un coffre")
    }

    private companion object {
        val NETWORK = BackupPlace.Chosen("Disque du réseau")
        const val QUESTION = "Arrêter la restauration du coffre"
        const val KEEP_THE_BEDROOM = "Garder « Chambre » dans le coffre ?"
    }
}
