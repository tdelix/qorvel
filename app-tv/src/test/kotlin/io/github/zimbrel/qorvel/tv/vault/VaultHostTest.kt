package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.backup.AutomaticBackupState
import io.github.zimbrel.qorvel.core.backup.DevicesFrom
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ProfilePins
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.sync.JournalWarning
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.vault.HouseholdDevices
import io.github.zimbrel.qorvel.core.vault.PutOutcome
import io.github.zimbrel.qorvel.core.vault.SeenDevices
import io.github.zimbrel.qorvel.core.vault.ShownWords
import io.github.zimbrel.qorvel.core.vault.VaultState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours

/** What the settings show of the vault, whose words open nothing. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-land-television-xhdpi")
class VaultHostTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val remote by lazy { RemoteRobot(compose) }
    private val words = FakeWords()
    private val vault = object : VaultAccess {
        /** Each state it is read in; it cannot be read once there is none left. */
        val states = ArrayDeque<VaultState>()
        var reads = 0
        var prepared = 0

        override var storage: HouseholdStorage? = null
        override var backups: HouseholdBackups? = null
        override var devices: ((PinPass?) -> HouseholdDevices)? = null

        override suspend fun state(): VaultState {
            reads++
            return states.removeFirst()
        }

        override suspend fun prepare(pass: PinPass?): ShownWords {
            prepared++
            return words
        }
    }
    private val restores = FakeRestores().apply { from = DevicesFrom.STORAGE }
    private var origin: String? = null
    private val exchange = MutableStateFlow(SyncState.STOPPED)
    private val warnings = MutableStateFlow(emptySet<JournalWarning>())
    private val connections = mutableListOf<List<String>>()

    /** Each gives this device its place there, as the real ones do. */
    private val storages = object : Storages {
        override suspend fun connect(origin: String, code: String, words: String, seen: SeenDevices?, without: Set<String>): PutOutcome {
            connections += listOf(origin, code, words)
            this@VaultHostTest.origin = origin
            return PutOutcome.Done
        }

        override suspend fun find(origin: String, words: String, isInPlace: Boolean): FoundReading = restores.read(origin, words).also { this@VaultHostTest.origin = origin }

        override suspend fun meet(origin: String, code: String, isInPlace: Boolean): Meeting = error("no short code here")
    }
    private var failed = 0
    private var left = 0

    private fun open(vararg states: VaultState) {
        vault.states += states
        remote.open { VaultHost(vault, pass = null, onFailed = { failed++ }, onTop = { left++ }) }
    }

    private fun openWithAStorage(vararg states: VaultState) {
        vault.storage = HouseholdStorage({ storages }, { origin }, exchange, warnings)
        open(*states)
    }

    private fun type(text: String) {
        compose.onNode(isFocused() and hasSetTextAction()).performTextInput(text)
        compose.waitForIdle()
    }

    private fun make() {
        remote.ok()
        remote.ok(24)
        listOf("window", "garden", "act").forEach(remote::word)
    }

    @Test
    fun itIsReadAgainOnceOneIsMade() {
        open(VaultState.NONE, VaultState.OPEN)
        assertEquals("it opens on what there is", 1, vault.reads)
        assertEquals("nothing is made by itself", 0, vault.prepared)
        make()
        remote.shows("Votre coffre est sur cet appareil")
        remote.showsNot("n’ouvrent pas ce coffre")
        assertEquals(2, vault.reads)
        assertTrue(words.isClosed)
        remote.back()
        assertEquals(1, left)
        assertEquals(0, failed)
    }

    /** It is written: nobody is to be told that nothing was. */
    @Test
    fun whatIsMadeIsSaidThoughItCannotBeReadAgain() {
        open(VaultState.NONE)
        make()
        remote.shows("Votre coffre est sur cet appareil")
        assertEquals(2, vault.reads)
        assertEquals(0, failed)
    }

    @Test
    fun whatCannotBeReadIsToldOnce() {
        open()
        assertEquals(1, failed)
        assertEquals(0, vault.prepared)
    }

    /** The whole way of the first device: its vault, then its storage, and how the exchange with it goes. */
    @Test
    fun aVaultThatWasMadeGoesToAStorageThenSaysHowItGoes() {
        openWithAStorage(VaultState.NONE, VaultState.OPEN, VaultState.OPEN)
        make()
        remote.shows("Votre coffre est sur cet appareil")
        remote.focusIsOn("Stockage")
        remote.ok()
        remote.focusIsOn("Connecter un stockage")
        remote.ok()
        type("coffre.example.org")
        remote.press(Key.DirectionDown)
        type("fictive-code")
        remote.press(Key.DirectionDown)
        remote.ok()
        FakeWords.WORDS.forEach(remote::word)
        assertEquals(listOf(listOf("https://coffre.example.org", "fictive-code", FakeWords.WORDS.joinToString(" "))), connections)
        assertEquals("what there is now is read", 3, vault.reads)
        remote.shows("coffre.example.org")
        remote.shows("Aucune synchronisation en ce moment.")
        exchange.value = SyncState.UP_TO_DATE
        compose.waitForIdle()
        remote.shows("Tout est synchronisé.")
        remote.back()
        remote.shows("Votre coffre est sur cet appareil")
        assertEquals("one step at a time", 0, left)
        remote.back()
        assertEquals(1, left)
    }

    /** The second one: it makes no vault, and has that of the others from then on. */
    @Test
    fun aDeviceWithoutAVaultJoinsTheOneOfTheStorage() {
        openWithAStorage(VaultState.NONE, VaultState.OPEN)
        remote.press(Key.DirectionRight)
        remote.focusIsOn("Rejoindre mon coffre")
        remote.ok(2)
        type("coffre.example.org")
        remote.press(Key.DirectionDown)
        remote.ok()
        FakeWords.WORDS.forEach(remote::word)
        remote.press(Key.DirectionDown, 2)
        remote.focusIsOn("Rejoindre le coffre")
        remote.ok()
        remote.shows("coffre.example.org")
        remote.back()
        remote.shows("Votre coffre est sur cet appareil")
        assertEquals(0, vault.prepared)
    }

    /** The keys of the device are gone: the way back is there too. */
    @Test
    fun aVaultThatCannotBeReadIsTakenBackFromTheStorage() {
        openWithAStorage(VaultState.UNREADABLE)
        remote.focusIsOn("Rejoindre mon coffre")
        remote.ok(2)
        remote.shows("Adresse du stockage")
    }

    /** The whole way, on a device that has no vault: the backup, its words, its devices, then the vault that is there from then on. */
    @Test
    fun aDeviceWithoutAVaultTakesOneBackFromABackup() {
        val passes = mutableListOf<PinPass?>()
        val backups = FakeRestores()
        vault.backups = HouseholdBackups { pass -> backups.also { passes += pass } }
        open(VaultState.NONE, VaultState.OPEN)
        remote.press(Key.DirectionRight)
        remote.focusIsOn("Reprendre une sauvegarde")
        remote.ok()
        remote.focusIsOn("qorvel-3f0c7a52.qorvel")
        remote.ok()
        FakeWords.WORDS.forEach(remote::word)
        remote.press(Key.DirectionDown, 2)
        remote.focusIsOn("Restaurer le coffre")
        remote.ok()
        remote.shows("Votre coffre est sur cet appareil")
        assertEquals(setOf("a1", "b2"), backups.vaults.single().without)
        assertEquals("what there is now is read", 2, vault.reads)
        assertEquals("one for all the screen", listOf<PinPass?>(null), passes)
        assertEquals(0, vault.prepared)
    }

    @Test
    fun whatIsWrongWithTheStorageIsSaidAsItComesAndGoes() {
        openWithAStorage(VaultState.OPEN)
        remote.showsNot(MISSING)
        warnings.value = setOf(JournalWarning.MISSING_ENTRY)
        compose.waitForIdle()
        remote.shows(MISSING)
        warnings.value = setOf(JournalWarning.STORAGE_FULL)
        compose.waitForIdle()
        remote.shows("plus de place pour ce coffre")
        remote.showsNot(MISSING)
        warnings.value = emptySet()
        compose.waitForIdle()
        remote.showsNot("plus de place pour ce coffre")
        remote.focusIsOn("Stockage")
    }

    /** A key that was taken away: nothing is kept any more, and whoever passes here is told, then led to another folder. */
    @Test
    fun backupsThatStoppedAreSaidAndTheirFolderIsChanged() {
        val kept = FakeBackups(BackupPlace.Gone)
        vault.backups = HouseholdBackups({ kept }) { restores }
        openWithAStorage(VaultState.OPEN)
        remote.showsNot("n’a pas pu être écrite")
        kept.automatic.value = AutomaticBackupState(FakeBackups.WRITTEN_AT, AutomaticBackupState.Failure.FOLDER)
        compose.waitForIdle()
        remote.shows("La dernière sauvegarde automatique n’a pas pu être écrite.")
        remote.focusIsOn("Stockage")
        remote.press(Key.DirectionRight)
        remote.focusIsOn("Sauvegarde")
        remote.ok()
        remote.shows("Dernière sauvegarde automatique : 14 juil. 2026")
        remote.shows("Le dossier que vous aviez choisi ne répond plus. Choisissez-en un autre.")
        remote.showsNot("plein, absent ou fermé")
        remote.press(Key.DirectionDown)
        remote.focusIsOn("Choisir un dossier")
        remote.press(Key.DirectionRight)
        remote.focusIsOn("Utiliser le dossier de l’app")
        remote.ok()
        remote.shows("Dossier : celui de l’app")
        kept.automatic.value = AutomaticBackupState(FakeBackups.WRITTEN_AT)
        remote.back()
        remote.showsNot("n’a pas pu être écrite")
        remote.focusIsOn("Sauvegarde")
        assertEquals("one step at a time", 0, left)
        remote.back()
        assertEquals(1, left)
    }

    /** Each Back goes one step back, the remote on what led there. */
    @Test
    fun theDevicesAreBehindTheVaultAndGiveItBack() {
        val passes = mutableListOf<PinPass?>()
        val household = FakeHouseholdDevices()
        vault.devices = { pass -> household.also { passes += pass } }
        vault.backups = HouseholdBackups({ FakeBackups(BackupPlace.Own) }) { restores }
        openWithAStorage(VaultState.OPEN)
        remote.focusIsOn("Stockage")
        remote.press(Key.DirectionRight, 2)
        remote.focusIsOn("Appareils")
        remote.ok()
        remote.shows("Les appareils de ce coffre")
        remote.focusIsOn("Ajouter un appareil")
        remote.ok()
        remote.shows("L’autre appareil a-t-il une caméra ?")
        remote.back()
        remote.focusIsOn("Ajouter un appareil")
        remote.back()
        remote.focusIsOn("Appareils")
        remote.press(Key.DirectionLeft, 2)
        remote.ok()
        remote.back()
        remote.focusIsOn("Stockage")
        assertEquals("one for all the screen", listOf<PinPass?>(null), passes)
        assertEquals(0, left)
        remote.back()
        assertEquals(1, left)
    }

    /** What is missing is said, and leads there: once there is one, the devices are where they were left. */
    @Test
    fun withoutAStorageTheDevicesSaySoAndLeadToOne() {
        val household = FakeHouseholdDevices(FakeHouseholdDevices.TV).apply { shown.value = shown.value.copy(origin = null) }
        vault.devices = { household }
        openWithAStorage(VaultState.OPEN, VaultState.OPEN)
        remote.press(Key.DirectionRight)
        remote.ok()
        remote.shows("Salon · Android TV · Cet appareil")
        remote.shows("Cet appareil est le seul du coffre.")
        remote.focusIsOn("Ajouter un appareil")
        remote.ok()
        remote.shows("Un autre appareil rejoint le coffre par un stockage. Connectez-en un d’abord.")
        remote.focusIsOn("Connecter un stockage")
        remote.ok()
        remote.shows("Stockage")
        remote.focusIsOn("Connecter un stockage")
        remote.back()
        remote.focusIsOn("Ajouter un appareil")
        remote.back()
        remote.focusIsOn("Appareils")
        assertEquals(0, left)
    }

    /** The folder is chosen in another app, and the vault is left with this one by whoever gave a PIN. */
    @Test
    fun whoeverGaveAPinGoesBackToTheFolderOfTheAppAlone() {
        val passes = mutableListOf<PinPass?>()
        val kept = FakeBackups(BackupPlace.Gone)
        vault.backups = HouseholdBackups({ pass -> kept.also { passes += pass } }) { restores }
        vault.states += VaultState.OPEN
        val pass = pass()
        remote.open { VaultHost(vault, pass, onFailed = { failed++ }, onTop = { left++ }) }
        remote.focusIsOn("Sauvegarde")
        remote.ok()
        remote.showsNot("Choisir un dossier")
        remote.press(Key.DirectionDown)
        remote.focusIsOn("Utiliser le dossier de l’app")
        assertEquals(listOf<PinPass?>(pass), passes)
    }

    @Test
    fun nothingLeadsToAStorageWhereThereIsNone() {
        open(VaultState.OPEN)
        remote.showsNot("Stockage")
        remote.showsNot("Sauvegarde")
        remote.showsNot("Appareils")
    }

    /** As a PIN gives it: nothing else does. */
    private fun pass(): PinPass {
        val driver = DriverFactory(ApplicationProvider.getApplicationContext(), "pins.db").createDriver()
        try {
            val database = createDatabase(driver)
            val profile = ProfileStore(database, Clock.System).run { ensureDefault(); all().single().id }
            val pins = ProfilePins(database, Clock.System, { 1.hours }, Dispatchers.Unconfined) { digits, salt, _ -> digits + salt }
            return runBlocking { checkNotNull(pins.create(profile, checkNotNull(Pin.of("2468")))) }
        } finally {
            driver.close()
        }
    }

    private companion object {
        const val MISSING = "n’est pas arrivé ici"
    }
}
