package io.github.zimbrel.qorvel.tv.vault

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import io.github.zimbrel.qorvel.core.sync.JournalWarning
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/** The screen of the vault alone. */
@RunWith(RobolectricTestRunner::class)
class VaultScreenTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    private var state by mutableStateOf<VaultState?>(null)
    private var isShown by mutableStateOf(true)
    private var left = 0
    private var restores: Restores by mutableStateOf(FakeRestores())
    private var onStorage: (() -> Unit)? by mutableStateOf({})
    private var warnings by mutableStateOf(emptySet<JournalWarning>())

    private fun show(language: String = "fr", start: VaultState?) {
        state = start
        activity.setContent {
            InterfaceLanguage(language) { QorvelTheme { if (isShown) VaultScreen(state, { null }, restores, onMade = {}, onTop = { left++ }, warnings = warnings, onStorage = onStorage) } }
        }
        compose.waitForIdle()
    }

    private fun isHidden() = activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    @Test
    fun itSaysWhenTheKeysAreNotKeptInEveryLanguage() {
        val said = mapOf("en" to "secure storage", "fr" to "stockage sécurisé", "nl" to "beveiligde opslag", "de" to "sicheren Speicher", "es" to "almacenamiento seguro")
        for ((language, words) in said) {
            show(language, VaultState.KEYS_NOT_KEPT)
            compose.onNodeWithText(words, substring = true).assertIsDisplayed().assertIsFocused()
            compose.onNodeWithText(WORDS, substring = true).assertDoesNotExist()
        }
    }

    @Test
    fun aVaultIsMadeOnlyWhereThereIsNoVault() {
        show(start = VaultState.NONE)
        compose.onNodeWithText(WORDS, substring = true).assertIsDisplayed()
        for (other in listOf(VaultState.OPEN, VaultState.UNREADABLE, null)) {
            state = other
            compose.waitForIdle()
            compose.onNodeWithText(WORDS, substring = true).assertDoesNotExist()
        }
    }

    /** It is the only sign of a storage that holds something back. */
    @Test
    fun whatTheStorageLeavesOutIsSaid() {
        show(start = VaultState.OPEN)
        val said = "n’est pas arrivé ici"
        compose.onNodeWithText(said, substring = true).assertDoesNotExist()
        for (warning in JournalWarning.entries) {
            warnings = setOf(warning)
            compose.waitForIdle()
            val isMissing = warning in setOf(JournalWarning.MISSING_ENTRY, JournalWarning.REFUSED_SNAPSHOT, JournalWarning.LATER_KEY)
            compose.onNodeWithText(said, substring = true).run { if (isMissing) assertIsDisplayed() else assertDoesNotExist() }
        }
        warnings = setOf(JournalWarning.MISSING_ENTRY)
        state = VaultState.KEYS_NOT_KEPT
        compose.waitForIdle()
        compose.onNodeWithText(said, substring = true).assertDoesNotExist()
    }

    /** Nothing goes to the other devices any more: it says so, and what to do. */
    @Test
    fun aStorageWithoutRoomIsSaid() {
        show(start = VaultState.OPEN)
        val said = "plus de place pour ce coffre"
        for (warning in JournalWarning.entries) {
            warnings = setOf(warning)
            compose.waitForIdle()
            compose.onNodeWithText(said, substring = true).run { if (warning == JournalWarning.STORAGE_FULL) assertIsDisplayed() else assertDoesNotExist() }
        }
        warnings = setOf(JournalWarning.STORAGE_FULL)
        state = VaultState.KEYS_NOT_KEPT
        compose.waitForIdle()
        compose.onNodeWithText(said, substring = true).assertDoesNotExist()
    }

    /** The storage can make no more room, or soon cannot: each is said alone. */
    @Test
    fun aVaultThatIsTooLargeIsSaid() {
        show(start = VaultState.OPEN)
        val said = mapOf(JournalWarning.STATE_TOO_LARGE to "Ce coffre est trop gros", JournalWarning.STATE_NEARLY_TOO_LARGE to "Ce coffre est presque trop gros")
        for (warning in JournalWarning.entries) {
            warnings = setOf(warning)
            compose.waitForIdle()
            for ((of, text) in said) compose.onNodeWithText(text, substring = true).run { if (warning == of) assertIsDisplayed() else assertDoesNotExist() }
        }
    }

    /** There is nothing else to do there: the text is read as the screen opens, whichever the remote is on. */
    @Test
    fun theStorageHasTheRemoteOnceThereIsAVault() {
        show(start = null)
        for (state in listOf(VaultState.OPEN, VaultState.KEYS_NOT_KEPT, VaultState.OPEN)) {
            this.state = state
            compose.waitForIdle()
            if (state == VaultState.OPEN) compose.onNodeWithText("Stockage").assertIsFocused() else compose.onNodeWithText("stockage sécurisé", substring = true).assertIsFocused()
        }
        compose.onNodeWithText("Votre coffre est sur cet appareil", substring = true).assertIsDisplayed()
    }

    /** The keys are gone for good: the words are the only way back. */
    @Test
    fun aVaultThatCannotBeReadIsTakenBackWithItsWords() {
        show(start = VaultState.UNREADABLE)
        compose.onNodeWithText("Reprendre le coffre", substring = true).assertIsDisplayed().assertIsFocused()
    }

    /** Where nothing can be taken back, nothing says so: the remote is on a way out. */
    @Test
    fun noVaultIsTakenBackFromNowhere() {
        restores = NoRestores
        show(start = VaultState.NONE)
        compose.onNodeWithText(WORDS, substring = true).assertIsDisplayed().assertIsFocused()
        compose.onNodeWithText("Reprendre une sauvegarde").assertDoesNotExist()
        for ((language, backup) in mapOf("en" to "backup", "fr" to "sauvegarde", "nl" to "back-up", "de" to "Sicherung", "es" to "copia de seguridad")) {
            show(language, VaultState.NONE)
            compose.onNodeWithText(backup, substring = true, ignoreCase = true).assertDoesNotExist()
        }
        show(start = VaultState.NONE)
        restores = FakeRestores()
        compose.waitForIdle()
        compose.onNodeWithText("Avec une sauvegarde", substring = true).assertIsDisplayed()
        restores = NoRestores
        onStorage = null
        state = VaultState.UNREADABLE
        compose.waitForIdle()
        compose.onNodeWithText("Reprendre le coffre", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Fermer").assertIsDisplayed().assertIsFocused()
    }

    @Test
    fun itSaysWhereBackLeads() {
        val said = mapOf("en" to "Back: settings", "fr" to "Retour : réglages", "nl" to "Terug: instellingen", "de" to "Zurück: Einstellungen", "es" to "Atrás: ajustes")
        for ((language, words) in said) {
            show(language, VaultState.OPEN)
            compose.onNodeWithText(words, substring = true).assertIsDisplayed()
        }
    }

    @Test
    fun itCannotBeCopiedAsLongAsItShows() {
        show(start = null)
        assertEquals(true, isHidden())
        isShown = false
        compose.waitForIdle()
        assertEquals("the other screens can", false, isHidden())
    }

    @Test
    fun backLeavesIt() {
        show(start = VaultState.OPEN)
        compose.runOnUiThread { activity.onBackPressedDispatcher.onBackPressed() }
        assertEquals(1, left)
    }

    private companion object {
        const val WORDS = "Créer un coffre"
    }
}
