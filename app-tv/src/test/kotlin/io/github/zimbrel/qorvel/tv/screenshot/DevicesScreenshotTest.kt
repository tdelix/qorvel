package io.github.zimbrel.qorvel.tv.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.backup.DevicesFrom
import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.core.sync.DevicesAtStake
import io.github.zimbrel.qorvel.core.sync.KeyringIssue
import io.github.zimbrel.qorvel.core.sync.TakeBackReading
import io.github.zimbrel.qorvel.core.vault.InvitationReading
import io.github.zimbrel.qorvel.core.vault.LetInOutcome
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.vault.DevicesScreen
import io.github.zimbrel.qorvel.tv.vault.FakeHouseholdDevices
import io.github.zimbrel.qorvel.tv.vault.FakeWords
import org.junit.Test
import org.robolectric.RuntimeEnvironment

/** The devices of a vault that opens nothing, and one more on its way there. No render level changes it: nothing moves. */
class DevicesScreenshotTest : ScreenshotTest() {
    private var devices = FakeHouseholdDevices()

    @Composable
    private fun Devices(language: String, direction: LayoutDirection = LayoutDirection.Ltr) = InterfaceLanguage(language) {
        CompositionLocalProvider(LocalLayoutDirection provides direction) { AppScreen { DevicesScreen(devices, onStorage = {}, onTop = {}) } }
    }

    private fun shoot(name: String, language: String, direction: LayoutDirection = LayoutDirection.Ltr, then: () -> Unit = {}) = screenshot(name, then) { Devices(language, direction) }

    /** Those of a screen that was shown before are still there. */
    private fun press(text: String, isWhole: Boolean = false) {
        compose.onAllNodes(hasText(text, substring = !isWhole) and hasClickAction()).onLast().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun household(change: FakeHouseholdDevices.() -> Unit = {}) {
        devices = FakeHouseholdDevices().apply(change)
    }

    /** One that is on its way out, one that is out, and a clock that is ahead. */
    private fun aBusyHousehold() = household {
        val former = FakeHouseholdDevices.KITCHEN.copy(id = "e5", name = "Tablette", platform = "Android", isActive = false)
        shown.value = shown.value.copy(members = shown.value.members + former, leaving = setOf("c3"), isClockAhead = true)
    }

    @Test
    fun theDevicesInEachLanguage() = LANGUAGES.forEach {
        aBusyHousehold()
        shoot("devices-list-$it", it)
    }

    @Test
    fun theDevicesWhereTheyTakeTheMostRoom() {
        aBusyHousehold()
        shoot("devices-list-rtl", "fr", LayoutDirection.Rtl)
        RuntimeEnvironment.setFontScale(2f)
        shoot("devices-list-large", "de")
    }

    /** It has its place, and no access to the storage any more. */
    @Test
    fun aDeviceToAddAgain() {
        household { shown.value = shown.value.copy(cut = setOf("b2")) }
        shoot("devices-cut-fr", "fr")
        RuntimeEnvironment.setFontScale(2f)
        shoot("devices-cut-large", "de")
    }

    @Test
    fun aDeviceToTakeOutInEachLanguage() = LANGUAGES.forEach { language ->
        household()
        shoot("devices-removing-$language", language) { press("Téléphone · ") }
    }

    @Test
    fun aDeviceToTakeOutInLargerTexts() {
        household()
        RuntimeEnvironment.setFontScale(2f)
        shoot("devices-removing-large", "de") { press("Téléphone · ") }
    }

    @Test
    fun aDeviceThatIsOutAndTheOneItHadLetIn() {
        household()
        shoot("devices-let-in-fr", "fr") {
            press("Téléphone · ")
            press("Retirer du coffre")
            devices.settle()
            compose.waitForIdle()
        }
    }

    @Test
    fun whatStoppedTheExchange() = listOf(
        KeyringIssue(KeyringIssue.Kind.LEFT_OUT, setOf("b2")) to "left-out",
        KeyringIssue(KeyringIssue.Kind.RETURNED, setOf("b2")) to "returned",
    ).forEach { (issue, name) ->
        household { shown.value = shown.value.copy(issue = issue) }
        shoot("devices-$name-fr", "fr")
    }

    /** Those that the user answers for, then those that lose their place whatever the answer. */
    @Test
    fun whatTheWordsLeaveOut() = listOf<Triple<String, List<VaultDevice>, Boolean>>(
        Triple("added-since", listOf(VaultDevice("d4", "Chambre", "Android TV"), VaultDevice("e5", "Tablette", "Android")), false),
        Triple("others-out", emptyList(), true),
    ).forEach { (name, added, mayLeaveOthersOut) ->
        household {
            shown.value = shown.value.copy(issue = KeyringIssue(KeyringIssue.Kind.LEFT_OUT, setOf("b2")))
            val kept = listOf(VaultDevice("b2", "Téléphone", "Android"), VaultDevice("c3", "Cuisine", "Fire TV"))
            reading = TakeBackReading.Found(DevicesAtStake("v1", kept, DevicesFrom.STORAGE, addedSince = added, mayLeaveOthersOut = mayLeaveOthersOut))
        }
        shoot("devices-$name-fr", "fr") { typeTheWords() }
    }

    /** The phone let the kitchen in. */
    @Test
    fun aDeviceThatTakesAlongTheOneItHadLetIn() {
        household {
            shown.value = shown.value.copy(issue = KeyringIssue(KeyringIssue.Kind.LEFT_OUT, setOf("b2")))
            val at = listOf(VaultDevice("b2", "Téléphone", "Android"), VaultDevice("c3", "Cuisine", "Fire TV"), VaultDevice("d4", "Chambre", "Android TV"))
            reading = TakeBackReading.Found(DevicesAtStake("v1", at, DevicesFrom.STORAGE, members = shown.value.members))
        }
        shoot("devices-along-fr", "fr") {
            typeTheWords()
            press("Téléphone")
        }
    }

    private fun typeTheWords() {
        press("Reprendre le coffre")
        for (word in FakeWords.WORDS) {
            for (letter in word) press(letter.uppercase(), isWhole = true)
            press(word, isWhole = true)
        }
    }

    private fun toTheChoice(language: String) = press(ADD.getValue(language))

    private fun toTheCode(language: String, isTyped: Boolean) {
        toTheChoice(language)
        press((if (isTyped) BY_CODE else BY_QR).getValue(language))
    }

    private fun toTheComparison(language: String) {
        toTheCode(language, isTyped = true)
        devices.coming.complete(InvitationReading.Met(devices.Guest(name = "Télé de la chambre")))
        compose.waitForIdle()
    }

    @Test
    fun theWayToAddADeviceInEachLanguage() = LANGUAGES.forEach { language ->
        household()
        shoot("add-device-ask-$language", language) { toTheChoice(language) }
        shoot("add-device-qr-$language", language) { toTheCode(language, isTyped = false) }
        shoot("add-device-code-$language", language) { toTheCode(language, isTyped = true) }
        shoot("add-device-compare-$language", language) { toTheComparison(language) }
    }

    @Test
    fun theWayToAddADeviceWhereItTakesTheMostRoom() {
        household()
        shoot("add-device-qr-rtl", "fr", LayoutDirection.Rtl) { toTheCode("fr", isTyped = false) }
        RuntimeEnvironment.setFontScale(2f)
        shoot("add-device-ask-large", "de") { toTheChoice("de") }
        shoot("add-device-qr-large", "de") { toTheCode("de", isTyped = false) }
        shoot("add-device-code-large", "de") { toTheCode("de", isTyped = true) }
        shoot("add-device-compare-large", "de") { toTheComparison("de") }
    }

    @Test
    fun aDeviceThatWasAdded() {
        household()
        shoot("add-device-done-fr", "fr") {
            toTheComparison("fr")
            press("Oui, c’est le même")
        }
        household()
        shoot("add-device-half-fr", "fr") {
            toTheCode("fr", isTyped = false)
            devices.coming.complete(InvitationReading.Met(devices.Guest(outcomes = arrayOf(LetInOutcome.ADMITTED_WITHOUT_TOKEN))))
            compose.waitForIdle()
            press("Oui, c’est le même")
        }
        household { coming.complete(InvitationReading.Over) }
        shoot("add-device-over-fr", "fr") { toTheCode("fr", isTyped = false) }
        household { isUnderWay = true }
        shoot("add-device-under-way-fr", "fr") { toTheCode("fr", isTyped = false) }
    }

    private companion object {
        val ADD = mapOf(
            "en" to "Add a device",
            "fr" to "Ajouter un appareil",
            "nl" to "Een apparaat toevoegen",
            "de" to "Gerät hinzufügen",
            "es" to "Añadir un dispositivo",
        )
        val BY_QR = mapOf(
            "en" to "With a QR code (website only)",
            "fr" to "Avec un QR code (site seulement)",
            "nl" to "Met een QR-code (alleen website)",
            "de" to "Mit einem QR-Code (nur Website)",
            "es" to "Con un código QR (solo sitio web)",
        )
        val BY_CODE = mapOf(
            "en" to "With a short code",
            "fr" to "Avec un code court",
            "nl" to "Met een korte code",
            "de" to "Mit einem kurzen Code",
            "es" to "Con un código corto",
        )
        val LANGUAGES = ADD.keys
    }
}
