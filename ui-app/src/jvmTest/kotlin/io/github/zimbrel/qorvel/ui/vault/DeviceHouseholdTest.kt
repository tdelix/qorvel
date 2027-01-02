package io.github.zimbrel.qorvel.ui.vault

import io.github.zimbrel.qorvel.core.backup.AutomaticBackup
import io.github.zimbrel.qorvel.core.backup.ExportedFile
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.db.MovieResumeStore
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.overlay.DeviceIdStore
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.resume.HeardElsewhere
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.sync.Viewing
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import io.github.zimbrel.qorvel.core.vault.PutOutcome
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.core.vault.WordsCheck
import io.github.zimbrel.qorvel.core.vault.wordsPasted
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_backup_imported
import io.github.zimbrel.qorvel.tv.vault.FoundReading
import io.github.zimbrel.qorvel.tv.vault.Opening
import io.github.zimbrel.qorvel.tv.vault.StorageClient
import io.github.zimbrel.qorvel.ui.TestAppData
import io.github.zimbrel.qorvel.ui.Viewer
import io.github.zimbrel.qorvel.ui.movies.MoviePlayerSource
import io.github.zimbrel.qorvel.ui.movies.MovieTitle
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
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
            assertEquals(RestoreOutcome.RESTORED, it.restore(emptySet(), emptyMap(), emptySet(), isInPlace = false))
        }
    }

    @Test
    fun nothingIsMadeOfAVaultThatIsNotOffered() {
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

    /** Whoever joins from beside a channel has all of the vault without stopping it, and the vault what this device had; nothing is asked of the provider for it. */
    @Test
    fun aDeviceThatJoinsWhileAChannelPlaysExchangesAllBesideIt() = run {
        val pc = app("PC", "linux")
        val words = pc.makeVault()
        pc.addAndImport("Of the PC")
        pc.data.firstScreenShown()
        until("the PC told all") { pc.household.exchangeState.value == SyncState.UP_TO_DATE }
        val phone = app("Phone", "android")
        phone.addAndImport("Of the phone")
        phone.data.firstScreenShown()
        val watching = CoroutineScope(Dispatchers.Default)
        val channels = listOf(pc, phone).map { app -> watching.launch { app.data.priority.playing() } }
        until("both watch") { pc.data.priority.isPlaying && phone.data.priority.isPlaying }
        val asked = provider.requestCount

        joins(phone, words)
        until("all of it is here") { phone.household.exchangeState.value == SyncState.UP_TO_DATE }
        val both = setOf("Of the PC", "Of the phone")
        assertEquals(both, phone.sourceNames().toSet())
        until("and there") { pc.sourceNames().toSet() == both }
        assertTrue(channels.all { it.isActive })
        assertEquals(asked, provider.requestCount)
        watching.cancel()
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

    /** The time of the platform, that of its sleep where it tells it: an address that was left alone before is asked again after. */
    @Test
    fun theTimeThatAnAddressIsLeftAloneIsThatOfThePlatform() = run {
        val time = TestTimeSource()
        val phone = app("Phone", "android", storageTime = time)
        val storages = phone.household.storages()
        val words = checkNotNull(phone.household.prepare { true }).use { it.words.joinToString(" ") }
        suspend fun ask() = assertIs<FoundReading.Refused>(storages.find(provider.url("/").toString().removeSuffix("/"), words, isInPlace = false))
        repeat(6) { ask() }
        assertEquals(5, provider.requestCount)
        time += 8.hours
        ask()
        assertEquals(6, provider.requestCount)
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
        // It has another name until it is whole.
        until("a backup is there", tries = 600) { folder.list().orEmpty().singleOrNull()?.endsWith(".qorvel") == true }
        val file = folder.listFiles()!!.single()
        until("it is told") { phone.household.backups()!!.automatic.value.run { writtenAt != null && failure == null } }
        front.value = false
        val before = file.lastModified()
        phone.addSource("Later")
        delay(AutomaticBackup.SPACING + 5.seconds)
        assertEquals(before, file.lastModified())
        val exported = assertIs<ExportedFile.Written>(phone.household.backups()!!.export())
        assertTrue(File(folder, exported.name).isFile)
    }

    /** The database is locked: the app that comes back does not fill the journal with it. */
    @Test
    fun whatStopsTheBackupsIsToldOnce() = run {
        val front = MutableStateFlow(false)
        val pc = app("PC", "linux", front)
        checkNotNull(pc.household.vault.await().prepare(DeviceDescription("PC", "linux"))).use { new -> assertEquals(WordsCheck.MADE, new.confirm(new.asked.map { new.words[it - 1] })) }
        pc.data.firstScreenShown()
        fun told() = synchronized(pc.warnings) { pc.warnings.filter { "backup" in it } }
        var tries = 0
        pc.refuses = { sql -> ("device_setting" in sql).also { if (it) tries++ } }
        repeat(3) {
            val before = tries
            front.value = true
            until("it is tried") { tries > before }
            delay(200)
            front.value = false
            delay(200)
        }
        assertEquals(listOf("backup: SQLException"), told())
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
        var isAllowed = true
        val restores = assertNotNull(phone.household.restores { isAllowed })
        assertEquals(emptyList(), restores.files().orEmpty())
        restores.choose(File(pc.folder, "backups").path)
        assertEquals(listOf(written.name), restores.files()!!.map { it.name })
        assertIs<Opening.WrongWords>(assertIs<FoundReading.Refused>(restores.read(written.name, "abandon ".repeat(24).trim())).why)
        assertIs<FoundReading.Found>(restores.read(written.name, words)).vault.use { found ->
            assertEquals(listOf("PC"), found.devices.map { it.name })
            assertEquals(VaultState.NONE, phone.household.state())
            isAllowed = false
            assertFailsWith<IllegalStateException> { found.restore(found.devices.map { it.id }.toSet(), emptyMap(), emptySet(), isInPlace = false) }
            assertEquals(VaultState.NONE, phone.household.state())
            isAllowed = true
            assertEquals(RestoreOutcome.RESTORED, found.restore(found.devices.map { it.id }.toSet(), emptyMap(), emptySet(), isInPlace = false))
        }
        assertEquals(VaultState.OPEN, phone.household.state())
        assertEquals(listOf("Of the PC"), phone.sourceNames())
        assertEquals(listOf("Phone"), phone.household.vault.await().members().filter { it.isActive }.map { it.name })
    }

    /** Whatever the page shows: a folder tells which backups there are. */
    @Test
    fun whoeverIsNotAllowedReadsNoFolderNorChoosesOne() = run {
        val phone = app("Phone", "android")
        var isAllowed = false
        val elsewhere = File(phone.folder, "elsewhere").apply { mkdirs() }.path
        for (restores in listOf(assertNotNull(phone.household.restores { isAllowed }), assertNotNull(phone.household.imports { isAllowed }))) {
            isAllowed = false
            assertFailsWith<IllegalStateException> { restores.files() }
            assertFailsWith<IllegalStateException> { restores.choose(elsewhere) }
            assertFailsWith<IllegalStateException> { restores.useOwn() }
            assertFailsWith<IllegalStateException> { restores.keep() }
            assertFailsWith<IllegalStateException> { restores.read("fictive.qorvel", "abandon ".repeat(24).trim()) }
            assertTrue(restores.isOwn())
            isAllowed = true
            restores.choose(elsewhere)
            assertFalse(restores.isOwn())
            assertEquals(emptyList(), restores.files().orEmpty())
        }
    }

    /** Whatever the page shows: it changes the vault that is here. */
    @Test
    fun theVaultTakesABackupOfItsOwnFromWhoeverIsAllowedTo() = run {
        val pc = app("PC", "linux")
        val words = checkNotNull(pc.household.vault.await().prepare(DeviceDescription("PC", "linux"))).use { new ->
            new.words.joinToString(" ").also { assertEquals(WordsCheck.MADE, new.confirm(new.asked.map { place -> new.words[place - 1] })) }
        }
        val written = assertIs<ExportedFile.Written>(pc.household.backups()!!.export())
        var isAllowed = false
        val imports = assertNotNull(pc.household.imports { isAllowed })
        assertFailsWith<IllegalStateException> { imports.read(written.name, words) }
        isAllowed = true
        assertIs<Opening.WrongWords>(assertIs<FoundReading.Refused>(imports.read(written.name, "abandon ".repeat(24).trim())).why)
        val said = assertIs<Opening.Opened>(assertIs<FoundReading.Refused>(imports.read(written.name, words)).why).said
        assertEquals(listOf(Res.string.vault_backup_imported), said.map { it.text })
    }

    /** The whole way of a phone or of a PC, against a storage that is one: the words are copied, and typed nowhere. */
    @Test
    fun aVaultGoesOnTheStorageAndAnotherDeviceJoinsItWithTheWordsPasted() = run {
        val phone = app("Living room", "android")
        val pasted = checkNotNull(phone.household.prepare { true }).use { new ->
            val copied = new.words.withIndex().joinToString("\n") { (index, word) -> "${index + 1}. ${word.uppercase()}" }
            assertEquals(WordsCheck.MADE, new.confirmKept())
            assertNotNull(new.takeKeys()).use { assertEquals(PutOutcome.Done, phone.household.storages().connect(origin, HouseholdOnServer.CODE, it)) }
            assertNotNull(wordsPasted(copied)).joinToString(" ")
        }
        assertEquals(origin, phone.household.storage())
        val pc = app("PC", "linux")
        joins(pc, pasted)
        assertEquals(VaultState.OPEN, pc.household.state())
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

    // --- what the others play

    private val film = MovieEntry("1", "Fictive Film", null, "mkv")

    /** A [pc] and a [phone] of one household, each knowing what the other did, and what plays the movies of their one source for the same viewer. */
    private class Together(val pc: TestAppData, val phone: TestAppData, val onPc: MoviePlayerSource, val onPhone: MoviePlayerSource, val missed: Flow<MovieResume?>)

    private suspend fun TestAppData.viewer(): Viewer = data.viewers.id().let { checkNotNull(data.viewers.current.value) }

    private suspend fun HouseholdOnServer.together(phoneInFront: MutableStateFlow<Boolean> = MutableStateFlow(true), pcClock: Clock = Clock.System): Together {
        val pc = app("PC", "linux", clock = pcClock)
        val words = pc.makeVault()
        val source = pc.addAndImport("Of the PC")
        pc.data.firstScreenShown()
        until("the PC told all") { pc.household.exchangeState.value == SyncState.UP_TO_DATE }
        val phone = app("Phone", "android", phoneInFront)
        phone.data.firstScreenShown()
        joins(phone, words)
        until("the source of the PC came") { phone.sourceNames() == listOf("Of the PC") }
        until("the phone heard all") { phone.household.exchangeState.value == SyncState.UP_TO_DATE }
        val viewer = pc.viewer()
        return Together(
            pc, phone, pc.data.movieData.player(viewer, source), phone.data.movieData.player(viewer, source), phone.data.movieData.shownTo(viewer).missed(MovieTitle(source, film)),
        )
    }

    /** What was watched before the names were told, or by a version that told none, is known to a phone that has not read the catalogue. */
    @Test
    fun whatWasWatchedIsNamedForThePhoneBesideTheExchange() = run {
        together().apply {
            val database = pc.data.database.await()
            val source = pc.data.sources.await().all().single().id
            database.transaction {
                database.movieQueries.insertStaged(source, "1", "Fictive Film", null, null, "mkv", null, null, null, 0, null)
                database.movieQueries.promoteStaged(source)
                database.movieQueries.deleteStagedBySource(source)
            }
            MovieResumeStore(database, Clock.System, Dispatchers.IO).write(pc.viewer().profile.id, source, "1", 1_500_000, 7_200_000)
            DeviceSettingStore(database, Clock.System).put("movies_read:$source", "1")
            until("the phone knows its name") {
                phone.data.database.await().overlayFieldQueries.selectField("movie_meta/$source/1", "delivered_name").executeAsOneOrNull()?.value_text == "Fictive Film"
            }
        }
    }

    /** Whatever keeps what names it from being opened, nothing else of the exchange waits for it. */
    @Test
    fun theExchangeGoesOnWithoutTheNamesOfWhatWasWatched() = run {
        val pc = app("PC", "linux")
        pc.makeVault()
        val failures = CopyOnWriteArrayList<String?>()
        val states = CopyOnWriteArrayList<SyncState>()
        val scope = CoroutineScope(Dispatchers.Default)
        val identity = DeviceIdStore(DeviceSettingStore(pc.data.database.await(), pc.clock), Dispatchers.IO).loadOrCreate()
        val household = pc.data.run {
            DeviceHousehold(
                scope,
                HouseholdParts({ database.await() }, { vault.await() }, { identity }, { overlayClock.await() }, { sources.await() }, { guideMatches.await() }, { guides.await() }, { error("closed") }),
                StorageClient(pc.okHttp, emptyFlow()), MutableStateFlow(true), flowOf(Viewing.NOTHING), pc.clock, Dispatchers.IO.limitedParallelism(1), { DeviceDescription("PC", "linux") }, "1.0",
                HeardElsewhere(pc.clock), onFailed = { failures += it.message },
            )
        }
        try {
            scope.launch(start = CoroutineStart.UNDISPATCHED) { household.exchangeState.collect { states += it } }
            household.follow()
            until("it is told") { failures.isNotEmpty() }
            until("all is exchanged") { SyncState.UP_TO_DATE in states }
            // It may begin again meanwhile, for what it sent itself: it never stops.
            delay(1_000)
            assertEquals(listOf(0), states.indices.filter { states[it] == SyncState.STOPPED }, "$states")
            assertEquals(listOf<String?>("closed"), failures.toList())
        } finally {
            scope.cancel()
        }
    }

    /** The viewer went on here from an older place than that of the PC, which is told only now. */
    @Test
    fun whereAnotherDeviceStoppedAMovieThatIsOpenHereIsOffered() = run {
        together().apply {
            onPhone.opened(film, null)
            assertNull(missed.first())
            onPc.keep(film, 1_500_000, 7_200_000)
            until("it is offered") { missed.first() != null }
            assertEquals(1_500_000L to "PC", missed.first()?.run { positionMs to stoppedOn })
        }
    }

    /** What is told just now is dated as it is heard. */
    @Test
    fun whatADeviceWhoseClockIsBehindPlaysNowIsAskedAbout() = run {
        val behind = object : Clock { override fun now() = Clock.System.now() - 5.minutes }
        together(pcClock = behind).apply {
            onPc.keep(film, 1_500_000, 7_200_000)
            until("it may be playing there") { onPhone.elsewhere(film)?.stoppedOn == "PC" }
        }
    }

    @Test
    fun whatWasPlayedElsewhereWhileTheAppWasLeftIsHereOnceItIsAwaited() = run {
        val front = MutableStateFlow(true)
        together(front).apply {
            front.value = false
            until("the phone stops") { phone.household.exchangeState.value == SyncState.STOPPED }
            onPc.keep(film, 1_500_000, 7_200_000)
            until("the PC told it") { pc.data.database.await().outboxQueries.selectWaiting(0, 1).executeAsList().isEmpty() }
            assertNull(onPhone.resumeOf(film))
            front.value = true
            checkNotNull(onPhone.untilHeard)()
            assertEquals(1_500_000L, onPhone.resumeOf(film)?.positionMs)
        }
    }

    /** Neither a device without a storage nor a failure keeps a movie from opening, and nothing is awaited where no vault is offered. */
    @Test
    fun nothingIsAwaitedWhereThereIsNobodyToHearFrom() = run {
        val phone = app("Phone", "android")
        assertEquals(VaultState.NONE, phone.household.state())
        val untilHeard = assertNotNull(phone.data.movieData.player(phone.viewer(), "source").untilHeard)
        withTimeout(1_500) { untilHeard() }
        phone.refuses = { true }
        withTimeout(1_500) { untilHeard() }
        phone.refuses = { false }
        TestAppData().use { assertNull(it.data.movieData.player(it.viewer(), "source").untilHeard) }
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
