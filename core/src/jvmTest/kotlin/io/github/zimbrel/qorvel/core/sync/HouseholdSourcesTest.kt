package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.AttachmentKind
import io.github.zimbrel.qorvel.core.crypto.AttachmentPlace
import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.KEY_BYTES
import io.github.zimbrel.qorvel.core.crypto.KeptStorage
import io.github.zimbrel.qorvel.core.crypto.SecretBytes
import io.github.zimbrel.qorvel.core.crypto.randomBytes
import io.github.zimbrel.qorvel.core.crypto.sealAttachment
import io.github.zimbrel.qorvel.core.crypto.toJson
import io.github.zimbrel.qorvel.core.crypto.wrapFileKey
import io.github.zimbrel.qorvel.core.db.ChannelClassifier
import io.github.zimbrel.qorvel.core.db.ChannelStore
import io.github.zimbrel.qorvel.core.db.EpgMatchStore
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.replaceCache
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetConfig
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.overlay.Attachment
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.refresh.AnnouncedGuides
import io.github.zimbrel.qorvel.core.refresh.GuideImportResult
import io.github.zimbrel.qorvel.core.refresh.KeptRefusals
import io.github.zimbrel.qorvel.core.refresh.SetAside
import io.github.zimbrel.qorvel.core.refresh.SourceFailures
import io.github.zimbrel.qorvel.core.refresh.SourceImporter
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.SourceReaders
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.StreamRef
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.io.Buffer
import kotlinx.io.IOException
import kotlinx.io.Sink
import kotlinx.io.files.Path
import kotlinx.io.readByteArray
import kotlinx.io.writeString
import okhttp3.OkHttpClient

/**
 * A television that is open, beside the exchange of its vault: the sources left by the site, and the lists it tells. The lists are files, so that nothing here
 * has a provider. Fictive values only.
 */
class HouseholdSourcesTest : SyncBench() {
    /** The files that the storage at hand has. */
    private inner class HeldFiles : AttachmentStorage {
        var kept = mutableMapOf<String, ByteArray>()
        val reads = mutableListOf<Duration>()
        val puts = mutableListOf<Duration>()
        var before: suspend () -> Unit = {}
        var atOnce = 0
        var asked = 0

        override suspend fun put(id: String, sealed: ByteArray) = during {
            puts += now()
            kept[id] = sealed
        }

        override suspend fun read(id: String, to: Sink, most: Long): Boolean = during {
            if (most > 0) reads += now()
            kept[id]?.also { if (most > 0) to.write(it) } != null
        }

        override suspend fun keyring(): ByteArray = storage.keyrings.getValue(storage.keyrings.lastKey()).first()

        private suspend fun <T> during(answer: () -> T): T {
            atOnce++
            asked++
            try {
                delay(10.milliseconds)
                before()
                return answer()
            } finally {
                atOnce--
            }
        }
    }

    private val files = HeldFiles()
    private val folder: File = Files.createTempDirectory("household-sources-test").toFile()
    private val net = NetClient(OkHttpClient(), NetConfig(appVersion = "1.0"), Dispatchers.IO)
    private val inFront = MutableStateFlow(true)
    private val plays = MutableStateFlow(false)
    private val arrived = mutableListOf<String>()
    private val arrivals = mutableListOf<Duration>()
    private val moved = mutableListOf<String>()
    private val gone = mutableListOf<String>()
    private var changes = 0
    private val failures = mutableListOf<Exception>()
    private lateinit var importer: SourceImporter
    private lateinit var deposits: SourceDeposits
    private lateinit var exchange: VaultExchange

    @AfterTest
    fun cleanUp() {
        net.close()
        folder.deleteRecursively()
    }

    private fun now() = scope.testScheduler.currentTime.milliseconds

    /** As the app does it: what it is given is cut as soon as something plays. */
    private suspend fun unlessPlaying(run: suspend () -> Unit): Boolean = coroutineScope {
        if (plays.value) return@coroutineScope false
        val running = async { run() }
        val watch = launch(start = CoroutineStart.UNDISPATCHED) {
            plays.first { it }
            running.cancel()
        }
        running.join()
        watch.cancel()
        if (plays.value) return@coroutineScope false
        running.await()
        true
    }

    private fun sources(device: JournalBench): HouseholdSources {
        val matches = EpgMatchStore(device.database, io)
        val channels = ChannelStore(device.database, device.secrets, io)
        val classifier = ChannelClassifier(device.database, device.settings, io)
        val publisher = SourceIndexPublisher(device.database, device.household, files, device.secrets, device.hlc, device.guard, clock, device.settings, io)
        deposits = SourceDeposits(device.database, device.household, io)
        importer = SourceImporter(
            device.registry, channels, matches, AnnouncedGuides(device.registry, channels, device.guides, importGuide = { GuideImportResult.Empty }, importDue = {}),
            SourceReaders(net, Path(folder.path), clock, io, DepositedLists(device.database, device.household, files, device.secrets, io)), clock, io, "1",
            SourceFailures().also { it.takeUp(KeptRefusals(device.database, clock)) }, deposits,
        )
        val deposited = DepositedSources(device.registry, importer, classifier, publisher, clock, ::unlessPlaying)
        return HouseholdSources(
            device.database, device.household, device.registry, device.guides, deposited, classifier, publisher, clock, io, ::unlessPlaying, plays,
            SourceNews(
                onArrived = {
                    arrived += it
                    arrivals += now()
                },
                onMoved = { moved += it }, onGone = { gone += it }, onChanged = { changes++ },
            ),
            onFailed = { failures += it },
        )
    }

    private suspend fun JournalBench.connect() = household.keepingStorage(KeptStorage("https://vault.example.org", "fictive-token"), device) { true }

    /** The app of [device], from its launch on. */
    private fun CoroutineScope.launchApp(device: JournalBench = tv, storage: () -> JournalStorage = { this@HouseholdSourcesTest.storage }): Job {
        val sources = sources(device)
        exchange = VaultExchange({ device.household }, inFront, { _, _ -> device.engine(storage()) }, beside = sources::follow, onFailed = { failures += it })
        return launch { exchange.follow() }
    }

    /** The clock of the devices goes with that of the test. */
    private suspend fun pass(time: Duration) {
        var left = time
        while (left > Duration.ZERO) {
            val step = minOf(left, 1.seconds)
            delay(step)
            clock.instant += step
            left -= step
        }
    }

    private fun at() = clock.instant.toEpochMilliseconds()

    /** As the site does. */
    private suspend fun file(list: String = LIST): List<OverlayField> = tv.household.open()!!.use { vault ->
        val place = AttachmentPlace(vault.keyring.vault, Identifier(randomBytes(Identifier.SIZE)))
        val sealed = Buffer()
        SecretBytes(randomBytes(KEY_BYTES)).use { key ->
            val facts = sealAttachment(Buffer().apply { writeString(list) }, sealed, AttachmentKind.SOURCE_FILE, place, key)
            files.kept["${place.identifier}"] = sealed.readByteArray()
            val wrapped = wrapFileKey(key, vault.keyring.vaultKey, place, vault.keyring.epoch).toJson().content
            val cited = Attachment("${place.identifier}", wrapped, facts.sha256.toJson().content, facts.size.toLong(), facts.size.toLong())
            addedSource(SOURCE, at()) + fieldsOf(SharedRecord.SourceFile(SOURCE), at(), cited.fields())
        }
    }

    private suspend fun JournalBench.hears(fields: List<OverlayField>) = check(receiver.receive(ReceivedRecords(fields, emptyList())))

    private fun JournalBench.names() = texts("SELECT name FROM channel WHERE removed_at IS NULL ORDER BY sort_order")

    private suspend fun ownSource(): String {
        val id = tv.registry.add("Own", SourceAddress("list.example.invalid"), SourceSecrets.M3u("http://list.example.invalid/one.m3u"))
        refresh(id, "One")
        return id
    }

    /** What a refresh leaves, whoever asked for it. */
    private suspend fun refresh(id: String, vararg names: String) {
        ChannelStore(tv.database, tv.secrets, io).replaceCache(id, emptyList(), names.map { ReadChannel(it, it, stream = StreamRef.Address("http://s.example.invalid/$it")) })
        tv.database.sourceQueries.updateCheckedAt(at(), id)
    }

    @Test
    fun aSourceLeftByTheSiteArrivesAndIsToldWhileTheAppIsOpen() = test {
        tv.connect()
        val app = launchApp()
        pass(5.seconds)
        assertEquals(emptyList(), files.reads)
        tv.hears(file())
        val asked = storage.requests.size
        pass(5.seconds)
        assertEquals(listOf("Fictive One", "Fictive Two"), tv.names())
        assertEquals(listOf(SOURCE), arrived)
        assertTrue(storage.requests.first { it >= storage.requests[asked] } < files.reads.single(), "an exchange goes first")
        assertNotNull(tv.indexRecordOf(SOURCE))
        assertEquals(1, files.puts.size)
        pass(3.hours)
        assertEquals(1 to 1, files.reads.size to files.puts.size)
        assertEquals(emptyList(), failures)
        app.cancelAndJoin()
    }

    /** What the storage does not say may be that another television has just read it. */
    @Test
    fun nothingIsImportedAsLongAsTheStorageIsAway() = test {
        tv.connect()
        tv.hears(file())
        storage.before = { error("down") }
        val app = launchApp()
        pass(1.hours)
        assertEquals(emptyList(), files.reads)
        storage.before = {}
        pass(3.minutes)
        assertEquals(1, files.reads.size)
        app.cancelAndJoin()
    }

    @Test
    fun nothingIsImportedWhileSomethingPlaysAndAllOfItIsAsItEnds() = test {
        tv.connect()
        plays.value = true
        val app = launchApp()
        tv.hears(file())
        pass(2.hours)
        assertEquals(0 to 0, files.reads.size to files.puts.size)
        plays.value = false
        pass(5.seconds)
        assertEquals(1 to 1, files.reads.size to files.puts.size)
        app.cancelAndJoin()
    }

    @Test
    fun anImportUnderWayIsCutByWhatPlaysAndTakenUpAfter() = test {
        tv.connect()
        val app = launchApp()
        files.before = { awaitCancellation() }
        tv.hears(file())
        pass(5.seconds)
        assertEquals(1, files.atOnce)
        plays.value = true
        delay(1.milliseconds)
        assertEquals(0, files.atOnce)
        files.before = {}
        pass(1.hours)
        assertEquals(emptyList(), files.reads)
        plays.value = false
        pass(5.seconds)
        assertEquals(1, files.reads.size)
        assertNull(tv.rows.get(SOURCE)!!.failure, "it is no failure")
        app.cancelAndJoin()
    }

    /** The turn of the second television comes while nothing changes and nothing plays. */
    @Test
    fun theTurnOfThisTelevisionIsWaitedFor() = test {
        listOf(tv, phone).forEach { it.connect() }
        phone.hears(file())
        val app = launchApp(phone)
        pass(14.minutes)
        assertEquals(emptyList(), files.reads)
        pass(2.minutes)
        assertEquals(1, files.reads.size)
        assertTrue(files.reads.single() in 15.minutes..15.minutes + 5.seconds)
        app.cancelAndJoin()
    }

    @Test
    fun nothingGoesOnOnceTheAppIsLeft() = test {
        tv.connect()
        val app = launchApp()
        files.before = { awaitCancellation() }
        tv.hears(file())
        pass(5.seconds)
        assertEquals(1, files.atOnce)
        inFront.value = false
        delay(1.milliseconds)
        assertEquals(0, files.atOnce)
        files.before = {}
        storage.requests.clear()
        ownSource()
        pass(3.hours)
        assertEquals(emptyList(), storage.requests)
        assertEquals(0 to 0, files.reads.size to files.puts.size)
        inFront.value = true
        pass(5.seconds)
        assertEquals(1 to 2, files.reads.size to files.puts.size)
        app.cancelAndJoin()
    }

    /** Neither a vault nor a place on a storage: nothing is told, and nobody is asked. */
    @Test
    fun nothingIsDoneWithoutAPlaceOnAStorage() = test {
        ownSource()
        tv.hears(file())
        val app = launchApp()
        pass(3.hours)
        assertEquals(0 to 0, files.reads.size to files.puts.size)
        assertEquals(emptyList(), storage.requests)
        app.cancelAndJoin()
    }

    @Test
    fun aListIsToldAfterEachRefreshOfItsSourceOrOfAGuide() = test {
        tv.connect()
        val source = ownSource()
        val app = launchApp()
        pass(5.seconds)
        assertEquals(1, files.puts.size)
        val first = tv.indexRecordOf(source)!!.digest

        refresh(source, "One", "Two")
        pass(5.seconds)
        assertEquals(2, files.puts.size)
        assertTrue(tv.indexRecordOf(source)!!.digest != first)

        // The same list again: nothing new to tell.
        pass(1.minutes)
        tv.database.sourceQueries.updateCheckedAt(at(), source)
        pass(5.seconds)
        assertEquals(2, files.puts.size)

        // What a guide says of its channels is in the list.
        val guide = tv.guides.add("http://list.example.invalid/guide.xml")
        assertTrue(tv.guides.link(source, guide, GuideOrigin.MANUAL))
        tv.sql("INSERT INTO epg_match (source_id, channel_key, epg_source_id, xmltv_id, method, score) VALUES ('$source', 'One', '$guide', 'one.example', 'MANUAL', 100)")
        tv.sql("UPDATE epg_source SET last_checked_at = ${at()} WHERE id = '$guide'")
        tv.guides.expire(guide)
        pass(5.seconds)
        assertEquals(tv.settings.get("index_told:$source")!!.contains(guide), true)
        app.cancelAndJoin()
    }

    /** What could not be told is, once it can: as the playback ends, once the storage answers, or by the next launch. */
    @Test
    fun aListThatCouldNotBeToldIsToldLater() = test {
        tv.connect()
        val source = ownSource()
        plays.value = true
        var app = launchApp()
        pass(1.hours)
        assertEquals(emptyList(), files.puts)
        plays.value = false
        pass(5.seconds)
        assertEquals(1, files.puts.size)

        files.before = { throw IOException("down") }
        refresh(source, "One", "Two")
        pass(1.minutes)
        assertEquals(1, files.puts.size)
        app.cancelAndJoin()
        files.before = {}
        app = launchApp()
        pass(5.seconds)
        assertEquals(2, files.puts.size)
        app.cancelAndJoin()
        app = launchApp()
        pass(1.hours)
        assertEquals(2, files.puts.size, "nothing changed")
        assertEquals(emptyList(), failures)
        app.cancelAndJoin()
    }

    @Test
    fun everyListIsToldToAnotherStorageOnce() = test {
        tv.connect()
        val source = ownSource()
        var place: JournalStorage = storage
        var app = launchApp(storage = { place })
        pass(5.seconds)
        app.cancelAndJoin()
        val former = files.kept.keys.single()

        files.kept = mutableMapOf()
        place = FakeStorage("other").apply { learnFrom(tv) }
        app = launchApp(storage = { place })
        pass(5.seconds)
        assertEquals(2, files.puts.size)
        assertEquals(tv.indexRecordOf(source)!!.attachment.id, files.kept.keys.single())
        assertTrue(former != files.kept.keys.single())
        pass(1.hours)
        assertEquals(2, files.puts.size)
        app.cancelAndJoin()
    }

    /** What the site left was read and told by the first television. */
    private suspend fun toldByAnother(): List<OverlayField> {
        val left = file()
        tv.hears(left)
        // The other one hears of it when the test says so.
        val aside = FakeStorage("aside").apply { learnFrom(tv) }
        val app = coroutineScope { launchApp(tv, storage = { aside }).also { pass(5.seconds); it.cancelAndJoin() } }
        check(app.isCompleted && files.reads.size == 1)
        files.reads.clear()
        arrived.clear()
        return left
    }

    private suspend fun toldList() = tv.overlay.read(SharedRecord.SourceIndex(SOURCE).encode()).values.toList()

    /** The household has its list, but none of its addresses: with nothing to watch, a day is long. */
    @Test
    fun aTelevisionWithNothingToShowReadsTheListOnceAnotherToldIt() = test {
        listOf(tv, phone).forEach { it.connect() }
        val left = toldByAnother()
        val app = launchApp(phone)
        pass(5.seconds)
        val before = changes
        phone.hears(left)
        pass(5.seconds)
        assertTrue(changes > before, "it is shown at once")
        assertEquals(emptyList(), arrived)
        assertEquals(emptyList(), files.reads, "it is not its turn")
        phone.hears(toldList())
        pass(5.seconds)
        assertEquals(1, files.reads.size)
        assertEquals(listOf(SOURCE), arrived)
        assertEquals(2, phone.names().size)
        pass(3.hours)
        assertEquals(1, files.reads.size)
        app.cancelAndJoin()
    }

    @Test
    fun aTelevisionThatHasSomethingToShowLeavesAListToldElsewhereToItsRefresh() = test {
        listOf(tv, phone).forEach { it.connect() }
        val left = toldByAnother()
        val own = phone.registry.add("Own", SourceAddress("list.example.invalid"), SourceSecrets.M3u("http://list.example.invalid/one.m3u"))
        ChannelStore(phone.database, phone.secrets, io).replaceCache(own, emptyList(), listOf(ReadChannel("One", "One", stream = StreamRef.Address("http://s.example.invalid/1"))))
        val app = launchApp(phone)
        phone.hears(left)
        phone.hears(toldList())
        pass(3.hours)
        assertEquals(emptyList(), files.reads)
        app.cancelAndJoin()
    }

    /** It gives way to what plays as any import, and is tried once: its regular refresh does the rest. */
    @Test
    fun aListToldElsewhereIsAskedForOnceAndNotBesideWhatPlays() = test {
        listOf(tv, phone).forEach { it.connect() }
        val left = toldByAnother()
        plays.value = true
        val app = launchApp(phone)
        phone.hears(left)
        phone.hears(toldList())
        pass(1.hours)
        assertEquals(emptyList(), files.reads)
        val asked = files.asked
        files.before = { throw IOException("down") }
        plays.value = false
        pass(3.hours)
        assertEquals(1, files.asked - asked)
        assertNotNull(phone.rows.get(SOURCE)!!.failure)
        app.cancelAndJoin()
    }

    /** A screen, or its regular refresh, read it: it is here all the same. */
    @Test
    fun aListThatArrivesByAnotherImporterIsSaidToHaveArrived() = test {
        listOf(tv, phone).forEach { it.connect() }
        phone.hears(file())
        val app = launchApp(phone)
        pass(5.seconds)
        assertEquals(emptyList(), arrived, "another television goes first")
        importer.import(SOURCE)
        pass(5.seconds)
        assertEquals(listOf(SOURCE), arrived)
        // One of its own is on the screen that added it.
        val own = phone.registry.add("Own", SourceAddress("list.example.invalid"), SourceSecrets.M3u("http://list.example.invalid/one.m3u"))
        phone.database.sourceQueries.updateRefreshedAt(at(), own)
        pass(5.seconds)
        assertEquals(listOf(SOURCE), arrived)
        app.cancelAndJoin()
    }

    /** Opened first, it would play, and nothing is told beside what plays. The viewer does not wait for long. */
    @Test
    fun aListIsToldBeforeItIsOpenedUnlessThatTakesLong() = test {
        tv.connect()
        val app = launchApp()
        pass(5.seconds)
        files.before = { if (files.reads.isNotEmpty()) delay(1.seconds) }
        tv.hears(file())
        pass(5.seconds)
        assertTrue(arrivals.single() >= files.puts.single(), "$arrivals ${files.puts}")

        files.before = { if (files.reads.size > 1) awaitCancellation() }
        tv.hears(file("$LIST\n#EXTINF:-1,Fictive Three\nhttp://s.example.invalid/3\n"))
        pass(5.seconds)
        assertEquals(1, files.puts.size)
        assertTrue(arrivals.last() - files.reads.last() in 1500.milliseconds..2100.milliseconds, "$arrivals ${files.reads}")
        app.cancelAndJoin()
    }

    /** The exchange that says so may end before anyone looks at the sources. */
    @Test
    fun aSourceDeletedElsewhereIsSaidToBeGone() = test {
        tv.connect()
        val (first, second) = ownSource() to ownSource()
        val app = launchApp()
        pass(5.seconds)
        assertEquals(emptyList(), gone)
        tv.rows.deleteReceived(first)
        pass(1.seconds)
        assertEquals(listOf(first), gone)
        inFront.value = false
        pass(1.seconds)
        tv.rows.deleteReceived(second)
        pass(1.seconds)
        assertEquals(listOf(first), gone)
        inFront.value = true
        pass(1.seconds)
        assertEquals(listOf(first, second), gone)
        app.cancelAndJoin()
    }

    @Test
    fun whatTheFirstExchangeOfTheAppDeletesIsSaidToBeGone() = test {
        tv.connect()
        val source = ownSource()
        val sources = sources(tv)
        deposits.takeStock()
        tv.rows.deleteReceived(source)
        val following = launch { sources.follow(tv.engine(storage)) }
        pass(1.seconds)
        assertEquals(listOf(source), gone)
        following.cancelAndJoin()
    }

    /** The storage has no room for one of them, for instance: neither does the next one wait for it, nor is it sent again at each change. */
    @Test
    fun aListThatCannotBeToldKeepsNoOtherFromBeingToldAndHasATimeOfItsOwn() = test {
        tv.connect()
        val (first, second) = ownSource() to ownSource()
        files.before = { if (files.asked == 1) throw IOException("fictive") }
        val app = launchApp()
        pass(5.seconds)
        assertNull(tv.indexRecordOf(first))
        assertNotNull(tv.indexRecordOf(second))
        assertEquals(2, files.asked)
        repeat(5) {
            tv.registry.setMaxConnections(first, it + 2)
            pass(5.minutes)
        }
        assertEquals(2, files.asked)
        pass(6.minutes)
        assertNotNull(tv.indexRecordOf(first))
        assertEquals(3, files.asked)
        app.cancelAndJoin()
    }

    @Test
    fun aStorageThatAsksToBeLeftAloneIsForEveryList() = test {
        tv.connect()
        repeat(2) { ownSource() }
        files.before = { throw StorageException(retryAfter = 2.hours) }
        val app = launchApp()
        pass(5.seconds)
        assertEquals(1, files.asked)
        files.before = {}
        ownSource()
        pass(119.minutes)
        assertEquals(1, files.asked)
        pass(2.minutes)
        assertEquals(3, files.puts.size)
        app.cancelAndJoin()
    }

    /** It does not know this television any more: it says no to everything. */
    @Test
    fun nothingIsToldToAStorageThatRefusesThisDevice() = test {
        tv.connect()
        storage.before = { throw StorageException(isTokenRefused = true) }
        val app = launchApp()
        pass(3.hours)
        ownSource()
        pass(3.hours)
        assertEquals(0, files.asked)
        app.cancelAndJoin()
    }

    /** Why it is not opened by itself, as the screens say it. */
    @Test
    fun aSourceThatWaitsSaysWhatFor() = test {
        listOf(tv, phone).forEach { it.connect() }
        phone.hears(file())
        val app = launchApp(phone)
        suspend fun aside() = importer.asideOf(phone.rows.get(SOURCE)!!)
        pass(5.seconds)
        assertEquals(SetAside.WaitsItsTurn, aside())
        storage.before = { error("down") }
        phone.registry.setMaxConnections(phone.registry.add("Own", SourceAddress("list.example.invalid"), SourceSecrets.M3u("http://list.example.invalid/one.m3u")), 2)
        val before = changes
        pass(1.minutes)
        assertEquals(SetAside.StorageAway, aside())
        assertTrue(changes > before)
        storage.before = {}
        pass(10.minutes)
        assertEquals(SetAside.WaitsItsTurn, aside())
        files.before = { throw IOException("down") }
        pass(10.minutes)
        assertEquals(SetAside.StorageAway, aside(), "its file is there")
        app.cancelAndJoin()
    }

    /** No turn comes as long as nothing is exchanged, whatever keeps it from being. */
    @Test
    fun aSourceDoesNotSayThatItsTurnComesWhileNothingIsExchanged() = test {
        listOf(tv, phone).forEach { it.connect() }
        phone.hears(file())
        val inForce = storage.keyrings.toMap()
        val app = launchApp(phone)
        suspend fun aside() = importer.asideOf(phone.rows.get(SOURCE)!!)
        pass(5.seconds)
        assertEquals(SetAside.WaitsItsTurn, aside())

        // Not one that follows from what this device holds.
        storage.keyrings[inForce.keys.max() + 1] = listOf(ByteArray(200))
        phone.registry.setMaxConnections(phone.registry.add("Own", SourceAddress("list.example.invalid"), SourceSecrets.M3u("http://list.example.invalid/one.m3u")), 2)
        pass(1.minutes)
        assertEquals(SyncState.KEYRING_BEHIND, exchange.state.value)
        assertEquals(SetAside.StorageAway, aside(), "the keyring did not come")
        storage.keyrings.clear()
        storage.keyrings += inForce
        pass(10.minutes)
        assertEquals(SetAside.WaitsItsTurn, aside())

        storage.after = { storage.says(clock.instant + 1.hours, clock.instant) }
        phone.registry.setMaxConnections(phone.registry.all().first { it.id != SOURCE }.id, 3)
        pass(1.minutes)
        assertEquals(SyncState.WRONG_CLOCK, exchange.state.value)
        assertEquals(SetAside.StorageAway, aside(), "the clock is wrong")
        app.cancelAndJoin()
    }

    /** The place changes while the app is in front: neither of the two works beside the other. */
    @Test
    fun whatIsDoneOfTheSourcesStopsWithTheExchange() = test {
        tv.connect()
        val app = launchApp()
        files.before = { awaitCancellation() }
        tv.hears(file())
        pass(5.seconds)
        assertEquals(1, files.atOnce)
        exchange.whileStopped {
            assertEquals(0, files.atOnce)
            files.before = {}
            pass(1.hours)
            assertEquals(emptyList(), files.reads)
        }
        pass(5.seconds)
        assertEquals(1, files.reads.size)
        app.cancelAndJoin()
    }

    /** Whoever plays it opened it as it was. */
    @Test
    fun aSourceGivenAnotherFileIsSaidToHaveMoved() = test {
        tv.connect()
        val app = launchApp()
        tv.hears(file())
        pass(5.seconds)
        assertEquals(emptyList(), moved)
        tv.hears(file("$LIST\n#EXTINF:-1,Fictive Three\nhttp://s.example.invalid/3\n"))
        pass(5.seconds)
        assertEquals(listOf(SOURCE), moved)
        assertEquals(listOf(SOURCE, SOURCE), arrived)
        assertEquals(3, tv.names().size)
        app.cancelAndJoin()
    }

    /** Whoever asks, a screen that refreshes a file for instance. */
    @Test
    fun noFileIsAskedForWhileTheAppIsNotInFront() = test {
        val guarded = files.whileInFront(inFront)
        files.kept["a"] = byteArrayOf(1)
        assertTrue(guarded.read("a", Buffer(), 10))
        val held = CompletableDeferred<Unit>()
        files.before = { held.complete(Unit); awaitCancellation() }
        val asking = async { runCatching { guarded.read("a", Buffer(), 10) } }
        held.await()
        inFront.value = false
        assertTrue(asking.await().exceptionOrNull() is NetException.Behind)
        assertEquals(0, files.atOnce)
        files.before = {}
        val asked = files.reads.size
        assertTrue(runCatching { guarded.read("a", Buffer(), 10) }.exceptionOrNull() is NetException.Behind)
        assertTrue(runCatching { guarded.put("b", byteArrayOf()) }.exceptionOrNull() is NetException.Behind)
        assertEquals(asked, files.reads.size)
        assertEquals(setOf("a"), files.kept.keys)
    }

    /** A regular refresh may be under way as the app is left, or wake up behind another one: the source has not failed for it. */
    @Test
    fun aFileThatIsNotAskedForBehindAnotherAppIsNoFailure() = test {
        tv.hears(file())
        inFront.value = false
        val guarded = DepositedLists(tv.database, tv.household, files.whileInFront(inFront), tv.secrets, io)
        val attachment = files.kept.keys.single()
        val asked = runCatching { guarded.write(SOURCE, attachment, Path(folder.path, "sealed"), Path(folder.path, "clear"), room = 1_000_000) }
        assertTrue(asked.exceptionOrNull() is NetException.Behind)
        assertEquals(emptyList(), files.reads)
    }

    private companion object {
        const val SOURCE = "5d0f6a1e-9b1c-4a73-8f35-2c7d8e9fa0b1"
        const val LIST = "#EXTM3U\n#EXTINF:-1 group-title=\"Sport\",Fictive One\nhttp://s.example.invalid/1\n#EXTINF:-1 group-title=\"Sport\",Fictive Two\nhttp://s.example.invalid/2"
    }
}
