package io.github.zimbrel.qorvel.ui.vault

import io.github.zimbrel.qorvel.core.backup.AutomaticBackup
import io.github.zimbrel.qorvel.core.backup.ExportedFile
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.overlay.DeviceIdStore
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.sync.Viewing
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.core.vault.WordsCheck
import io.github.zimbrel.qorvel.tv.vault.FoundReading
import io.github.zimbrel.qorvel.tv.vault.IS_VAULT_OFFERED
import io.github.zimbrel.qorvel.tv.vault.Opening
import io.github.zimbrel.qorvel.ui.TestAppData
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest

/** The vault of a phone or of a PC, over the data of its app: made of nothing unless it is offered, and exchanged while the app is in front alone. */
class DeviceHouseholdTest {
    private val storage = lazy { HouseholdOnServer() }
    private val provider = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = if (request.url.encodedPath != "/list.m3u") MockResponse(code = 403, body = "Forbidden") else MockResponse(body = "#EXTM3U\n#EXTINF:-1,Chaîne 1\nhttp://stream.example.invalid/1.ts\n")
        }
        start()
    }

    @AfterTest
    fun stop() {
        if (storage.isInitialized()) storage.value.close()
        provider.close()
    }

    private fun run(body: suspend HouseholdOnServer.() -> Unit) = runBlocking(Dispatchers.Default) { withTimeout(120_000) { storage.value.body() } }

    private val TestAppData.household get() = checkNotNull(data.household)

    private suspend fun TestAppData.addSource(name: String): String {
        val typed = SourceEntry.M3u(provider.url("/list.m3u").toString()).resolve()
        return data.sources.await().add(name, typed.addresses.single(), typed.secrets)
    }

    /** The others are told of a source once its list is there. */
    private suspend fun TestAppData.addAndImport(name: String) = addSource(name).also { data.importer.await().import(it) }

    private suspend fun TestAppData.sourceNames() = data.sources.await().all().map { it.name }

    private suspend fun until(what: String, tries: Int = 300, isSo: suspend () -> Boolean) {
        repeat(tries) { if (isSo()) return else delay(100) }
        error("never: $what; the exchanges are ${storage.value.said()}")
    }

    private suspend fun HouseholdOnServer.joins(app: TestAppData, words: String) {
        val found = assertIs<FoundReading.Found>(app.household.storages().find(origin, words, isInPlace = false)).vault
        found.use {
            assertEquals(listOf("Living room"), it.devices.map { device -> device.name })
            assertEquals(RestoreOutcome.RESTORED, it.restore(emptySet(), emptySet(), emptySet(), isInPlace = false))
        }
    }

    @Test
    fun nothingIsMadeOfAVaultThatIsNotOffered() {
        assertFalse(IS_VAULT_OFFERED)
        TestAppData().use {
            it.data.firstScreenShown()
            assertNull(it.data.household)
        }
    }

    /** Whoever has no vault asks nothing of anybody: there is no storage to know of. */
    @Test
    fun anAppWithoutAVaultExchangesNothing() = run {
        val phone = app("Phone", "android")
        phone.data.firstScreenShown()
        delay(500)
        assertEquals(VaultState.NONE, phone.household.state())
        assertNull(phone.household.storage())
        assertEquals(SyncState.STOPPED, phone.household.exchangeState.value)
    }

    /** One device, one name: the vault would refuse what the clock of the records signs as another. */
    @Test
    fun theVaultHasTheVeryIdentityOfTheApp() = run {
        val phone = app("Phone", "android")
        phone.makeVault()
        val kept = DeviceIdStore(DeviceSettingStore(phone.data.database.await(), phone.clock), Dispatchers.IO).loadOrCreate().id
        assertEquals(listOf(kept.replace("-", "")), phone.household.vault.await().members().filter { it.isThisOne }.map { it.id })
    }

    @Test
    fun aPhoneThatJoinsWithTheWordsExchangesBothWays() = run {
        val pc = app("PC", "linux")
        val words = pc.makeVault()
        pc.addAndImport("Of the PC")
        pc.data.firstScreenShown()
        until("the PC told all") { pc.household.exchangeState.value == SyncState.UP_TO_DATE }

        val phone = app("Phone", "android")
        phone.data.firstScreenShown()
        joins(phone, words)
        assertEquals(VaultState.OPEN, phone.household.state())
        assertEquals(origin, phone.household.storage())
        until("the source of the PC came") { phone.sourceNames() == listOf("Of the PC") }

        phone.addAndImport("Of the phone")
        until("that of the phone went back") { pc.sourceNames().toSet() == setOf("Of the PC", "Of the phone") }
        assertEquals(setOf("Living room" to "linux", "Phone" to "android"), pc.household.vault.await().members().map { it.name to it.platform }.toSet())
    }

    @Test
    fun theExchangeEndsAsTheAppIsLeftAndGoesOnOnceItIsBack() = run {
        val front = MutableStateFlow(true)
        val pc = app("PC", "linux", front)
        pc.makeVault()
        pc.data.firstScreenShown()
        until("it is exchanged") { pc.household.exchangeState.value == SyncState.UP_TO_DATE }
        front.value = false
        until("it stops") { pc.household.exchangeState.value == SyncState.STOPPED }
        delay(300)
        assertEquals(SyncState.STOPPED, pc.household.exchangeState.value)
        front.value = true
        until("it goes on") { pc.household.exchangeState.value == SyncState.UP_TO_DATE }
        pc.data.close()
        until("it ends with the app") { pc.household.exchangeState.value == SyncState.STOPPED }
    }

    /** The page of a hotel, a box: each try of the user is not one more request. */
    @Test
    fun whateverAnswersInThePlaceOfAStorageIsLeftAloneAfterAFewTries() = run {
        val phone = app("Phone", "android")
        val storages = phone.household.storages()
        val words = checkNotNull(phone.household.prepare { true }).use { it.words.joinToString(" ") }
        repeat(9) { assertIs<FoundReading.Refused>(storages.find(provider.url("/").toString().removeSuffix("/"), words, isInPlace = false)) }
        assertEquals(5, provider.requestCount)
    }

    @Test
    fun theNetworkOfTheDeviceIsHeardWhileItExchangesAlone() = run {
        val networks = MutableSharedFlow<Unit>()
        val front = MutableStateFlow(true)
        val pc = app("PC", "linux", front, networkChanges = networks)
        pc.data.firstScreenShown()
        delay(300)
        assertEquals(0, networks.subscriptionCount.value, "there is no storage")
        pc.makeVault()
        until("it is heard") { networks.subscriptionCount.value == 1 }
        front.value = false
        until("it is heard no more") { networks.subscriptionCount.value == 0 }
    }

    /** What it was changed to while the app was left is written once it is back: nothing runs without it. */
    @Test
    fun aBackupIsKeptOnceThereIsAVaultAndWhileTheAppIsInFrontAlone() = run {
        val front = MutableStateFlow(true)
        val phone = app("Phone", "android", front)
        val folder = File(phone.folder, "backups")
        phone.data.firstScreenShown()
        delay(500)
        assertFalse(folder.exists(), "there is nothing to keep")
        // The page of the vault may have been left before it was made: nobody asks for its state.
        phone.makeVault()
        until("a backup is there", tries = 600) { folder.list().orEmpty().size == 1 }
        val file = folder.listFiles()!!.single()
        assertTrue(file.name.endsWith(".qorvel"))
        until("it is told") { phone.household.backups()!!.automatic.value.run { writtenAt != null && failure == null } }
        front.value = false
        val before = file.lastModified()
        phone.addSource("Later")
        delay(AutomaticBackup.SPACING + 5.seconds)
        assertEquals(before, file.lastModified())
        val exported = assertIs<ExportedFile.Written>(phone.household.backups()!!.export())
        assertTrue(File(folder, exported.name).isFile)
    }

    @Test
    fun aKeyThatIsInAFileIsSaid() = runBlocking {
        for (isInFile in listOf(true, false)) TestAppData(seenInHousehold = { DeviceDescription("PC", "linux") }, isKeyInFile = isInFile).use {
            assertEquals(isInFile, it.household.isKeyInFile())
        }
    }

    /** With no storage at all: a file and the 24 words are enough, on a device that is another one. */
    @Test
    fun aPhoneTakesBackTheVaultOfAPcFromABackup() = run {
        val pc = app("PC", "linux")
        val words = checkNotNull(pc.household.vault.await().prepare(DeviceDescription("PC", "linux"))).use { new ->
            new.words.joinToString(" ").also { assertEquals(WordsCheck.MADE, new.confirm(new.asked.map { place -> new.words[place - 1] })) }
        }
        pc.addAndImport("Of the PC")
        val written = assertIs<ExportedFile.Written>(pc.household.backups()!!.export())
        assertEquals(emptyList(), written.leftOut)

        val phone = app("Phone", "android")
        val restores = assertNotNull(phone.household.restores())
        assertEquals(emptyList(), restores.files().orEmpty())
        restores.choose(File(pc.folder, "backups").path)
        assertEquals(listOf(written.name), restores.files()!!.map { it.name })
        assertIs<Opening.WrongWords>(assertIs<FoundReading.Refused>(restores.read(written.name, "abandon ".repeat(24).trim())).why)
        assertIs<FoundReading.Found>(restores.read(written.name, words)).vault.use { found ->
            assertEquals(listOf("PC"), found.devices.map { it.name })
            assertEquals(VaultState.NONE, phone.household.state())
            assertEquals(RestoreOutcome.RESTORED, found.restore(found.devices.map { it.id }.toSet(), emptySet(), emptySet(), isInPlace = false))
        }
        assertEquals(VaultState.OPEN, phone.household.state())
        assertEquals(listOf("Of the PC"), phone.sourceNames())
        assertEquals(listOf("Phone"), phone.household.vault.await().members().filter { it.isActive }.map { it.name })
    }

    /** Before the first screen, what the viewer waits for goes first. */
    @Test
    fun nothingIsExchangedBeforeTheFirstScreen() = run {
        val pc = app("PC", "linux")
        pc.makeVault()
        delay(500)
        assertEquals(SyncState.STOPPED, pc.household.exchangeState.value)
    }

    /** What another device wrote is no address that was typed here: one that shows a host and hides another opens nothing. */
    @Test
    fun aSourceThatNobodyCouldHaveTypedHereOpensNothing() = run {
        val phone = app("Phone", "android")
        val id = phone.addSource("Of the PC")
        assertNotNull(phone.data.sources.await().open(id)?.secrets)
        phone.data.sources.await().update(id, "Of the PC", SourceAddress("shown.example.invalid"), null, SourceSecrets.M3u("http://other.example.invalid/list.m3u"))
        phone.data.database.await().overlayFieldQueries.replace(SharedRecord.Source(id).encode(), "access", "fictive", null, phone.clock.now().toEpochMilliseconds(), 0, OTHER, null, null)
        val opened = assertNotNull(phone.data.sources.await().open(id))
        assertNull(opened.secrets)
    }

    /** The first picture of a channel is not to share the network with the exchange. */
    @Test
    fun anOpeningIsToldToTheExchange() = runBlocking {
        TestAppData().use {
            val opening = launch { it.data.priority.opening() }
            withTimeout(5_000) { it.data.priority.viewing.first { viewing -> viewing == Viewing.OPENING } }
            opening.cancel()
        }
    }

    private companion object {
        const val OTHER = "00000000-0000-4000-8000-0000000000e5"
    }
}
