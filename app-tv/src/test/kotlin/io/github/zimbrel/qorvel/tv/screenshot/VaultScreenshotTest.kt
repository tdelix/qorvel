package io.github.zimbrel.qorvel.tv.screenshot

import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.Composable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.sync.JournalWarning
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.vault.FakeRestores
import io.github.zimbrel.qorvel.tv.vault.FakeWords
import io.github.zimbrel.qorvel.tv.vault.LinkGuideScreen
import io.github.zimbrel.qorvel.tv.vault.NoRestores
import io.github.zimbrel.qorvel.tv.vault.Restores
import io.github.zimbrel.qorvel.tv.vault.VaultDoor
import io.github.zimbrel.qorvel.tv.vault.VaultScreen
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** The making of a vault, whose words open nothing. No render level changes it: nothing moves. */
class VaultScreenshotTest : ScreenshotTest() {

    @Composable
    private fun Vault(language: String = "fr", words: FakeWords = FakeWords(), restores: Restores = FakeRestores(), state: VaultState = VaultState.NONE, warnings: Set<JournalWarning> = emptySet(), onStorage: (() -> Unit)? = null) = InterfaceLanguage(language) {
        AppScreen { VaultScreen(state, { words }, restores, onMade = {}, onTop = {}, warnings = warnings, onStorage = onStorage) }
    }

    private fun press(text: String, times: Int = 1) = repeat(times) {
        // The screens shown before are still there, with the same letters.
        compose.onAllNodes(hasText(text)).onLast().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun toTheCheck(language: String = "fr") {
        press(SHOW.getValue(language))
        press(NEXT.getValue(language), times = 23)
        press(WRITTEN.getValue(language))
    }

    @Test
    fun whatIsSaidFirstInEachLanguage() = LANGUAGES.forEach { screenshot("vault-new-$it") { Vault(it) } }

    @Test
    fun aWordInEachLanguage() = LANGUAGES.forEach { language ->
        screenshot("vault-word-$language", then = {
            press(SHOW.getValue(language))
            press(NEXT.getValue(language), times = 6)
        }) { Vault(language) }
    }

    /** With the longest of what it says. */
    @Test
    fun aWrongWordInEachLanguage() = LANGUAGES.forEach { language ->
        screenshot("vault-wrong-$language", then = {
            toTheCheck(language)
            repeat(3) { listOf("Z", "O", "zoo").forEach { press(it) } }
        }) { Vault(language) }
    }

    @Test
    fun aWordBeingTyped() = screenshot("vault-typed", then = {
        toTheCheck()
        "WIND".forEach { press("$it") }
        press("window")
        "CAR".forEach { press("$it") }
    }) { Vault() }

    /** The devices of a vault that is taken back, one of them kept. */
    @Test
    fun theDevicesInEachLanguage() = LANGUAGES.forEach { language ->
        screenshot("vault-devices-$language", then = { toTheDevices(language) }) { Vault(language) }
    }

    @Test
    fun theDevicesInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("vault-devices-large", then = { toTheDevices("fr") }) { Vault() }
    }

    /** The vault is back: do the backups go where it came from? */
    @Test
    fun theFolderToKeepInEachLanguage() = LANGUAGES.forEach { language ->
        screenshot("vault-restore-folder-$language", then = { toTheFolder(language) }) { Vault(language, restores = FakeRestores().apply { toKeep = "USB" }) }
    }

    @Test
    fun theFolderToKeepInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("vault-restore-folder-large", then = { toTheFolder("fr") }) { Vault(restores = FakeRestores().apply { toKeep = "Sauvegardes de la maison 2026" }) }
    }

    private fun toTheFolder(language: String) {
        toTheDevices(language)
        press(GO.getValue(language))
    }

    /** The keys of the device are gone. */
    @Test
    fun aVaultThatCannotBeReadInEachLanguage() = LANGUAGES.forEach { language ->
        screenshot("vault-unreadable-$language") { Vault(language, state = VaultState.UNREADABLE) }
    }

    @Test
    fun aVaultWithSomethingMissingInEachLanguage() = LANGUAGES.forEach { language ->
        screenshot("vault-missing-$language") { Vault(language, state = VaultState.OPEN, warnings = setOf(JournalWarning.MISSING_ENTRY)) }
    }

    /** With the other one: both hold on the screen. */
    @Test
    fun aVaultWithoutRoomInEachLanguage() = LANGUAGES.forEach { language ->
        screenshot("vault-full-$language") { Vault(language, state = VaultState.OPEN, warnings = setOf(JournalWarning.MISSING_ENTRY, JournalWarning.STORAGE_FULL)) }
    }

    @Test
    fun aVaultThatIsTooLargeInEachLanguage() = LANGUAGES.forEach { language ->
        screenshot("vault-too-large-$language") { Vault(language, state = VaultState.OPEN, warnings = setOf(JournalWarning.STORAGE_FULL, JournalWarning.STATE_TOO_LARGE)) }
    }

    @Test
    fun whatLeavingItMeansInEachLanguage() = LANGUAGES.forEach { language ->
        screenshot("vault-in-place-$language", then = { toTheDevices(language, start = BACK) }) { Vault(language, state = VaultState.UNREADABLE) }
    }

    @Test
    fun whatLeavingItMeansInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("vault-in-place-large", then = { toTheDevices("fr", start = BACK) }) { Vault(state = VaultState.UNREADABLE) }
    }

    /** One tick for each word that is given. */
    @Test
    fun theWordsOfAVaultThatIsTakenBack() = screenshot("vault-restore-typed", then = {
        typeTheFirst(7, "fr")
        "CAR".forEach { press("$it") }
    }) { Vault() }

    private fun toTheDevices(language: String, start: Map<String, String> = HAVE) {
        typeTheFirst(24, language, start)
        compose.onAllNodes(hasText("Chambre", substring = true)).onLast().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun typeTheFirst(count: Int, language: String, start: Map<String, String> = HAVE) {
        press(start.getValue(language))
        compose.onAllNodes(hasText("qorvel-3f0c7a52.qorvel")).onLast().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        for (word in FakeWords.WORDS.take(count)) {
            word.forEach { press(it.uppercase()) }
            compose.onAllNodes(hasText(word) and hasClickAction()).onLast().performSemanticsAction(SemanticsActions.OnClick)
            compose.waitForIdle()
        }
    }

    @Test
    fun theLastWord() = screenshot("vault-word-last", then = {
        press(SHOW.getValue("fr"))
        press(NEXT.getValue("fr"), times = 23)
    }) { Vault() }

    @Test
    fun aWrongWordInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("vault-wrong-large", then = {
            toTheCheck()
            repeat(3) { listOf("Z", "O", "zoo").forEach { press(it) } }
        }) { Vault() }
    }

    @Test
    fun whatIsSaidFirstInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("vault-new-large") { Vault() }
    }

    /** The words of before are worth nothing. */
    @Test
    fun wordsThatWereLeftInEachLanguage() = LANGUAGES.forEach { language ->
        screenshot("vault-left-$language", then = {
            press(SHOW.getValue(language))
            toTheQuestion()
            press(LEAVE.getValue(language))
        }) { Vault(language) }
    }

    @OptIn(ExperimentalTestApi::class)
    private fun toTheQuestion() {
        compose.onAllNodes(isFocused()).onLast().performKeyInput { pressKey(Key.DirectionLeft) }
        compose.waitForIdle()
    }

    /** Before the words are lost. */
    @Test
    fun theQuestionBeforeLeavingInEachLanguage() = LANGUAGES.forEach { language ->
        screenshot("vault-leave-$language", then = {
            press(SHOW.getValue(language))
            toTheQuestion()
        }) { Vault(language) }
    }

    /** The way to the storage, beside all the others that a vault has in this state. */
    @Test
    fun theWayToTheStorageInEachLanguage() = LANGUAGES.forEach { language ->
        for ((name, state) in STORAGES) screenshot("vault-storage-$name-$language") { Vault(language, state = state, onStorage = {}) }
    }

    @Test
    fun theWayToTheStorageInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        for ((name, state) in STORAGES) screenshot("vault-storage-$name-large") { Vault("de", state = state, onStorage = {}) }
    }

    /** With all that may be wrong, beside both ways on. */
    @Test
    fun theWayToTheBackupsInEachLanguage() = LANGUAGES.forEach { screenshot("vault-backups-$it") { Stopped(it) } }

    @Test
    fun theWayToTheBackupsInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("vault-backups-large") { Stopped("de") }
    }

    /** All that a vault leads to, the remote back on the last one. */
    @Test
    fun theWaysOnFromAVaultInEachLanguage() = LANGUAGES.forEach { screenshot("vault-doors-$it") { Doors(it) } }

    @Test
    fun theWaysOnFromAVaultInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        for (language in listOf("fr", "de")) screenshot("vault-doors-large-$language") { Doors(language) }
    }

    /** With the longest of what it says, before it is on a storage. */
    @Test
    fun theNextStepInEachLanguage() = LANGUAGES.forEach { screenshot("vault-next-$it") { Doors(it, isOnNoStorage = true) } }

    @Test
    fun theNextStepInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("vault-next-large") { Doors("de", isOnNoStorage = true) }
    }

    @Composable
    private fun Doors(language: String, isOnNoStorage: Boolean = false) = InterfaceLanguage(language) {
        AppScreen { VaultScreen(VaultState.OPEN, { null }, FakeRestores(), onMade = {}, onTop = {}, onStorage = {}, onBackups = {}, onDevices = {}, cameFrom = VaultDoor.DEVICES.takeUnless { isOnNoStorage }, isOnNoStorage = isOnNoStorage) }
    }

    @Composable
    private fun Stopped(language: String) = InterfaceLanguage(language) {
        AppScreen { VaultScreen(VaultState.OPEN, { null }, FakeRestores(), onMade = {}, onTop = {}, warnings = setOf(JournalWarning.MISSING_ENTRY, JournalWarning.STORAGE_FULL), onStorage = {}, onBackups = {}, isBackupStopped = true, onDevices = {}) }
    }

    /** What comes next once the vault is there, then once it is on a storage. */
    @Composable
    private fun Next(language: String, address: String?) = InterfaceLanguage(language) {
        AppScreen {
            VaultScreen(
                VaultState.OPEN, { null }, FakeRestores(), onMade = {}, onTop = {}, onStorage = {}, onBackups = {}, onDevices = {}, isOnNoStorage = address == null,
                onAddDevice = { }.takeIf { address != null }, onGuide = {}, address = address,
            )
        }
    }

    @Composable
    private fun First(language: String) = InterfaceLanguage(language) {
        AppScreen { VaultScreen(VaultState.NONE, { FakeWords() }, FakeRestores(), onMade = {}, onTop = {}, onStorage = {}, onGuide = {}) }
    }

    @Composable
    private fun Guide(language: String, origin: String? = null) = InterfaceLanguage(language) { AppScreen { LinkGuideScreen(origin, onTop = {}) } }

    @Test
    fun whatComesNextInEachLanguage() = LANGUAGES.forEach { language ->
        screenshot("vault-first-$language") { First(language) }
        screenshot("vault-next-storage-$language") { Next(language, null) }
        screenshot("vault-next-device-$language") { Next(language, "coffre.example.org") }
    }

    @Test
    fun whatComesNextInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("vault-first-large") { First("de") }
        screenshot("vault-next-storage-large") { Next("de", null) }
        screenshot("vault-next-device-large") { Next("de", "coffre.example.org") }
    }

    @Test
    fun howToLinkTheDevicesInEachLanguage() = LANGUAGES.forEach { language ->
        screenshot("vault-guide-once-$language") { Guide(language) }
        screenshot("vault-guide-phone-$language") { Guide(language, "https://coffre.example.org") }
        screenshot("vault-guide-each-$language", then = { press(GO_ON.getValue(language)) }) { Guide(language, "https://coffre.example.org") }
        screenshot("vault-guide-end-$language", then = { repeat(2) { press(GO_ON.getValue(language)) } }) { Guide(language, "https://coffre.example.org") }
        screenshot("vault-guide-site-$language", then = { repeat(3) { press(GO_ON.getValue(language)) } }) { Guide(language, "https://coffre.example.org") }
        screenshot("vault-guide-after-$language", then = { repeat(4) { press(GO_ON.getValue(language)) } }) { Guide(language, "https://coffre.example.org") }
    }

    @Test
    fun howToLinkTheDevicesInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("vault-guide-once-large") { Guide("de") }
        screenshot("vault-guide-phone-large") { Guide("de", "https://coffre.example.org") }
        screenshot("vault-guide-each-large", then = { press(GO_ON.getValue("de")) }) { Guide("de", "https://coffre.example.org") }
        screenshot("vault-guide-end-large", then = { repeat(2) { press(GO_ON.getValue("de")) } }) { Guide("de", "https://coffre.example.org") }
        screenshot("vault-guide-site-large", then = { repeat(3) { press(GO_ON.getValue("de")) } }) { Guide("de", "https://coffre.example.org") }
        screenshot("vault-guide-after-large", then = { repeat(4) { press(GO_ON.getValue("de")) } }) { Guide("de", "https://coffre.example.org") }
    }

    /** As long as no backup can be taken back. */
    @Test
    fun theWayToTheStorageWithoutBackups() {
        for ((name, state) in STORAGES - "open") screenshot("vault-storage-$name-alone") { Vault("de", restores = NoRestores, state = state, onStorage = {}) }
    }

    /** For whoever has the screen read, the most that comes before the words. */
    @Test
    fun whatIsSaidOfTheReadingInEachLanguage() {
        val services = shadowOf(RuntimeEnvironment.getApplication().getSystemService(AccessibilityManager::class.java))
        services.setEnabled(true)
        services.setEnabledAccessibilityServiceList(listOf(AccessibilityServiceInfo().apply { feedbackType = AccessibilityServiceInfo.FEEDBACK_SPOKEN }))
        LANGUAGES.forEach { screenshot("vault-aloud-$it") { Vault(it) } }
    }

    private companion object {
        val STORAGES = mapOf("new" to VaultState.NONE, "open" to VaultState.OPEN, "unreadable" to VaultState.UNREADABLE)
        val HAVE = mapOf(
            "en" to "Restore a backup", "fr" to "Reprendre une sauvegarde", "nl" to "Een back-up terugzetten", "de" to "Sicherung zurückholen", "es" to "Recuperar una copia",
        )
        val BACK = mapOf(
            "en" to "Take the vault back", "fr" to "Reprendre le coffre", "nl" to "De kluis terughalen", "de" to "Tresor zurückholen", "es" to "Recuperar la caja fuerte",
        )
        val GO = mapOf(
            "en" to "Restore the vault", "fr" to "Restaurer le coffre", "nl" to "De kluis herstellen", "de" to "Tresor wiederherstellen", "es" to "Recuperar la caja fuerte",
        )
        val SHOW = mapOf("en" to "Make a vault", "fr" to "Créer un coffre", "nl" to "Een kluis maken", "de" to "Einen Tresor anlegen", "es" to "Crear una caja fuerte")
        val NEXT = mapOf("en" to "Next word", "fr" to "Mot suivant", "nl" to "Volgend woord", "de" to "Nächstes Wort", "es" to "Palabra siguiente")
        val WRITTEN = mapOf(
            "en" to "I wrote everything down", "fr" to "J’ai tout noté", "nl" to "Ik heb alles genoteerd", "de" to "Ich habe alles notiert", "es" to "Lo he anotado todo",
        )
        val GO_ON = mapOf("en" to "Continue", "fr" to "Continuer", "nl" to "Doorgaan", "de" to "Weiter", "es" to "Continuar")
        val LEAVE = mapOf("en" to "Stop", "fr" to "Arrêter", "nl" to "Stoppen", "de" to "Beenden", "es" to "Dejarlo")
        val LANGUAGES = SHOW.keys
    }
}
