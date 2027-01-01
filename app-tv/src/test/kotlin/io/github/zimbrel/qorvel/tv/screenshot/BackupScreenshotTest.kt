package io.github.zimbrel.qorvel.tv.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performSemanticsAction
import io.github.zimbrel.qorvel.core.backup.AutomaticBackupState
import io.github.zimbrel.qorvel.core.backup.ExportedFile
import io.github.zimbrel.qorvel.core.backup.FormerBackups
import io.github.zimbrel.qorvel.core.backup.ImportOutcome
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.vault.BackupPlace
import io.github.zimbrel.qorvel.tv.vault.BackupScreen
import io.github.zimbrel.qorvel.tv.vault.FakeBackups
import io.github.zimbrel.qorvel.tv.vault.FakeWords
import org.junit.Test
import org.robolectric.RuntimeEnvironment

/** The backups of a vault that is not there. No render level changes it: nothing moves. */
class BackupScreenshotTest : ScreenshotTest() {

    @Composable
    private fun Backup(language: String = "fr", backups: FakeBackups = FakeBackups()) = InterfaceLanguage(language) {
        AppScreen { BackupScreen(backups, onTop = {}) }
    }

    private fun press(text: String) {
        // The screens shown before are still there, with the same buttons.
        compose.onAllNodes(hasText(text, substring = true)).onLast().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun toTheWords(language: String = "fr") {
        press(IMPORT.getValue(language))
        press("qorvel-3f0c7a52.qorvel")
    }

    private fun typeAll() = FakeWords.WORDS.forEach { word ->
        for (letter in word) {
            compose.onAllNodes(hasText(letter.uppercase())).onLast().performSemanticsAction(SemanticsActions.OnClick)
            compose.waitForIdle()
        }
        compose.onAllNodes(hasText(word) and hasClickAction()).onLast().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    @Test
    fun whatThereIsInEachLanguage() = LANGUAGES.forEach { screenshot("backup-$it") { Backup(it) } }

    /** With the longest of what it says. */
    @Test
    fun whatWentWrongInEachLanguage() = LANGUAGES.forEach { language ->
        val backups = FakeBackups(BackupPlace.Gone).apply {
            automatic.value = AutomaticBackupState(FakeBackups.WRITTEN_AT, AutomaticBackupState.Failure.FOLDER)
            exported = ExportedFile.Written("qorvel-3f0c7a52-export-2026-07-14.qorvel", listOf("Salon", "Chalet"))
        }
        screenshot("backup-failed-$language", then = { press(EXPORT.getValue(language)) }) { Backup(language, backups) }
    }

    /** The folder answers, and takes nothing. */
    @Test
    fun aFolderThatIsFullInEachLanguage() = LANGUAGES.forEach { screenshot("backup-full-$it") { Backup(it, full()) } }

    @Test
    fun whatStoppedInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("backup-full-large") { Backup("de", full()) }
        screenshot("backup-gone-large") { Backup("de", FakeBackups(BackupPlace.Gone)) }
        screenshot("backup-gone-clock-large") { Backup("de", FakeBackups(BackupPlace.Gone).apply { automatic.value = AutomaticBackupState(FakeBackups.WRITTEN_AT, AutomaticBackupState.Failure.CLOCK) }) }
    }

    private fun full() = FakeBackups(BackupPlace.Chosen("USB")).apply { automatic.value = AutomaticBackupState(FakeBackups.WRITTEN_AT, AutomaticBackupState.Failure.FOLDER) }

    @Test
    fun whatTheFormerWordsOpenInEachLanguage() = LANGUAGES.forEach { language ->
        screenshot("backup-former-$language") { Backup(language, withFormer()) }
        screenshot("backup-former-ask-$language", then = { press(DELETE.getValue(language)) }) { Backup(language, withFormer()) }
    }

    private fun withFormer() = FakeBackups().apply { former = FormerBackups(checkNotNull(listed), isReplaced = true) }

    @Test
    fun theFilesInEachLanguage() = LANGUAGES.forEach { language ->
        screenshot("backup-files-$language", then = { press(IMPORT.getValue(language)) }) { Backup(language, FakeBackups(BackupPlace.Chosen("USB"))) }
    }

    @Test
    fun theWordsInEachLanguage() = LANGUAGES.forEach { language -> screenshot("backup-words-$language", then = { toTheWords(language) }) { Backup(language) } }

    @Test
    fun wordsThatDoNotGoTogetherInEachLanguage() = LANGUAGES.forEach { language ->
        screenshot("backup-wrong-$language", then = {
            toTheWords(language)
            typeAll()
        }) { Backup(language, FakeBackups().apply { outcomes = listOf(ImportOutcome.WRONG_WORDS) }) }
    }

    @Test
    fun wordsThatDoNotGoTogetherInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("backup-wrong-large", then = {
            toTheWords()
            typeAll()
        }) { Backup(backups = FakeBackups().apply { outcomes = listOf(ImportOutcome.WRONG_WORDS) }) }
    }

    @Test
    fun whatThereIsInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("backup-large") { Backup() }
    }

    private companion object {
        val IMPORT = mapOf(
            "en" to "Import a backup", "fr" to "Importer une sauvegarde", "nl" to "Een back-up importeren", "de" to "Sicherung importieren", "es" to "Importar una copia",
        )
        val EXPORT = mapOf("en" to "Back up now", "fr" to "Sauvegarder maintenant", "nl" to "Nu een back-up maken", "de" to "Jetzt sichern", "es" to "Hacer una copia ahora")
        val DELETE = mapOf(
            "en" to "Delete these backups", "fr" to "Supprimer ces sauvegardes", "nl" to "Deze back-ups verwijderen", "de" to "Diese Sicherungen löschen", "es" to "Eliminar estas copias",
        )
        val LANGUAGES = IMPORT.keys
    }
}
