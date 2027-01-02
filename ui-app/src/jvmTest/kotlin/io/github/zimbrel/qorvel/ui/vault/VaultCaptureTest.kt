package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.backup.AutomaticBackupState
import io.github.zimbrel.qorvel.core.backup.BackupFile
import io.github.zimbrel.qorvel.core.backup.FormerBackups
import io.github.zimbrel.qorvel.core.sync.JournalWarning
import io.github.zimbrel.qorvel.core.sync.KeyringIssue
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import io.github.zimbrel.qorvel.core.vault.DevicesShown
import io.github.zimbrel.qorvel.core.vault.InvitationReading
import io.github.zimbrel.qorvel.core.vault.ShortCodes
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_backup_imported
import io.github.zimbrel.qorvel.tv.vault.AddDeviceFlow
import io.github.zimbrel.qorvel.tv.vault.CodeOutcome
import io.github.zimbrel.qorvel.tv.vault.CodeShowing
import io.github.zimbrel.qorvel.tv.vault.FakeHouseholdDevices
import io.github.zimbrel.qorvel.tv.vault.FakeQrToRead
import io.github.zimbrel.qorvel.tv.vault.FakeTwins
import io.github.zimbrel.qorvel.tv.vault.Opening
import io.github.zimbrel.qorvel.tv.vault.Said
import io.github.zimbrel.qorvel.tv.vault.StorageFlow
import io.github.zimbrel.qorvel.tv.vault.StorageGoal
import io.github.zimbrel.qorvel.tv.vault.TwinPair
import io.github.zimbrel.qorvel.tv.vault.Untold
import io.github.zimbrel.qorvel.ui.AppPage
import io.github.zimbrel.qorvel.ui.AppRootAt
import io.github.zimbrel.qorvel.ui.CameraPermission
import io.github.zimbrel.qorvel.ui.LocalQrReader
import io.github.zimbrel.qorvel.ui.LocalSecretClipboard
import io.github.zimbrel.qorvel.ui.LocalViewerLocale
import io.github.zimbrel.qorvel.ui.TestAppData
import io.github.zimbrel.qorvel.ui.capture
import io.github.zimbrel.qorvel.ui.settings.InputHelp
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.time.Duration
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking

/** The way into a vault on a phone, with large texts, and in the window of a computer. Its words, its codes and its address open nothing. */
class VaultCaptureTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val storages = FakeStorages()
    private val flow = StorageFlow(scope, storages) {}
    private val clipboard = FakeClipboard()
    private val making = NewVaultFlow(scope, { FakeWords() }, copied = CopiedWords(scope, clipboard, flowOf(true)) { Duration.ZERO }) {}
    private val backups = FakeBackups()
    private var backup: BackupFlow? = null
    private val restores = FakeRestores()
    private val restoring = RestoreFlow(scope, restores) {}
    private var makes = false
    private var isGuide = false
    private var camera: FakeQrReader? = null
    private val devices = FakeHouseholdDevices()
    private var adding: DeviceAdding? = null
    private val listed = ListedDevices(scope, devices, Untold())
    private var isListed = false
    private var importing: RestoreFlow? = null
    private val onAComputer = StorageFlow(scope, storages, showsCode = true) {}
    private var isOnAComputer = false
    private var held = HeldVault(VaultState.NONE, null)
    private var exchange = SyncState.STOPPED
    private var warnings = emptySet<JournalWarning>()

    @AfterTest
    fun stop() = scope.cancel()

    private fun shown(name: String, width: Int = 360, height: Int = 760, fontScale: Float = 1f, language: String = "fr", direction: LayoutDirection = LayoutDirection.Ltr) {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag(language))
        try {
            capture(name, width, height, fontScale, direction) {
                CompositionLocalProvider(LocalViewerLocale provides Locale.forLanguageTag(language), LocalSecretClipboard provides clipboard, LocalQrReader provides camera) { if (makes) NewVaultPage(making) else if (isGuide) LinkGuidePage(held.origin) {} else VaultPane(held, exchange, if (isOnAComputer) onAComputer else flow, making, onClose = {}, backup, restoring = restoring, adding = adding, warnings = warnings, listed = listed.takeIf { isListed }, importing = importing) }
            }
        } finally {
            Locale.setDefault(before)
        }
    }

    private fun address(goal: StorageGoal = StorageGoal.JOIN) = flow.start(goal, "https://coffre.example.org")

    private fun code(typed: Int) {
        address()
        flow.useCode()
        ShortCodes.CHARACTERS.takeLast(ShortCodes.LENGTH).take(typed).forEach(flow::type)
    }

    private fun words(count: Int) {
        address()
        flow.next()
        FakeStorages.WORDS.take(count).forEach(flow::choose)
    }

    private fun twins(name: String, width: Int = 360, height: Int = 760, fontScale: Float = 1f, language: String = "fr", direction: LayoutDirection = LayoutDirection.Ltr, content: @Composable () -> Unit) {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag(language))
        try {
            capture(name, width, height, fontScale, direction) { CompositionLocalProvider(LocalViewerLocale provides Locale.forLanguageTag(language), content = content) }
        } finally {
            Locale.setDefault(before)
        }
    }

    @Composable
    private fun Twins(vararg pairs: TwinPair) = TwinsPage(remember { FakeTwins(*pairs) }, pass = null, onLocked = {}) {}

    @Composable
    private fun Notice() = Box(contentAlignment = Alignment.BottomCenter) { TwinsNoticePanel(onSee = {}, onLater = {}) }

    @Test fun twinSourcesAt360() = twins("twins-sources-360") { Twins(FakeTwins.sources()) }

    @Test fun twinSourcesInGermanWithLargeTexts() = twins("twins-sources-360-de-text130", height = 1000, fontScale = 1.3f, language = "de") { Twins(FakeTwins.sources()) }

    @Test fun twinSourcesFromRightToLeft() = twins("twins-sources-360-rtl", direction = LayoutDirection.Rtl) { Twins(FakeTwins.sources()) }

    @Test fun twinProfilesOnAComputer() = twins("twins-profiles-1280", 1280, 800) { Twins(FakeTwins.profiles()) }

    @Test fun twinProfilesInGermanOnATablet() = twins("twins-profiles-800-de", 800, 800, language = "de") { Twins(FakeTwins.profiles()) }

    @Test fun noTwinAt360() = twins("twins-none-360") { Twins() }

    @Test fun noticeOfTwinsAt360() = twins("twins-notice-360") { Notice() }

    @Test fun noticeOfTwinsInGermanWithLargeTexts() = twins("twins-notice-360-de-text130", fontScale = 1.3f, language = "de") { Notice() }

    @Test fun startAt360() = shown("vault-start-360")

    @Test fun startInGermanWithLargeTexts() = shown("vault-start-360-de-text130", fontScale = 1.3f, language = "de")

    @Test fun startFromRightToLeft() = shown("vault-start-360-rtl", direction = LayoutDirection.Rtl)

    private fun guide(origin: String?) { isGuide = true; held = HeldVault(VaultState.OPEN, origin) }

    @Test fun guideAt360() { guide(null); shown("vault-guide-360", height = 2000) }

    @Test fun guideOfALinkedDeviceInGermanWithTheLargestTexts() { guide("https://coffre.example.org"); shown("vault-guide-360-de-text200", height = 6000, fontScale = 2f, language = "de") }

    @Test fun guideOnATablet() { guide("https://coffre.example.org"); shown("vault-guide-800", 800, 1500) }

    @Test fun withoutAStorageAt360() { held = HeldVault(VaultState.OPEN, null); shown("vault-no-storage-360") }

    @Test fun linkedAt360() {
        held = HeldVault(VaultState.OPEN, "https://coffre.example.org")
        exchange = SyncState.UP_TO_DATE
        adding = DeviceAdding(scope, devices, Untold())
        shown("vault-linked-360")
    }

    @Test fun codeOfTheStorageAt360() { address(StorageGoal.CONNECT); shown("vault-address-code-360") }

    @Test fun usedAt360() {
        held = HeldVault(VaultState.OPEN, "https://coffre.example.org")
        exchange = SyncState.UP_TO_DATE
        shown("vault-used-360")
    }

    @Test fun refusedInGermanWithLargeTexts() {
        held = HeldVault(VaultState.OPEN, "https://coffre.example.org")
        exchange = SyncState.REFUSED
        shown("vault-refused-360-de-text130", height = 1000, fontScale = 1.3f, language = "de")
    }

    @Test fun addressAt360() { address(); shown("vault-address-360") }

    @Test fun addressInDutchWithLargeTexts() { address(); shown("vault-address-360-nl-text130", fontScale = 1.3f, language = "nl") }

    @Test fun codeAt360() { code(4); shown("vault-code-360") }

    @Test fun codeInGermanWithLargeTexts() { code(4); shown("vault-code-360-de-text130", height = 900, fontScale = 1.3f, language = "de") }

    @Test fun waitingAt360() { storages.gate = CompletableDeferred(); code(ShortCodes.LENGTH); shown("vault-waiting-360") }

    @Test fun compareAt360() { code(ShortCodes.LENGTH); shown("vault-compare-360") }

    @Test fun compareInSpanishWithLargeTexts() { code(ShortCodes.LENGTH); shown("vault-compare-360-es-text130", fontScale = 1.3f, language = "es") }

    @Test fun wordsAt360() { words(6); "ab".forEach(flow.words::type); shown("vault-words-360") }

    @Test fun wordsInGermanWithLargeTexts() { words(6); "ab".forEach(flow.words::type); shown("vault-words-360-de-text130", height = 900, fontScale = 1.3f, language = "de") }

    @Test fun wrongWordsWithLargeTexts() { storages.refusal = Opening.WrongWords; words(24); shown("vault-wrong-360-text130", height = 1100, fontScale = 1.3f) }

    @Test fun devicesAt360() { words(24); flow.answer(storages.devices[1], isKept = false); shown("vault-devices-360") }

    @Test fun devicesInGermanWithLargeTexts() { words(24); shown("vault-devices-360-de-text130", height = 1000, fontScale = 1.3f, language = "de") }

    @Test fun putBackAt360() { storages.returning = setOf("b2"); words(24); flow.answer(storages.devices[1], isKept = true); shown("vault-put-back-360") }

    @Test fun wordsOnATablet() { words(6); "ab".forEach(flow.words::type); shown("vault-words-800", 800, 1000) }

    private fun making(steps: NewVaultFlow.() -> Unit) { makes = true; making.steps() }

    @Test fun beforeAt360() { making {}; shown("vault-new-360") }

    @Test fun beforeInGermanWithLargeTexts() { making { show(); restart() }; shown("vault-new-360-de-text130", height = 1000, fontScale = 1.3f, language = "de") }

    @Test fun allTheWordsAt400() { making { show() }; shown("vault-new-words-400", width = 400, height = 1100) }

    @Test fun allTheWordsAt360InAWindowOfAPhone() { making { show() }; shown("vault-new-words-360") }

    @Test fun copiedWordsInGermanWithLargeTexts() { making { show(); copy() }; shown("vault-new-words-360-de-text130", height = 1700, fontScale = 1.3f, language = "de") }

    @Test fun allTheWordsInSpanishWithTheLargestTexts() { making { show() }; shown("vault-new-words-360-es-text200", height = 2500, fontScale = 2f, language = "es") }

    @Test fun copiedWordsInDutch() { making { show(); copy() }; shown("vault-new-words-400-nl", width = 400, height = 1200, language = "nl") }

    @Test fun copiedWordsInFrench() { making { show(); copy() }; shown("vault-new-words-400-fr", width = 400, height = 1200, language = "fr") }

    @Test fun leavingInGermanWithLargeTexts() { making { show(); back() }; shown("vault-new-leave-360-de-text130", fontScale = 1.3f, language = "de") }

    @Test fun allTheWordsOnAComputer() { making { show() }; shown("vault-new-words-computer-1000", 1000, 800) }

    @Test fun whatIsPastedIsNoCodeInGermanWithLargeTexts() { address(); flow.next(); flow.paste("nothing"); shown("vault-pasted-360-de-text130", height = 1000, fontScale = 1.3f, language = "de") }

    private fun backup(place: BackupPlace = BackupPlace.Own, state: AutomaticBackupState = AutomaticBackupState()) {
        held = HeldVault(VaultState.OPEN, "https://coffre.example.org")
        exchange = SyncState.UP_TO_DATE
        backups.folders.at = place
        backups.automatic.value = state
        backup = BackupFlow(scope, backups)
    }

    @Test fun backupAt360() { backup(); shown("vault-backup-360", height = 1000) }

    @Test fun backupThatFailsInGermanWithLargeTexts() {
        backup(BackupPlace.Gone, AutomaticBackupState(WRITTEN, AutomaticBackupState.Failure.FOLDER))
        shown("vault-backup-360-de-text130", height = 1500, fontScale = 1.3f, language = "de")
    }

    @Test fun formerBackupsAt360() {
        backups.former = FormerBackups(listOf(BackupFile("a.qorvel", WRITTEN)), isReplaced = true)
        backup(BackupPlace.Chosen("Clé USB"), AutomaticBackupState(WRITTEN))
        shown("vault-backup-former-360", height = 1200)
    }

    @Test fun backupOnAComputer() { backup(BackupPlace.Chosen("/media/disque/Sauvegardes"), AutomaticBackupState(WRITTEN)); shown("vault-backup-computer-1000", 1000, 800) }

    private fun files() { restoring.show(isInPlace = false); restoring.chooseFolder("Clé USB") }

    private fun found() { files(); restoring.choose(FakeRestores.FILES[0]); FakeStorages.WORDS.forEach(restoring::choose) }

    @Test fun lostKeysAt360() { held = HeldVault(VaultState.UNREADABLE, null); shown("vault-lost-360") }

    @Test fun noFileAt360() { restoring.show(isInPlace = false); shown("vault-restore-none-360") }

    @Test fun filesAt360() { files(); shown("vault-restore-files-360") }

    @Test fun filesInGermanWithLargeTexts() { files(); shown("vault-restore-files-360-de-text130", fontScale = 1.3f, language = "de") }

    @Test fun filesOnAComputer() { files(); shown("vault-restore-files-computer-1000", 1000, 700) }

    @Test fun restoredDevicesAt360() { found(); shown("vault-restore-devices-360") }

    @Test fun restoredDevicesInDutchWithLargeTexts() { found(); shown("vault-restore-devices-360-nl-text130", height = 1100, fontScale = 1.3f, language = "nl") }

    @Test fun leavingARestoreInSpanishWithLargeTexts() { found(); restoring.back(); shown("vault-restore-leave-360-es-text130", fontScale = 1.3f, language = "es") }

    @Test fun folderToKeepInGermanWithLargeTexts() { found(); restoring.restore(); shown("vault-restore-folder-360-de-text130", height = 900, fontScale = 1.3f, language = "de") }

    /** On its way to add a device, past [steps]. */
    private fun adding(steps: AddDeviceFlow.() -> Unit = {}) {
        held = HeldVault(VaultState.OPEN, "https://coffre.example.org")
        exchange = SyncState.UP_TO_DATE
        adding = DeviceAdding(scope, devices, Untold()).also { it.start(); it.flow.steps() }
    }

    private fun scanning(permission: CameraPermission = CameraPermission.GIVEN, steps: AddDeviceFlow.() -> Unit = { scan() }) {
        camera = FakeQrReader(permission)
        adding(steps)
    }

    @Test fun waysWithACameraAt360() { scanning {}; shown("vault-add-camera-360") }

    @Test fun scanningAt360() { scanning(); shown("vault-scan-360", height = 1100) }

    @Test fun scanningInGermanWithTheLargestTexts() { scanning(); shown("vault-scan-360-de-text200", height = 2200, fontScale = 2f, language = "de") }

    @Test fun scanningWithACameraThatLooksForNothing() { scanning(); camera!!.canFocus = false; shown("vault-scan-no-focus-360", height = 1100) }

    @Test fun scanningOnATablet() { scanning(); shown("vault-scan-800", 800, 1100) }

    @Test fun cameraRefusedInDutchWithLargeTexts() { scanning(CameraPermission.BLOCKED); shown("vault-scan-blocked-360-nl-text130", height = 1000, fontScale = 1.3f, language = "nl") }

    @Test fun codeThatWasReadInSpanish() { scanning { scan(); read("QORVEL:FICTIVE") }; shown("vault-scan-waiting-360-es", language = "es") }

    /** That of a device of the vault, before anything is asked of its storage. */
    private fun read(goal: StorageGoal = StorageGoal.JOIN) {
        flow.start(goal)
        flow.scan()
        flow.read("QORVEL:FICTIVE")
    }

    private fun toJoin() {
        camera = FakeQrReader()
        flow.start(StorageGoal.JOIN)
        flow.scan()
    }

    @Test fun cameraToJoinAt360() { toJoin(); shown("vault-scan-join-360", height = 1100) }

    @Test fun cameraToJoinInGermanWithLargeTexts() { toJoin(); shown("vault-scan-join-360-de-text130", height = 1400, fontScale = 1.3f, language = "de") }

    @Test fun whereACodeLeadsAt360() { read(); shown("vault-scan-agree-360") }

    @Test fun whereACodeLeadsInGermanWithTheLargestTexts() { read(StorageGoal.JOIN_IN_PLACE); shown("vault-scan-agree-360-de-text200", height = 2200, fontScale = 2f, language = "de") }

    private fun comes() { devices.coming.complete(InvitationReading.Met(devices.Guest("Fernseher im Wohnzimmer"))) }

    @Test fun addingAt400() { adding(); shown("vault-add-400", 400) }

    @Test fun addingInGermanWithLargeTexts() { adding(); shown("vault-add-400-de-text130", 400, fontScale = 1.3f, language = "de") }

    @Test fun codeToGiveAt400() { adding { show(isTyped = true) }; shown("vault-add-code-400", 400) }

    @Test fun codeToGiveInGermanWithLargeTexts() { adding { show(isTyped = true) }; shown("vault-add-code-400-de-text130", 400, fontScale = 1.3f, language = "de") }

    @Test fun qrCodeInGermanWithLargeTexts() { adding { show(isTyped = false) }; shown("vault-add-qr-400-de-text130", 400, 900, fontScale = 1.3f, language = "de") }

    @Test fun codesToCompareAt400() { adding { show(isTyped = true) }; comes(); shown("vault-add-compare-400", 400) }

    @Test fun codesToCompareInGermanWithLargeTexts() { adding { show(isTyped = true) }; comes(); shown("vault-add-compare-400-de-text130", 400, fontScale = 1.3f, language = "de") }

    @Test fun addedInGermanWithLargeTexts() { isListed = true; adding { show(isTyped = true) }; comes(); adding!!.flow.agree(); shown("vault-added-400-de-text130", 400, fontScale = 1.3f, language = "de") }

    @Test fun codeToGiveOnAComputer() { adding { show(isTyped = true) }; shown("vault-add-code-computer-1000", 1000, 700) }

    @Test fun wayToAddAt400() { adding(); adding!!.leave(); shown("vault-add-door-400", 400) }

    /** On the list of the devices, past [steps]. */
    private fun listing(steps: ListedDevices.() -> Unit = {}) {
        held = HeldVault(VaultState.OPEN, "https://coffre.example.org")
        exchange = SyncState.UP_TO_DATE
        adding = DeviceAdding(scope, devices, Untold())
        isListed = true
        listed.open()
        listed.steps()
    }

    private fun change(change: DevicesShown.() -> DevicesShown) { devices.shown.value = devices.shown.value.change() }

    @Test fun listedAt360() { listing(); shown("vault-listed-360") }

    @Test fun listedInGermanWithLargeTexts() {
        change { copy(hosts = listOf(FakeHouseholdDevices.PHONE), cut = setOf("c3"), isClockAhead = true) }
        listing()
        shown("vault-listed-360-de-text130", height = 1200, fontScale = 1.3f, language = "de")
    }

    @Test fun listedOnATablet() { listing { flow.remove(FakeHouseholdDevices.PHONE) }; shown("vault-listed-800", 800, 1000) }

    @Test fun listedOnAComputer() { listing(); shown("vault-listed-computer-1000", 1000, 700) }

    @Test fun listedFromRightToLeft() { listing(); shown("vault-listed-360-rtl", direction = LayoutDirection.Rtl) }

    @Test fun whetherToTakeOneOutAt360() { listing { look(FakeHouseholdDevices.PHONE) }; shown("vault-remove-360") }

    @Test fun whetherToTakeOneOutInGermanWithLargeTexts() { listing { look(FakeHouseholdDevices.PHONE) }; shown("vault-remove-360-de-text130", height = 1100, fontScale = 1.3f, language = "de") }

    @Test fun takenOutElsewhereAt360() { change { copy(issue = KeyringIssue(KeyringIssue.Kind.LEFT_OUT, setOf("b2"))) }; listing(); shown("vault-left-out-360") }

    @Test fun whetherOneComesBackInSpanishWithLargeTexts() {
        change { copy(issue = KeyringIssue(KeyringIssue.Kind.RETURNED, setOf("b2"))) }
        listing()
        shown("vault-returned-360-es-text130", height = 1100, fontScale = 1.3f, language = "es")
    }

    @Test fun takingBackAt360() {
        change { copy(issue = KeyringIssue(KeyringIssue.Kind.LEFT_OUT, setOf("b2"))) }
        listing { flow.startTakingBack(); FakeStorages.WORDS.forEach(flow.takeBack::choose) }
        shown("vault-take-back-360", height = 900)
    }

    @Test fun wayToTheListWhereTheVaultWentOnWithoutThisDevice() {
        listing { back() }
        exchange = SyncState.KEYRING_BEHIND
        shown("vault-behind-360")
    }

    private fun importing(steps: RestoreFlow.() -> Unit) {
        restores.refusal = Opening.Opened(listOf(Said(Res.string.vault_backup_imported, isFault = false)))
        backup()
        importing = RestoreFlow(scope, restores, isImport = true) {}.also { it.show(isInPlace = false); it.steps() }
    }

    @Test fun importAt360() { importing { chooseFolder("Clé USB") }; shown("vault-import-360") }

    @Test fun importedInGermanWithLargeTexts() {
        importing { chooseFolder("Clé USB"); choose(FakeRestores.FILES[0]); FakeStorages.WORDS.forEach { choose(it) } }
        shown("vault-imported-360-de-text130", height = 1600, fontScale = 1.3f, language = "de")
    }

    /** The QR code of a computer, past [steps]. */
    private fun showing(goal: StorageGoal = StorageGoal.JOIN, code: FakeQrToRead = FakeQrToRead(FakeHouseholdDevices.QR), steps: StorageFlow.() -> Unit = {}) {
        isOnAComputer = true
        storages.toShow += CodeShowing.Shown(code)
        onAComputer.start(goal)
        onAComputer.steps()
    }

    @Test fun codeOfAComputer() { showing(); shown("vault-shown-computer-1000", 1000, 800) }

    @Test fun codeOfANarrowWindowInGermanWithLargeTexts() { showing(StorageGoal.JOIN_IN_PLACE); shown("vault-shown-400-de-text130", 400, 1200, fontScale = 1.3f, language = "de") }

    @Test fun addressTypedOnAComputer() { showing { typeAddress() }; shown("vault-shown-address-computer-1000", 1000, 600) }

    @Test fun codeToCompareOnAComputer() {
        showing(code = FakeQrToRead().also { it.heard.complete(CodeOutcome.Met(storages.Other("https://coffre.example.org", asksUser = true))) })
        shown("vault-shown-compare-computer-1000", 1000, 600)
    }

    /** In its window, beside the sections: reached as from the settings. */
    @Test fun startOnAComputer() = computer("vault-start-computer-1280", AppPage.VAULT)

    @Test fun peopleOnAComputer() = computer("vault-people-computer-1280", AppPage.PEOPLE)

    @Test fun codeOnAComputer() { code(4); shown("vault-code-computer-1000", 1000, 700) }

    @Test fun compareOnAComputer() { code(ShortCodes.LENGTH); shown("vault-compare-computer-1000", 1000, 700) }

    @Test fun wordsOnAComputer() { words(6); "ab".forEach(flow.words::type); shown("vault-words-computer-1000", 1000, 700) }

    @Test fun devicesOnAComputer() { words(24); shown("vault-devices-computer-1000", 1000, 700) }

    private companion object {
        val WRITTEN = Instant.fromEpochSeconds(1_798_000_000)
    }

    private fun computer(name: String, page: AppPage) = TestAppData(seenInHousehold = { DeviceDescription("PC", "linux") }).use { support ->
        val before = Locale.getDefault()
        Locale.setDefault(Locale.FRENCH)
        try {
            runBlocking {
                support.data.sources.await()
                support.data.sourceManager.kept.first()
                support.data.household!!.state()
                delay(200)
            }
            capture(name, 1280, 800) {
                CompositionLocalProvider(LocalViewerLocale provides Locale.FRENCH) { AppRootAt(support.data, androidx.compose.ui.Modifier, page, offersProfiles = true, help = InputHelp.KEYS) }
            }
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test fun theStorageHasNoRoomLeft() {
        held = HeldVault(VaultState.OPEN, "https://coffre.example.org")
        exchange = SyncState.UP_TO_DATE
        warnings = setOf(JournalWarning.STORAGE_FULL)
        shown("vault-full-360")
    }
}
