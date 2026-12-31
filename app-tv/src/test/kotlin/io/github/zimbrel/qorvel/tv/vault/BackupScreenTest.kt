package io.github.zimbrel.qorvel.tv.vault

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.net.Uri
import android.view.WindowManager
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertAll
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.backup.AutomaticBackupState
import io.github.zimbrel.qorvel.core.backup.ExportedFile
import io.github.zimbrel.qorvel.core.backup.FormerBackups
import io.github.zimbrel.qorvel.core.backup.ImportOutcome
import io.github.zimbrel.qorvel.tv.remote.LocalLongBack
import io.github.zimbrel.qorvel.tv.remote.LongBack
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The screen of the backups with the keys of the remote alone. Its words open nothing. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-land-television-xhdpi")
class BackupScreenTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val remote = RemoteRobot(compose)
    private val backups = FakeBackups()
    private var left = 0

    /** What a long Back asked away from the backups. */
    private var quitting = 0
    private val longBack = LongBack { quitting++ }

    private fun open() = remote.open {
        CompositionLocalProvider(LocalLongBack provides longBack) { BackupScreen(backups, onTop = { left++ }) }
    }

    private fun holdBack() {
        compose.runOnUiThread(longBack::press)
        compose.waitForIdle()
    }

    private fun leaveTheApp() {
        remote.controller.pause().stop()
        remote.controller.restart().start().resume()
        compose.waitForIdle()
    }

    private fun toTheWords() {
        open()
        remote.press(Key.DirectionRight)
        remote.focusIsOn("Importer une sauvegarde")
        remote.ok()
        remote.shows("Choisir une sauvegarde")
        remote.focusIsOn("qorvel-3f0c7a52.qorvel")
        remote.ok()
        remote.shows("Tapez le mot 1")
    }

    private fun typeAll() = FakeWords.WORDS.forEach(remote::word)

    /** Presses the button of the folder, under the two others, and answers for the picker of Android. */
    private fun pick(folder: Uri?) {
        val activity = shadowOf(remote.controller.get())
        while (activity.nextStartedActivityForResult != null) Unit
        remote.press(Key.DirectionDown)
        remote.focusIsOn("Choisir un dossier")
        remote.ok()
        val asked = activity.nextStartedActivityForResult
        assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE, asked.intent.action)
        compose.runOnUiThread { activity.receiveResult(asked.intent, if (folder == null) Activity.RESULT_CANCELED else Activity.RESULT_OK, Intent().setData(folder)) }
        compose.waitForIdle()
    }

    @Test
    fun itSaysWhenAndWhereTheLastOneWasWritten() {
        open()
        remote.shows("Dernière sauvegarde automatique : 14 juil. 2026")
        remote.shows("Dossier : celui de l’app")
        backups.automatic.value = AutomaticBackupState()
        remote.shows("pas encore de sauvegarde automatique")
        val said = mapOf(
            AutomaticBackupState.Failure.FOLDER to "plein, absent ou fermé", AutomaticBackupState.Failure.CLOCK to "horloge",
            AutomaticBackupState.Failure.TOO_LARGE to "trop à garder", AutomaticBackupState.Failure.UNREADABLE to "n’a pas de coffre qu’il puisse ouvrir",
        )
        for ((failure, text) in said) {
            backups.automatic.value = AutomaticBackupState(FakeBackups.WRITTEN_AT, failure)
            compose.waitForIdle()
            remote.shows("n’a pas pu être écrite")
            remote.shows(text)
        }
    }

    /** The folder that does not answer is told of already, with what to do about it: what else stops the backups is not, and goes on once another one is chosen. */
    @Test
    fun whatStopsTheBackupsIsSaidEvenOfAFolderThatIsGone() {
        backups.goTo(BackupPlace.Gone)
        backups.automatic.value = AutomaticBackupState(FakeBackups.WRITTEN_AT, AutomaticBackupState.Failure.FOLDER)
        open()
        remote.shows("ne répond plus")
        remote.showsNot("n’a pas pu être écrite")
        for ((failure, text) in mapOf(AutomaticBackupState.Failure.CLOCK to "horloge", AutomaticBackupState.Failure.TOO_LARGE to "trop à garder", AutomaticBackupState.Failure.UNREADABLE to "n’a pas de coffre")) {
            backups.automatic.value = AutomaticBackupState(FakeBackups.WRITTEN_AT, failure)
            compose.waitForIdle()
            remote.shows("n’a pas pu être écrite")
            remote.shows(text)
            remote.shows("ne répond plus")
        }
    }

    /** The database may be locked: neither the screen nor the app goes with it. */
    @Test
    fun whatNobodyForesawIsSaidAndTheScreenStays() {
        backups.isBroken = true
        backups.automatic.value = AutomaticBackupState(FakeBackups.WRITTEN_AT, AutomaticBackupState.Failure.OTHER)
        open()
        remote.shows("n’a pas pu être écrite")
        backups.isBroken = false
        remote.ok()
        remote.shows("qorvel-3f0c7a52-export-2026-07-14.qorvel")
    }

    @Test
    fun theFolderIsLookedAtAgainOnceTheBackupsCome() {
        backups.goTo(BackupPlace.Chosen("USB"))
        backups.isLate = true
        backups.automatic.value = AutomaticBackupState(failure = AutomaticBackupState.Failure.OTHER)
        open()
        remote.shows("L’opération n’a pas abouti")
        remote.showsNot("Dossier")
        remote.showsNot("Utiliser le dossier de l’app")
        backups.isLate = false
        backups.automatic.value = AutomaticBackupState(FakeBackups.WRITTEN_AT)
        compose.waitForIdle()
        remote.shows("Dossier : USB")
        remote.shows("Utiliser le dossier de l’app")
        remote.showsNot("L’opération n’a pas abouti")
    }

    @Test
    fun anExportSaysItsFileAndWhatItDoesNotBringBack() {
        open()
        remote.focusIsOn("Sauvegarder maintenant")
        assertEquals(0, backups.exports)
        remote.ok()
        remote.shows("qorvel-3f0c7a52-export-2026-07-14.qorvel")
        remote.showsNot("ne restaurera pas")
        backups.exported = ExportedFile.Written("a.qorvel", listOf("Salon", "Chalet"))
        remote.ok()
        remote.shows("ne restaurera pas entièrement ces sources : Salon, Chalet")
        val said = mapOf(
            ExportedFile.NoVault to "n’a pas de coffre", ExportedFile.ClockRefused to "horloge", ExportedFile.TooLarge to "trop à garder",
            ExportedFile.FolderRefused to "plein, absent ou fermé",
        )
        for ((outcome, text) in said) {
            backups.exported = outcome
            remote.ok()
            remote.shows(text)
        }
        backups.isBroken = true
        remote.ok()
        remote.shows("L’opération n’a pas abouti")
        remote.focusIsOn("Sauvegarder maintenant")
    }

    /** Whoever sets the storage right would look for a fault of the device otherwise. */
    @Test
    fun aWrongTimeIsNotPutOnThisDeviceAlone() {
        backups.exported = ExportedFile.ClockRefused
        open()
        remote.ok()
        remote.shows("sur cet appareil ou sur le stockage")
    }

    @Test
    fun whatTheFormerWordsOpenIsDeletedOnceTheUserSaysSo() {
        val files = checkNotNull(backups.listed)
        backups.former = FormerBackups(files, isReplaced = false)
        open()
        remote.shows("vos anciens 24 mots ouvrent encore : 2")
        remote.showsNot("Supprimer ces sauvegardes")
        backups.former = FormerBackups(files, isReplaced = true)
        remote.ok()
        remote.shows("Supprimer ces sauvegardes")

        repeat(2) { remote.press(Key.DirectionDown) }
        remote.focusIsOn("Supprimer ces sauvegardes")
        remote.ok()
        remote.shows("Supprimer définitivement ces sauvegardes (2)")
        remote.focusIsOn("Les garder")
        remote.back()
        assertEquals(0, left)
        assertEquals(files, backups.former?.files)

        for (isKeeping in listOf(true, false)) {
            backups.isKeeping = isKeeping
            remote.focusIsOn("Sauvegarder maintenant")
            repeat(2) { remote.press(Key.DirectionDown) }
            remote.ok()
            remote.press(Key.DirectionRight)
            remote.focusIsOn("Supprimer ces sauvegardes")
            remote.ok()
            remote.shows(if (isKeeping) "L’opération n’a pas abouti" else "Les anciennes sauvegardes sont supprimées")
        }
        remote.showsNot("vos anciens 24 mots")
        remote.focusIsOn("Sauvegarder maintenant")
    }

    @Test
    fun aBackupIsImportedWithThe24Words() {
        toTheWords()
        typeAll()
        assertEquals(listOf("qorvel-3f0c7a52.qorvel" to FakeWords.WORDS.joinToString(" ")), backups.imports)
        remote.shows("La sauvegarde est importée")
        remote.focusIsOn("Sauvegarder maintenant")
    }

    @Test
    fun aWrongWordIsCorrectedAlone() {
        backups.outcomes = listOf(ImportOutcome.WRONG_WORDS, ImportOutcome.DONE)
        toTheWords()
        remote.word("zoo")
        FakeWords.WORDS.drop(1).forEach(remote::word)
        remote.shows("ne vont pas ensemble")
        remote.focusIsOn("1. zoo")
        remote.ok()
        remote.shows("Tapez le mot 1")
        remote.word("orange")
        assertEquals("the others may be wrong as well", 1, backups.imports.size)
        remote.shows("1. orange")
        remote.focusIsOn("Réessayer")
        remote.ok()
        assertEquals(FakeWords.WORDS.joinToString(" "), backups.imports.last().second)
        remote.shows("La sauvegarde est importée")
    }

    /** They were typed one letter after the other: they are not asked for again. */
    @Test
    fun theWordsStayForAnotherFile() {
        backups.outcomes = listOf(ImportOutcome.DAMAGED, ImportOutcome.DONE)
        toTheWords()
        typeAll()
        remote.shows("Ce fichier est abîmé")
        remote.press(Key.DirectionDown)
        remote.focusIsOn("2026-07-13")
        remote.ok()
        assertEquals(backups.imports[0].second, backups.imports[1].second)
        assertEquals("qorvel-3f0c7a52-2026-07-13.qorvel", backups.imports[1].first)
        remote.shows("La sauvegarde est importée")
    }

    @Test
    fun whyAFileIsRefusedIsSaid() {
        val said = mapOf(
            ImportOutcome.NOT_OPENED to "d’un autre coffre, ou il est abîmé", ImportOutcome.OTHER_VAULT to "Cette sauvegarde vient d’un autre coffre",
            ImportOutcome.UNKNOWN_AUTHOR to "n’est pas dans votre coffre", ImportOutcome.UNKNOWN_FORMAT to "n’est pas une sauvegarde", ImportOutcome.DAMAGED to "est abîmé",
            ImportOutcome.NO_VAULT to "n’a pas de coffre", ImportOutcome.CLOCK_REFUSED to "horloge", null to "Ce fichier ne peut pas être lu",
        )
        backups.outcomes = said.keys.toList()
        toTheWords()
        typeAll()
        said.values.forEachIndexed { index, text ->
            remote.shows(text)
            if (index < said.size - 1) remote.ok()
        }
    }

    /** A storage that is full, for one: the words are not to blame. */
    @Test
    fun aFailureIsNotPutOnTheWords() {
        backups.isBroken = true
        toTheWords()
        typeAll()
        remote.shows("L’opération n’a pas abouti")
        remote.showsNot("ne vont pas ensemble")
        backups.isBroken = false
        remote.ok()
        remote.shows("La sauvegarde est importée")
        assertEquals(backups.imports[0], backups.imports[1])
    }

    /** By Back alone, one level each; the one before is what is typed again. */
    @Test
    fun backGoesOneStepBack() {
        toTheWords()
        remote.word("orange")
        remote.shows("Tapez le mot 2")
        remote.press(Key.DirectionCenter)
        remote.back()
        remote.shows("Tapez le mot 2")
        remote.back()
        remote.shows("Tapez le mot 1")
        remote.back()
        remote.shows("Choisir une sauvegarde")
        remote.back()
        remote.focusIsOn("Sauvegarder maintenant")
        assertEquals(0, left)
        remote.back()
        assertEquals(1, left)
    }

    /** They stay for another file: leaving the files is what would have all 24 typed again. */
    @Test
    fun backAsksBeforeAllTheTypedWordsAreLost() {
        backups.outcomes = listOf(ImportOutcome.DAMAGED, ImportOutcome.DAMAGED, ImportOutcome.DONE)
        toTheWords()
        typeAll()
        remote.shows("Ce fichier est abîmé")
        remote.back()
        remote.shows(QUESTION)
        remote.shows("Ceux que vous avez notés restent valables")
        remote.focusIsOn("Continuer")
        remote.ok()
        remote.shows("Choisir une sauvegarde")
        remote.focusIsOn("qorvel-3f0c7a52.qorvel")
        remote.ok()
        assertEquals("the same words", backups.imports[0], backups.imports[1])

        repeat(2) { remote.back() }
        remote.shows("Choisir une sauvegarde")
        remote.back()
        remote.press(Key.DirectionRight)
        remote.focusIsOn("Arrêter")
        remote.ok()
        remote.focusIsOn("Sauvegarder maintenant")
        remote.showsNot("Ce fichier est abîmé")
        assertEquals(0, left)
        remote.press(Key.DirectionRight)
        remote.ok(2)
        remote.shows("Tapez le mot 1")
    }

    @Test
    fun aLongBackAsksBeforeTheTypedWordsAreLost() {
        toTheWords()
        holdBack()
        assertEquals("nothing is typed yet", 1, quitting)
        remote.word("orange")
        // On the question too: it is not an answer.
        repeat(2) {
            holdBack()
            remote.shows(QUESTION)
            remote.showsNot("Tapez le mot")
            remote.focusIsOn("Continuer")
        }
        remote.ok()
        remote.shows("Tapez le mot 2")
        holdBack()
        remote.press(Key.DirectionRight)
        remote.ok()
        remote.focusIsOn("Sauvegarder maintenant")
        assertEquals(1, quitting)
        holdBack()
        assertEquals("nothing is left to lose", 2, quitting)
    }

    /** What it gives is to be known first. */
    @Test
    fun aLongBackWaitsForTheEndOfAnImport() {
        val gate = CompletableDeferred<Unit>().also { backups.gate = it }
        toTheWords()
        typeAll()
        holdBack()
        remote.shows("Un instant")
        assertEquals(0, quitting)
        gate.complete(Unit)
        compose.waitForIdle()
        remote.shows("La sauvegarde est importée")
        remote.showsNot(QUESTION)
        holdBack()
        assertEquals(1, quitting)
    }

    @Test
    fun theTypedWordsAreGoneOnceTheAppIsLeftDuringTheQuestion() {
        toTheWords()
        remote.word("orange")
        holdBack()
        remote.shows(QUESTION)
        leaveTheApp()
        remote.showsNot(QUESTION)
        remote.shows("Les mots tapés ont été oubliés")
        remote.ok()
        remote.shows("Tapez le mot 1")
    }

    @Test
    fun theWordsAreGoneOnceTheAppIsLeft() {
        toTheWords()
        remote.word("orange")
        remote.controller.pause().stop()
        remote.controller.restart().start().resume()
        compose.waitForIdle()
        remote.shows("Les mots tapés ont été oubliés")
        remote.ok()
        remote.shows("Tapez le mot 1")
    }

    /** What it gives is still told, without the words. */
    @Test
    fun leavingTheAppDuringAnImportForgetsTheWordsToo() {
        val gate = CompletableDeferred<Unit>().also { backups.gate = it }
        backups.outcomes = listOf(ImportOutcome.WRONG_WORDS)
        toTheWords()
        typeAll()
        remote.shows("Un instant")
        remote.back()
        remote.shows("Un instant")
        remote.controller.pause().stop()
        remote.controller.restart().start().resume()
        gate.complete(Unit)
        compose.waitForIdle()
        remote.shows("Choisir une sauvegarde")
        remote.shows("Les mots tapés ont été oubliés")
        remote.ok()
        remote.shows("Tapez le mot 1")
        assertEquals(1, backups.imports.size)
    }

    @Test
    fun theWordsAreGoneOnceTheScreenIsClosed() {
        val flow = BackupFlow(CoroutineScope(Dispatchers.Unconfined), backups)
        flow.import()
        val opening = checkNotNull(flow.opening)
        opening.choose(checkNotNull(backups.listed).first())
        opening.choose("orange")
        opening.words.type('c')
        flow.close()
        assertEquals(emptyList<String>(), opening.words.given)
        assertEquals("", opening.words.letters)
    }

    /** The export goes on while the picker is open. */
    @Test
    fun aFolderChosenMeanwhileIsTakenAfterwards() {
        val gate = CompletableDeferred<Unit>().also { backups.gate = it }
        open()
        remote.ok()
        pick(Uri.parse("content://fictive/tree/USB"))
        remote.shows("Dossier : celui de l’app")
        gate.complete(Unit)
        compose.waitForIdle()
        remote.shows("Dossier : USB")
        remote.shows("Sauvegarde écrite")
    }

    @Test
    fun aDeviceWithoutAPickerSaysSo() {
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).checkActivities(true)
        open()
        remote.press(Key.DirectionDown)
        remote.ok()
        remote.shows("Si rien ne s’est ouvert, cet appareil n’a pas de quoi en choisir un")
    }

    @Test
    fun aFolderIsChosenWithThePickerOfAndroid() {
        open()
        pick(Uri.parse("content://fictive/tree/USB"))
        remote.shows("Dossier : USB")
        remote.focusIsOn("Sauvegarder maintenant")
        remote.press(Key.DirectionDown)
        remote.press(Key.DirectionRight)
        remote.focusIsOn("Utiliser le dossier de l’app")
        remote.ok()
        remote.shows("Dossier : celui de l’app")
        remote.focusIsOn("Sauvegarder maintenant")
    }

    @Test
    fun noPickerAndAFolderThatIsRefusedAreSaid() {
        open()
        pick(null)
        remote.shows("Si rien ne s’est ouvert, cet appareil n’a pas de quoi en choisir un")
        remote.press(Key.DirectionUp)
        backups.isAccepting = false
        pick(Uri.parse("content://fictive/tree/USB"))
        remote.shows("Ce dossier n’accepte pas les sauvegardes")
        remote.shows("Dossier : celui de l’app")
    }

    @Test
    fun aFolderWithNothingOrThatIsGoneIsSaid() {
        backups.listed = emptyList()
        open()
        remote.press(Key.DirectionRight)
        remote.ok()
        remote.shows("aucune sauvegarde dans ce dossier")
        remote.focusIsOn("Choisir un dossier")
        remote.back()
        backups.listed = null
        remote.press(Key.DirectionRight)
        remote.ok()
        remote.shows("Ce dossier ne peut pas être lu")
    }

    @Test
    fun theWordsAreKeptFromTheOtherServicesAndFromScreenshots() {
        backups.outcomes = listOf(ImportOutcome.WRONG_WORDS)
        toTheWords()
        assertTrue(remote.controller.get().window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
        typeAll()
        val sensitive = SemanticsMatcher.expectValue(SemanticsProperties.IsSensitiveData, true)
        compose.onAllNodes(hasText("24. act"), useUnmergedTree = true).assertAll(sensitive)
        compose.onAllNodes(hasText("24. act")).assertAll(sensitive)
    }

    private companion object {
        const val QUESTION = "Arrêter l’import de la sauvegarde"
    }
}
