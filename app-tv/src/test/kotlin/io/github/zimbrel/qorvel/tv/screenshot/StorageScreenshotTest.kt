package io.github.zimbrel.qorvel.tv.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.backup.AddedBy
import io.github.zimbrel.qorvel.core.backup.DevicesFrom
import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.vault.FreshKeys
import io.github.zimbrel.qorvel.core.vault.JoinReading
import io.github.zimbrel.qorvel.core.vault.PutOutcome
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.core.vault.SeenDevices
import io.github.zimbrel.qorvel.core.vault.TakenOut
import io.github.zimbrel.qorvel.core.vault.VaultMember
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_shown_used
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.vault.CodeOutcome
import io.github.zimbrel.qorvel.tv.vault.CodeOrigin
import io.github.zimbrel.qorvel.tv.vault.CodeShowing
import io.github.zimbrel.qorvel.tv.vault.FakeKeys
import io.github.zimbrel.qorvel.tv.vault.FakeQrToRead
import io.github.zimbrel.qorvel.tv.vault.FakeRestores
import io.github.zimbrel.qorvel.tv.vault.FakeWords
import io.github.zimbrel.qorvel.tv.vault.FoundReading
import io.github.zimbrel.qorvel.tv.vault.KeptKeys
import io.github.zimbrel.qorvel.tv.vault.Meeting
import io.github.zimbrel.qorvel.tv.vault.Opening
import io.github.zimbrel.qorvel.tv.vault.OtherDevice
import io.github.zimbrel.qorvel.tv.vault.StorageScreen
import io.github.zimbrel.qorvel.tv.vault.Storages
import io.github.zimbrel.qorvel.tv.vault.UsedStorage
import io.github.zimbrel.qorvel.tv.vault.asRefusal
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import org.junit.Test
import org.robolectric.RuntimeEnvironment

/** The storage of a vault that opens nothing. No render level changes it: nothing moves. */
class StorageScreenshotTest : ScreenshotTest() {
    /** What the words led to, when it is no vault. */
    private var refusal: Opening? = null

    /** Another device took this one out, and let a third one in. */
    private var isTakenOut = false
    private var isNamedTwice = false

    /** Each one let the next one in, and nobody took this device out. */
    private var isChain = false

    /** The telephone was taken out already, as this device knew. */
    private var isBack = false

    /** It keeps no access to the storage either. */
    private var isCut = false

    private fun taken() = if (isChain) FakeRestores().apply { from = DevicesFrom.STORAGE; chain() } else if (!isTakenOut) null else FakeRestores().apply {
        from = DevicesFrom.STORAGE
        takenOut = TakenOut("Chambre", isByThere = true, setOf("b2", "c3"), AddedBy.Device("Salon"), listOf("a1"), byId = "b2")
        devices += VaultDevice("c3", if (isNamedTwice) "Salon" else "Téléphone", "Android", AddedBy.Device("Chambre"))
        if (isBack) {
            returning = setOf("c3")
            if (isCut) cut = setOf("c3")
            members = devices.map { VaultMember(it.id, it.name, it.platform, isActive = true, isThisOne = false, addedBy = mapOf("b2" to "a1", "c3" to "b2")[it.id]) }
        }
    }

    /** What joining gives. */
    private var outcome = RestoreOutcome.OTHERS_OUT

    private var host: VaultMember? = null
    private val storages = object : Storages {
        override val hosts get() = flowOf(listOfNotNull(host))

        override suspend fun settleHost(host: String, isToLeave: Boolean) = Unit

        override suspend fun connect(origin: String, code: String, words: String, seen: SeenDevices?, without: Set<String>): PutOutcome = PutOutcome.DevicesToSee(
            SeenDevices(
                "", "", VaultDevice("a1", "Salon", "Android TV"),
                listOf(VaultDevice("b2", "Chambre", "Fire TV", AddedBy.Words), VaultDevice("c3", "Bureau", "Android TV", AddedBy.Device("Salon")), VaultDevice("d4", "Téléphone", "Android")),
            ),
        )

        override suspend fun connect(origin: String, code: String, keys: FreshKeys): PutOutcome = error("nothing was made here")

        override suspend fun find(origin: String, words: String, isInPlace: Boolean): FoundReading =
            taken()?.read(origin, words) ?: FakeRestores().apply { refusals = listOfNotNull(refusal); outcome = this@StorageScreenshotTest.outcome; from = DevicesFrom.SPOILED_STORAGE; isEndUnreadable = true; isUnlikeHeld = true; returning = setOf("a1") }.read(origin, words)

        override suspend fun meet(origin: String, code: String, isInPlace: Boolean): Meeting = Meeting.Met(Other())

        override suspend fun originOf(qrCode: String): CodeOrigin = error("a TV has no camera")

        override suspend fun scan(qrCode: String, isInPlace: Boolean): Meeting = error("a TV has no camera")

        override suspend fun showCode(isInPlace: Boolean) = CodeShowing.Shown(FakeQrToRead(QR).also { shown = it })
    }

    private var shown: FakeQrToRead? = null

    private class Other : OtherDevice {
        override val code = "042917"
        override val origin = "https://coffre.example.org"
        override val asksUser = true

        override suspend fun join() = null

        override suspend fun refuse() = Unit

        override fun close() = Unit
    }

    @Composable
    private fun Storage(language: String, state: VaultState, used: UsedStorage? = null, kept: KeptKeys? = null, direction: LayoutDirection = LayoutDirection.Ltr) = InterfaceLanguage(language) {
        CompositionLocalProvider(LocalLayoutDirection provides direction) { AppScreen { StorageScreen(state, used, storages, onChanged = {}, onTop = {}, onAddDevice = {}, kept = kept) } }
    }

    private fun press(text: String) {
        // The screens shown before are still there, with the same letters.
        compose.onAllNodes(hasText(text) and hasClickAction()).onLast().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun toTheShortCode(language: String) {
        press(JOIN.getValue(language))
        press(PAST_THE_CODE.getValue(language))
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

    private fun toTheAnswers(language: String) {
        press(JOIN.getValue(language))
        press(PAST_THE_CODE.getValue(language))
        compose.onAllNodes(hasSetTextAction()).onLast().performTextReplacement("coffre.example.org")
        press(BY_WORDS.getValue(language))
        typeAll()
    }

    private fun keep(device: String, language: String) = answer(device, KEEPS.getValue(language))

    private fun answer(device: String, answer: String) {
        // By its whole name: the button under the remote comes after the other one.
        compose.onAllNodes(hasContentDescription("$device, $answer") and hasClickAction()).onLast().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    /** With all that is said of it. One of them keeps its place, the other one, which was taken out already, is still to answer for. */
    @Test
    fun theDevicesOfASpoiledStorageInEachLanguage() = LANGUAGES.forEach { language ->
        screenshot("storage-spoiled-$language", then = {
            toTheAnswers(language)
            keep("Chambre · Fire TV", language)
        }) { Storage(language, VaultState.NONE) }
    }

    private fun takenOut(name: String, language: String, direction: LayoutDirection = LayoutDirection.Ltr) {
        isTakenOut = true
        screenshot(name, then = { toTheAnswers(language) }) { Storage(language, VaultState.NONE, direction = direction) }
    }

    @Test
    fun whoeverTookThisDeviceOutInEachLanguage() = LANGUAGES.forEach { takenOut("storage-taken-out-$it", it) }

    @Test
    fun whoeverTookThisDeviceOutRightToLeft() = takenOut("storage-taken-out-rtl", "fr", LayoutDirection.Rtl)

    @Test
    fun whoeverTookThisDeviceOutInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        takenOut("storage-taken-out-large", "de")
    }

    @Test
    fun aSuspectToKeepInEachLanguage() = LANGUAGES.forEach { language ->
        isTakenOut = true
        screenshot("storage-suspect-$language", then = {
            toTheAnswers(language)
            press("Téléphone · Android")
        }) { Storage(language, VaultState.NONE) }
    }

    @Test
    fun whoeverLetInTheOneThatTookThisDeviceOutInEachLanguage() = LANGUAGES.forEach { language ->
        isTakenOut = true
        screenshot("storage-let-in-$language", then = {
            toTheAnswers(language)
            repeat(2) { press("Salon · Android TV") }
        }) { Storage(language, VaultState.NONE) }
    }

    /** The first one is taken out: of the one that it let in, the user is asked whether it stays. */
    private fun aGuest(name: String, language: String) {
        isChain = true
        screenshot(name, then = {
            toTheAnswers(language)
            press("Salon · Android TV")
            press("Chambre · Fire TV")
        }) { Storage(language, VaultState.NONE) }
    }

    @Test
    fun aGuestOfOneThatIsTakenOut() = listOf("fr", "de").forEach { aGuest("storage-guest-$it", it) }

    @Test
    fun aGuestOfOneThatIsTakenOutInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        aGuest("storage-guest-large", "de")
    }

    /** What going with it looks like, in the list. */
    @Test
    fun thoseThatGoWithOneThatIsTakenOut() {
        isChain = true
        screenshot("storage-along", then = {
            toTheAnswers("fr")
            press("Salon · Android TV")
        }) { Storage("fr", VaultState.NONE) }
    }

    /** The longest question there is: the two answers are still on the screen. */
    @Test
    fun aQuestionAboutOneOfTwoOfTheSameNameInLargerTexts() {
        isTakenOut = true
        isNamedTwice = true
        RuntimeEnvironment.setFontScale(2f)
        screenshot("storage-same-name-large", then = {
            toTheAnswers("de")
            repeat(2) { press("Salon · Android TV") }
        }) { Storage("de", VaultState.NONE) }
    }

    /** All that may be doubted of a single one: whoever let it in took this device out, and the user takes that one out by its name. */
    private fun severalDoubts(name: String, language: String) {
        isTakenOut = true
        isBack = true
        screenshot(name, then = {
            toTheAnswers(language)
            press("Chambre · Fire TV")
            press(PUT_BACK_NO.getValue(language))
            press("Téléphone · Android")
        }) { Storage(language, VaultState.NONE) }
    }

    @Test
    fun aDeviceDoubtedForSeveralReasons() = listOf("fr", "de").forEach { severalDoubts("storage-doubts-$it", it) }

    @Test
    fun aDeviceDoubtedForSeveralReasonsInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        severalDoubts("storage-doubts-large", "de")
    }

    /** What is to be done of it once it is kept is said too, below all that is doubted. */
    @Test
    fun aDeviceToAddAgainOnceItIsKept() {
        isCut = true
        listOf("fr", "de").forEach { severalDoubts("storage-cut-$it", it) }
    }

    @Test
    fun aDeviceToAddAgainOnceItIsKeptInLargerTexts() {
        isCut = true
        RuntimeEnvironment.setFontScale(2f)
        severalDoubts("storage-cut-large", "de")
    }

    @Test
    fun aDeviceToPutBackInEachLanguage() = LANGUAGES.forEach { language ->
        screenshot("storage-back-$language", then = {
            toTheAnswers(language)
            keep("Salon · Android TV", language)
        }) { Storage(language, VaultState.NONE) }
    }

    private fun refused(name: String, reading: JoinReading, language: String, direction: LayoutDirection = LayoutDirection.Ltr) {
        refusal = reading.asRefusal()
        screenshot(name, then = { toTheAnswers(language) }) { Storage(language, VaultState.NONE, direction = direction) }
    }

    @Test
    fun aVaultOfALaterVersionInEachLanguage() = LANGUAGES.forEach { refused("storage-newer-$it", JoinReading.NewerFormat, it) }

    @Test
    fun wordsThatChangedSinceInEachLanguage() = LANGUAGES.forEach { refused("storage-former-$it", JoinReading.FormerWords, it) }

    /** What the words found wrong, where it takes the most room. */
    @Test
    fun whatTheWordsFoundWrongInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("storage-spoiled-large", then = { toTheAnswers("de") }) { Storage("de", VaultState.NONE) }
        screenshot("storage-back-large", then = { toTheAnswers("de"); keep("Salon · Android TV", "de") }) { Storage("de", VaultState.NONE) }
        refused("storage-newer-large", JoinReading.NewerFormat, "de")
        refused("storage-former-large", JoinReading.FormerWords, "de")
    }

    @Test
    fun whatTheWordsFoundWrongRightToLeft() {
        val direction = LayoutDirection.Rtl
        screenshot("storage-spoiled-rtl", then = { toTheAnswers("fr"); keep("Chambre · Fire TV", "fr") }) { Storage("fr", VaultState.NONE, direction = direction) }
        screenshot("storage-back-rtl", then = { toTheAnswers("fr"); keep("Salon · Android TV", "fr") }) { Storage("fr", VaultState.NONE, direction = direction) }
        refused("storage-newer-rtl", JoinReading.NewerFormat, "fr", direction)
        refused("storage-former-rtl", JoinReading.FormerWords, "fr", direction)
    }

    /** The storage stopped answering once the others were cut off. */
    private fun othersOut(name: String, language: String, direction: LayoutDirection = LayoutDirection.Ltr) = screenshot(name, then = {
        toTheAnswers(language)
        answer("Salon · Android TV", LOSES.getValue(language))
        answer("Chambre · Fire TV", LOSES.getValue(language))
        press(GO.getValue(language))
    }) { Storage(language, VaultState.NONE, direction = direction) }

    @Test
    fun theOthersCutOffAloneInEachLanguage() = LANGUAGES.forEach { othersOut("storage-others-$it", it) }

    @Test
    fun theOthersCutOffAloneWhereItTakesTheMostRoom() {
        othersOut("storage-others-rtl", "fr", LayoutDirection.Rtl)
        RuntimeEnvironment.setFontScale(2f)
        othersOut("storage-others-large", "de")
    }

    /** The answer was lost as they were being cut off. */
    @Test
    fun theOthersWhoMayBeCutOffInEachLanguage() {
        outcome = RestoreOutcome.OTHERS_MAY_BE_OUT
        LANGUAGES.forEach { othersOut("storage-maybe-$it", it) }
    }

    @Test
    fun theOthersWhoMayBeCutOffWhereItTakesTheMostRoom() {
        outcome = RestoreOutcome.OTHERS_MAY_BE_OUT
        othersOut("storage-maybe-rtl", "fr", LayoutDirection.Rtl)
        RuntimeEnvironment.setFontScale(2f)
        othersOut("storage-maybe-large", "de")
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
    fun aStorageInUseInEachLanguage() = LANGUAGES.forEach { inUse("storage-used-$it", it) }

    @Test
    fun aStorageInUseInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        inUse("storage-used-large", "de")
        fresh("storage-fresh-large", "de")
        askedAgain("storage-again-large", "de")
        screenshot("storage-address-large", then = {
            press(CONNECT.getValue("de"))
            press(NEXT.getValue("de"))
        }) { Storage("de", VaultState.OPEN) }
        screenshot("storage-clock-large") { Storage("de", VaultState.OPEN, UsedStorage("https://coffre.example.org", SyncState.WRONG_CLOCK)) }
    }

    @Test
    fun aStorageForAVaultThatWasJustMadeInEachLanguage() = LANGUAGES.forEach { fresh("storage-fresh-$it", it) }

    /** With what is said of a code that is missing. */
    @Test
    fun theWordsThatAreAskedForAfterAllInEachLanguage() = LANGUAGES.forEach { askedAgain("storage-again-$it", it) }

    private fun askedAgain(name: String, language: String) = KeptKeys(CoroutineScope(Dispatchers.Unconfined), { Duration.ZERO }).run {
        keep(FakeKeys())
        screenshot(name, then = {
            press(CONNECT.getValue(language))
            compose.runOnUiThread { forget() }
            press(NEXT.getValue(language))
        }) { Storage(language, VaultState.OPEN, kept = this) }
    }

    private fun fresh(name: String, language: String) = KeptKeys(CoroutineScope(Dispatchers.Unconfined), { Duration.ZERO }).run {
        keep(FakeKeys())
        screenshot(name) { Storage(language, VaultState.OPEN, kept = this) }
        forget()
    }

    private fun inUse(name: String, language: String) = screenshot(name) { Storage(language, VaultState.OPEN, UsedStorage("https://coffre.example.org", SyncState.UP_TO_DATE)) }

    private fun hostAskedToLeave(name: String, language: String) {
        host = VaultMember("b2", "Chambre", "Fire TV", isActive = true, isThisOne = false, addedBy = null)
        screenshot(name) { Storage(language, VaultState.OPEN, UsedStorage("https://coffre.example.org", SyncState.UP_TO_DATE)) }
    }

    @Test
    fun theHostAskedToLeaveInEachLanguage() = LANGUAGES.forEach { hostAskedToLeave("storage-host-$it", it) }

    @Test
    fun theHostAskedToLeaveInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        hostAskedToLeave("storage-host-large", "de")
    }

    private fun code(name: String, language: String, direction: LayoutDirection = LayoutDirection.Ltr, then: () -> Unit = {}) =
        screenshot(name, then = { press(JOIN.getValue(language)); then() }) { Storage(language, VaultState.NONE, direction = direction) }

    @Test
    fun aQrCodeInEachLanguage() = LANGUAGES.forEach { code("storage-shown-$it", it) }

    @Test
    fun aQrCodeWhereItTakesTheMostRoom() {
        code("storage-shown-rtl", "fr", LayoutDirection.Rtl)
        code("storage-shown-again", "de") { come(CodeOutcome.Another(Res.string.vault_shown_used)) }
        RuntimeEnvironment.setFontScale(2f)
        code("storage-shown-large", "de")
    }

    private fun come(outcome: CodeOutcome) {
        compose.runOnUiThread { checkNotNull(shown).heard.complete(outcome) }
        compose.waitForIdle()
    }

    @Test
    fun theAddressForAQrCodeInEachLanguage() = LANGUAGES.forEach { language -> code("storage-shown-address-$language", language) { press(TO_THE_ADDRESS.getValue(language)) } }

    @Test
    fun theCodesOfAPhoneToCompareInEachLanguage() = LANGUAGES.forEach { language -> code("storage-shown-compare-$language", language) { come(CodeOutcome.Met(Other())) } }

    @Test
    fun theCodesOfAPhoneToCompareInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        code("storage-shown-compare-large", "de") { come(CodeOutcome.Met(Other())) }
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
        val PAST_THE_CODE = mapOf(
            "en" to "Short code or 24 words", "fr" to "Code court ou 24 mots", "nl" to "Korte code of 24 woorden", "de" to "Kurzer Code oder 24 Wörter", "es" to "Código corto o 24 palabras",
        )
        val TO_THE_ADDRESS = mapOf(
            "en" to "Type the address shown on the phone", "fr" to "Taper l’adresse affichée sur le téléphone", "nl" to "Het adres op de telefoon overnemen",
            "de" to "Auf dem Telefon angezeigte Adresse eingeben", "es" to "Escribir la dirección que muestra el teléfono",
        )

        /** As long as a real one, and nobody's. */
        val QR = "QORVEL:" + "AZaz09-_".repeat(18)
        val PUT_BACK_NO = mapOf("fr" to "Non, il perd sa place", "de" to "Nein, es verliert seinen Platz")
        val KEEPS = mapOf(
            "en" to "Keeps its place", "fr" to "Garde sa place", "nl" to "Behoudt zijn plaats", "de" to "Behält seinen Platz", "es" to "Conserva su lugar",
        )
        val LOSES = mapOf(
            "en" to "Loses its place", "fr" to "Perd sa place", "nl" to "Verliest zijn plaats", "de" to "Verliert seinen Platz", "es" to "Pierde su lugar",
        )
        val GO = mapOf(
            "en" to "Join the vault", "fr" to "Rejoindre le coffre", "nl" to "Bij de kluis komen", "de" to "Dem Tresor beitreten", "es" to "Unirse a la caja fuerte",
        )
        val NEXT = mapOf("en" to "Continue", "fr" to "Continuer", "nl" to "Doorgaan", "de" to "Weiter", "es" to "Continuar")
        val BY_WORDS = mapOf(
            "en" to "With my 24 words", "fr" to "Avec mes 24 mots", "nl" to "Met mijn 24 woorden", "de" to "Mit meinen 24 Wörtern", "es" to "Con mis 24 palabras",
        )
        val BY_CODE = mapOf(
            "en" to "With a short code from another device", "fr" to "Avec le code court d’un autre appareil", "nl" to "Met de korte code van een ander apparaat",
            "de" to "Mit dem kurzen Code eines anderen Geräts", "es" to "Con el código corto de otro dispositivo",
        )
        val LANGUAGES = JOIN.keys
    }
}
