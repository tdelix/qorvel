package io.github.zimbrel.qorvel.tv.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.vault.PutOutcome
import io.github.zimbrel.qorvel.core.vault.SeenDevices
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.vault.FakeWords
import io.github.zimbrel.qorvel.tv.vault.FoundReading
import io.github.zimbrel.qorvel.tv.vault.Meeting
import io.github.zimbrel.qorvel.tv.vault.OtherDevice
import io.github.zimbrel.qorvel.tv.vault.StorageScreen
import io.github.zimbrel.qorvel.tv.vault.Storages
import io.github.zimbrel.qorvel.tv.vault.UsedStorage
import org.junit.Test
import org.robolectric.RuntimeEnvironment

/** The storage of a vault that opens nothing. No render level changes it: nothing moves. */
class StorageScreenshotTest : ScreenshotTest() {
    private val storages = object : Storages {
        override suspend fun connect(origin: String, code: String, words: String, seen: SeenDevices?, without: Set<String>): PutOutcome = PutOutcome.DevicesToSee(
            SeenDevices(
                "", VaultDevice("a1", "Salon", "Android TV"),
                listOf(VaultDevice("b2", "Chambre", "Fire TV"), VaultDevice("c3", "Bureau", "Android TV"), VaultDevice("d4", "Téléphone", "Android")),
            ),
        )

        override suspend fun find(origin: String, words: String, isInPlace: Boolean): FoundReading = error("not asked")

        override suspend fun meet(origin: String, code: String, isInPlace: Boolean): Meeting = Meeting.Met(object : OtherDevice {
            override val code = "042917"

            override suspend fun join() = null

            override suspend fun refuse() = Unit

            override fun close() = Unit
        })
    }

    @Composable
    private fun Storage(language: String, state: VaultState, used: UsedStorage? = null) = InterfaceLanguage(language) {
        AppScreen { StorageScreen(state, used, storages, onChanged = {}, onTop = {}) }
    }

    private fun press(text: String) {
        // The screens shown before are still there, with the same letters.
        compose.onAllNodes(hasText(text) and hasClickAction()).onLast().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun toTheShortCode(language: String) {
        press(JOIN.getValue(language))
        compose.onAllNodes(hasSetTextAction()).onLast().performTextReplacement("coffre.example.org")
        press(BY_CODE.getValue(language))
        "K7MP2QX".forEach { press("$it") }
    }

    private fun toTheComparison(language: String) {
        toTheShortCode(language)
        "4Z9".forEach { press("$it") }
    }

    private fun typeAll() = FakeWords.WORDS.forEach { word ->
        for (letter in word) press(letter.uppercase())
        press(word)
    }

    /** The first of them loses its place. */
    @Test
    fun theDevicesBeforeAVaultGoesThereInEachLanguage() = LANGUAGES.forEach { language ->
        screenshot("storage-devices-$language", then = {
            press(CONNECT.getValue(language))
            val fields = compose.onAllNodes(hasSetTextAction())
            val count = fields.fetchSemanticsNodes().size
            fields[count - 2].performTextReplacement("coffre.example.org")
            fields[count - 1].performTextReplacement("fictive-code")
            press(NEXT.getValue(language))
            typeAll()
            compose.onAllNodes(hasText("Chambre", substring = true) and hasClickAction()).onLast().performSemanticsAction(SemanticsActions.OnClick)
            compose.waitForIdle()
        }) { Storage(language, VaultState.OPEN) }
    }

    @Test
    fun whatAStorageIsInEachLanguage() = LANGUAGES.forEach { screenshot("storage-new-$it") { Storage(it, VaultState.OPEN) } }

    /** With what is said of an address that is no good. */
    @Test
    fun theAddressInEachLanguage() = LANGUAGES.forEach { language ->
        screenshot("storage-address-$language", then = {
            press(CONNECT.getValue(language))
            press(NEXT.getValue(language))
        }) { Storage(language, VaultState.OPEN) }
    }

    @Test
    fun aWrongClockInEachLanguage() = LANGUAGES.forEach { language ->
        screenshot("storage-refused-$language") { Storage(language, VaultState.OPEN, UsedStorage("https://coffre.example.org", SyncState.REFUSED)) }
        screenshot("storage-clock-$language") { Storage(language, VaultState.OPEN, UsedStorage("https://coffre.example.org", SyncState.WRONG_CLOCK)) }
    }

    @Test
    fun aShortCodeInEachLanguage() = LANGUAGES.forEach { language ->
        screenshot("storage-code-$language", then = { toTheShortCode(language) }) { Storage(language, VaultState.NONE) }
    }

    /** With the longest of what it says. */
    @Test
    fun theCodesToCompareInEachLanguage() = LANGUAGES.forEach { language ->
        screenshot("storage-compare-$language", then = { toTheComparison(language) }) { Storage(language, VaultState.UNREADABLE) }
    }

    @Test
    fun theCodesToCompareInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("storage-compare-large", then = { toTheComparison("fr") }) { Storage("fr", VaultState.UNREADABLE) }
    }

    private companion object {
        val CONNECT = mapOf(
            "en" to "Connect a storage", "fr" to "Connecter un stockage", "nl" to "Een opslag verbinden", "de" to "Sync-Speicher verbinden", "es" to "Conectar un almacenamiento",
        )
        val JOIN = mapOf(
            "en" to "Join my vault", "fr" to "Rejoindre mon coffre", "nl" to "Naar mijn kluis", "de" to "Meinem Tresor beitreten", "es" to "Unirme a mi caja fuerte",
        )
        val NEXT = mapOf("en" to "Continue", "fr" to "Continuer", "nl" to "Doorgaan", "de" to "Weiter", "es" to "Continuar")
        val BY_CODE = mapOf(
            "en" to "With a short code from another device", "fr" to "Avec le code court d’un autre appareil", "nl" to "Met de korte code van een ander apparaat",
            "de" to "Mit dem kurzen Code eines anderen Geräts", "es" to "Con el código corto de otro dispositivo",
        )
        val LANGUAGES = JOIN.keys
    }
}
