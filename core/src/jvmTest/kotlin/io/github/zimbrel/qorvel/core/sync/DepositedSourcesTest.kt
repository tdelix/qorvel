package io.github.zimbrel.qorvel.core.sync

import app.cash.sqldelight.db.SqlDriver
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
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.EpgMatchStore
import io.github.zimbrel.qorvel.core.db.GuideContentStore
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.address
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.db.replaceCache
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetConfig
import io.github.zimbrel.qorvel.core.net.RedirectingInterceptor
import io.github.zimbrel.qorvel.core.overlay.Attachment
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.SourceAccess
import io.github.zimbrel.qorvel.core.refresh.AnnouncedGuides
import io.github.zimbrel.qorvel.core.refresh.GuideImportResult
import io.github.zimbrel.qorvel.core.refresh.GuideImporter
import io.github.zimbrel.qorvel.core.refresh.ImportResult
import io.github.zimbrel.qorvel.core.refresh.KeptRefusals
import io.github.zimbrel.qorvel.core.refresh.RefreshFailure
import io.github.zimbrel.qorvel.core.refresh.SetAside
import io.github.zimbrel.qorvel.core.refresh.SourceFailures
import io.github.zimbrel.qorvel.core.refresh.SourceImporter
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.SourceReaders
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.StreamRef
import io.github.zimbrel.qorvel.core.sources.xmltv.XmltvReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.GZIPOutputStream
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.io.Buffer
import kotlinx.io.IOException
import kotlinx.io.Sink
import kotlinx.io.files.Path
import kotlinx.io.readByteArray
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient

/**
 * Two televisions of one vault, a source that the site added, and its provider, a local server. Real sockets and files: real time but for the clock. Fictive
 * values only.
 */
class DepositedSourcesTest {
    private class FakeAttachments : AttachmentStorage {
        val kept = linkedMapOf<String, ByteArray>()
        var isDown = false
        var reads = 0

        override suspend fun put(id: String, sealed: ByteArray) {
            if (isDown) throw IOException("fictive-pass")
            kept[id] = sealed
        }

        override suspend fun read(id: String, to: Sink, most: Long): Boolean {
            reads++
            if (isDown) throw IOException("fictive-pass")
            val bytes = kept[id] ?: return false
            to.write(bytes, 0, minOf(most, bytes.size.toLong()).toInt())
            return true
        }

        var inForce: suspend () -> ByteArray = { error("no vault") }

        override suspend fun keyring(): ByteArray = inForce()
    }

    private val server = MockWebServer()
    private val net = NetClient(OkHttpClient.Builder().addInterceptor(RedirectingInterceptor(server) { null }).build(), NetConfig(appVersion = "1.0"), Dispatchers.IO)
    private val spool: File = Files.createTempDirectory("deposited-sources-test").toFile()

    // One thread: an in-memory driver has one connection, which transactions of two threads would share.
    private val io = Dispatchers.IO.limitedParallelism(1)
    private val clock = SettableClock()
    private val drivers = mutableListOf<SqlDriver>()
    private val attachments = FakeAttachments()
    private lateinit var tv: Television
    private lateinit var other: Television
    private lateinit var words: String

    /** [keepsRefusals] is as in the app; without it, what happens when nothing was kept. */
    private inner class Television(val bench: JournalBench, name: String, keepsRefusals: Boolean = false) {
        var isPlaying = false
        val folder = File(spool, name)
        private val matches = EpgMatchStore(bench.database, io)
        val guides = GuideImporter(
            bench.guides, GuideContentStore(bench.database, io), matches, bench.profiles, XmltvReader(net, Path(folder.path), Dispatchers.IO), clock, io,
            deviceLanguages = { listOf("en") }, freeSpace = { Long.MAX_VALUE }, appVersion = "1",
        )
        val channels = ChannelStore(bench.database, bench.secrets, io)
        private val lists = DepositedLists(bench.database, bench.household, attachments, bench.secrets, io)
        val importer = SourceImporter(
            bench.registry, channels, matches, AnnouncedGuides(bench.registry, channels, bench.guides, importGuide = { GuideImportResult.Empty }, importDue = {}),
            SourceReaders(net, Path(folder.path), clock, io, lists), clock, io, "1",
            SourceFailures().also { if (keepsRefusals) it.takeUp(KeptRefusals(bench.database, clock)) }, SourceDeposits(bench.database, bench.household, io),
        )
        private val settings = DeviceSettingStore(bench.database, clock)
        private val deposited = DepositedSources(
            bench.registry, importer, ChannelClassifier(bench.database, settings, io),
            SourceIndexPublisher(bench.database, bench.household, attachments, bench.secrets, bench.hlc, bench.guard, clock, settings, io), clock,
            unlessPlaying = { run -> if (isPlaying) false else true.also { run() } },
        )

        /** What the exchange before an import brings. */
        var exchange: suspend () -> Unit = {}

        suspend fun run(): DepositedRun = deposited.importWaiting { exchange() }

        suspend fun outcome(): DepositOutcome? = run().outcomes[SOURCE]

        /** It has a source of its own to show. */
        suspend fun watches() {
            val own = bench.registry.add("Own", SourceAddress("list.example.invalid"), SourceSecrets.M3u(LINK))
            channels.replaceCache(own, emptyList(), listOf(ReadChannel("Own", "Own", stream = StreamRef.Address("http://s.example.invalid/own"))))
        }

        suspend fun hears(fields: List<OverlayField>) = check(bench.receiver.receive(ReceivedRecords(fields, emptyList())))

        fun names(): List<String> = bench.texts("SELECT name FROM channel WHERE removed_at IS NULL ORDER BY sort_order")

        fun failure(): RefreshFailure? = bench.rows.get(SOURCE)!!.failure
    }

    @BeforeTest
    fun startServer() = server.start()

    @AfterTest
    fun cleanUp() {
        server.close()
        net.close()
        drivers.forEach { it.close() }
        spool.deleteRecursively()
    }

    private fun test(body: suspend CoroutineScope.() -> Unit) = runBlocking {
        withTimeout(60.seconds) {
            val benches = listOf(DEVICE, PHONE).map { JournalBench.launch(inMemoryDriver().also(drivers::add), clock, io, it) }
            words = benches[0].makeVault()
            benches[0].admit(benches[1])
            for (bench in benches) bench.household.keepingStorage(KeptStorage("https://vault.example.org", "fictive-token"), bench.device) { true }
            attachments.inForce = { benches[0].database.keyringQueries.selectLatest().executeAsOne().sealed_ }
            tv = Television(benches[0], "one")
            other = Television(benches[1], "two")
            body()
        }
    }

    private suspend fun add(fields: List<OverlayField>) = listOf(tv, other).forEach { it.hears(fields) }

    private fun link(url: String = LINK, host: String = "list.example.invalid", importer: String? = null) =
        addedSource(SOURCE, at(), SourceAccess(SourceType.M3U, host, "http", "", mapOf("list_url" to url)).encode(), importer)

    private fun List<OverlayField>.addedDaysAgo() =
        map { if (it.field == "created_at") it.copy(value = OverlayValue.Integer((clock.instant - 2.days).toEpochMilliseconds())) else it }

    private fun at() = clock.instant.toEpochMilliseconds()

    /** As the site does: the file first, then what cites it. [change] is done to what the storage has. */
    private suspend fun file(list: String, change: (ByteArray) -> ByteArray = { it }): List<OverlayField> = tv.bench.household.open()!!.use { vault ->
        val place = AttachmentPlace(vault.keyring.vault, Identifier(randomBytes(Identifier.SIZE)))
        val sealed = Buffer()
        SecretBytes(randomBytes(KEY_BYTES)).use { key ->
            val facts = sealAttachment(Buffer().apply { write(list.encodeToByteArray()) }, sealed, AttachmentKind.SOURCE_FILE, place, key)
            attachments.kept["${place.identifier}"] = change(sealed.readByteArray())
            val wrapped = wrapFileKey(key, vault.keyring.vaultKey, place, vault.keyring.epoch).toJson().content
            val cited = Attachment("${place.identifier}", wrapped, facts.sha256.toJson().content, facts.size.toLong(), facts.size.toLong())
            addedSource(SOURCE, at()) + fieldsOf(SharedRecord.SourceFile(SOURCE), at(), cited.fields())
        }
    }

    /** What the first television told of the list, as the exchange would bring it. */
    private suspend fun tellOther() = other.hears(tv.bench.overlay.read(SharedRecord.SourceIndex(SOURCE).encode()).values.toList())

    private fun answer(body: String = LIST, code: Int = 200) = server.enqueue(MockResponse.Builder().code(code).body(body).build())

    @Test
    fun aLinkIsImportedByOneTelevisionAndTheOtherAsksNothing() = test {
        answer()
        add(link())
        assertEquals(DepositOutcome.PUBLISHED, tv.outcome())
        assertEquals(listOf("Fictive One", "Fictive Two"), tv.names())
        tellOther()
        clock.instant += 15.minutes

        other.watches()
        assertEquals(DepositOutcome.PUBLISHED_ELSEWHERE, other.outcome())
        assertEquals(1, server.requestCount)
        assertEquals(1, attachments.kept.size)
        assertEquals(emptyMap(), tv.run().outcomes, "nothing is left to do")
    }

    @Test
    fun eachTelevisionWaitsForItsTurn() = test {
        answer()
        add(link())
        val run = other.run()
        assertEquals(mapOf(SOURCE to DepositOutcome.WAITS_ITS_TURN), run.outcomes)
        assertEquals(clock.instant + 15.minutes, run.again)
        assertEquals(0, server.requestCount)
        clock.instant = run.again!!
        assertEquals(DepositOutcome.PUBLISHED, other.outcome())
    }

    @Test
    fun theOneTheSiteChoseGoesFirst() = test {
        answer()
        add(link(importer = PHONE.replace("-", "")))
        assertEquals(clock.instant + 30.minutes, tv.run().again)
        assertEquals(DepositOutcome.PUBLISHED, other.outcome())
        assertEquals(1, server.requestCount)
    }

    @Test
    fun nothingIsAskedWhileSomethingPlays() = test {
        answer()
        add(link())
        tv.isPlaying = true
        val run = tv.run()
        assertEquals(mapOf(SOURCE to DepositOutcome.GIVES_WAY), run.outcomes)
        assertEquals(clock.instant + 30.minutes, run.again, "it is tried again without waiting for the next start")
        assertEquals(0, server.requestCount)
        tv.isPlaying = false
        assertEquals(DepositOutcome.PUBLISHED, tv.outcome())
    }

    @Test
    fun aListThatIsHereIsToldOnceNothingPlays() = test {
        answer()
        add(link())
        attachments.isDown = true
        assertEquals(DepositOutcome.NOT_PUBLISHED, tv.outcome())
        attachments.isDown = false
        clock.instant += 30.minutes
        tv.isPlaying = true
        val run = tv.run()
        assertEquals(mapOf(SOURCE to DepositOutcome.GIVES_WAY), run.outcomes)
        assertEquals(clock.instant + 30.minutes, run.again)
    }

    /** The day it was added comes with it, and its first refresh is late from the start. */
    @Test
    fun theRegularRefreshOfASourceAddedDaysAgoLeavesItToItsTurn() = test {
        answer()
        add(link().addedDaysAgo())
        listOf(tv, other).forEach { assertNull(it.importer.importIfDue(SOURCE)) }
        assertEquals(0, server.requestCount)
        assertEquals(DepositOutcome.PUBLISHED, tv.outcome())
        assertEquals(1, server.requestCount)

        assertNull(other.importer.importIfDue(SOURCE), "it was told of no list yet")
        tellOther()
        answer()
        assertIs<ImportResult.Imported>(other.importer.importIfDue(SOURCE), "each has its own addresses from its regular refresh")
        assertNull(tv.importer.importIfDue(SOURCE), "just read")
        clock.instant += 2.days
        answer()
        assertNotNull(tv.importer.importIfDue(SOURCE))
        assertEquals(3, server.requestCount)
    }

    @Test
    fun whatCouldNotHaveBeenTypedIsAskedByNoPath() = test {
        answer()
        add(link(host = "shown.example.invalid").addedDaysAgo())
        assertEquals(ImportResult.MissingSecrets, tv.importer.import(SOURCE), "its address is to be typed again")
        assertNull(tv.importer.importIfDue(SOURCE))
        assertEquals(DepositOutcome.REFUSED, tv.outcome())
        assertEquals(0, server.requestCount)
    }

    /** Nothing tells how long ago the refusal was: it waits as the regular refresh would, which leaves the source to its turn. */
    @Test
    fun aRefusalOfBeforeTheLastStartIsAskedAgainOnceItsIntervalHasPassed() = test {
        answer(code = 403)
        add(link())
        assertEquals(DepositOutcome.NOT_IMPORTED, tv.outcome())
        val restarted = Television(tv.bench, "one")
        answer()
        assertEquals(DepositOutcome.NOT_IMPORTED, restarted.outcome())
        assertEquals(1, server.requestCount)
        clock.instant += 2.days
        assertNull(restarted.importer.importIfDue(SOURCE))
        assertEquals(DepositOutcome.PUBLISHED, restarted.outcome())
        assertEquals(2, server.requestCount)
    }

    /** Added longer ago than its interval, nothing but the refusal itself keeps it from being asked for at each launch. */
    @Test
    fun aRefusalIsKeptForTheNextLaunches() = test {
        answer(code = 403)
        add(link().addedDaysAgo())
        val at = clock.instant
        repeat(4) {
            val launched = Television(tv.bench, "one", keepsRefusals = true)
            assertNull(launched.importer.importIfDue(SOURCE))
            assertEquals(mapOf(SOURCE to DepositOutcome.NOT_IMPORTED), launched.run().outcomes)
            assertEquals(at + 1.days, launched.run().again)
            clock.instant += 1.hours
        }
        assertEquals(1, server.requestCount)
        clock.instant = at + 1.days
        answer()
        assertEquals(DepositOutcome.PUBLISHED, Television(tv.bench, "one", keepsRefusals = true).outcome())
        assertEquals(2, server.requestCount)
        assertEquals(emptyList(), tv.bench.texts(REFUSALS), "it is over")
    }

    /** Another address is not the one that was refused, whatever was kept of that one. */
    @Test
    fun aRefusalDoesNotHoldForAnotherAddress() = test {
        answer(code = 403)
        add(link().addedDaysAgo())
        assertEquals(DepositOutcome.NOT_IMPORTED, Television(tv.bench, "one", keepsRefusals = true).outcome())
        assertEquals(1, tv.bench.texts(REFUSALS).size)
        clock.instant += 1.minutes
        answer()
        tv.hears(link(url = "$LINK?second=1"))
        assertEquals(DepositOutcome.PUBLISHED, Television(tv.bench, "one", keepsRefusals = true).outcome())
        assertEquals(2, server.requestCount)
    }

    /** The network was down, or the provider in trouble: the next launch may do better, as before. */
    @Test
    fun whatMayPassIsNotKeptAndADeletedSourceLeavesNothing() = test {
        answer(code = 503)
        add(link().addedDaysAgo())
        Television(tv.bench, "one", keepsRefusals = true).run()
        assertEquals(emptyList(), tv.bench.texts(REFUSALS))
        answer(code = 403)
        Television(tv.bench, "one", keepsRefusals = true).run()
        assertEquals(1, tv.bench.texts(REFUSALS).size)
        tv.bench.registry.delete(SOURCE)
        assertEquals(emptyList(), tv.bench.texts(REFUSALS))
    }

    /** What the exchange brings before the import counts: the household may be done with the source since this television was last told. */
    @Test
    fun theExchangeBeforeAnImportMayLeaveNothingToAsk() = test {
        answer()
        add(link())
        assertEquals(DepositOutcome.PUBLISHED, tv.outcome())
        clock.instant += 15.minutes
        other.watches()
        var exchanges = 0
        other.exchange = {
            exchanges++
            assertEquals(1, server.requestCount)
            tellOther()
        }
        assertEquals(DepositOutcome.PUBLISHED_ELSEWHERE, other.outcome())
        assertEquals(1, exchanges)
        assertEquals(1, server.requestCount)
        other.run()
        assertEquals(1, exchanges, "nothing is to be imported")
    }

    @Test
    fun aSourceDeletedOrReplacedByTheExchangeIsNotAskedAsItWas() = test {
        add(link())
        tv.exchange = {
            clock.instant += 1.minutes
            tv.hears(link(host = "shown.example.invalid"))
        }
        assertEquals(DepositOutcome.REFUSED, tv.outcome())
        other.exchange = { other.bench.registry.delete(SOURCE) }
        clock.instant += 15.minutes
        assertEquals(emptyMap(), other.run().outcomes)
        assertEquals(0, server.requestCount)
    }

    /** One that was read goes on being shown, but its address is another one now: neither its list nor its account is to be had by any door. */
    @Test
    fun anAddressRefusedInThePlaceOfOneThatWasReadOpensNothing() = test {
        answer()
        add(link())
        assertEquals(DepositOutcome.PUBLISHED, tv.outcome())
        val guarded = SourceRegistry(tv.bench.rows, tv.bench.secrets, io, SourceDeposits(tv.bench.database, tv.bench.household, io)::isRefused)
        assertNotNull(guarded.open(SOURCE)!!.secrets)
        clock.instant += 1.minutes
        for ((fields, isOpened) in listOf(link(host = "shown.example.invalid") to false, link(url = "$LINK?second=1") to true, link(url = "file:///data/fictive") to false)) {
            clock.instant += 1.minutes
            tv.hears(fields.map { it.copy(hlc = it.hlc.copy(physicalMillis = at())) })
            assertEquals(isOpened, guarded.open(SOURCE)!!.secrets != null)
        }
        assertEquals(listOf("Fictive One", "Fictive Two"), tv.names())
        // A name given here, or anything but the address, does not make it one that was typed here.
        val source = guarded.open(SOURCE)!!.source
        guarded.update(SOURCE, "Renamed", source.address(), null)
        assertNull(guarded.open(SOURCE)!!.secrets)
        // Typed here, it is of this device.
        clock.instant += 1.minutes
        guarded.update(SOURCE, "Renamed", SourceAddress("list.example.invalid"), null, SourceSecrets.M3u(LINK))
        tv.bench.told()
        assertNotNull(guarded.open(SOURCE)!!.secrets)
        assertEquals(1, server.requestCount)
    }

    /** What a launch opens by itself: neither what waits for its turn, nor what was refused already. */
    @Test
    fun aLaunchLeavesAloneWhatWasNotReadHere() = test {
        val own = tv.bench.registry.add("Own", SourceAddress("list.example.invalid"), SourceSecrets.M3u(LINK))
        suspend fun Television.aside(id: String = SOURCE) = importer.asideOf(bench.rows.get(id)!!)
        assertNull(tv.aside(own))
        add(link())
        assertEquals(SetAside.WaitsItsTurn, tv.aside())
        answer(code = 403)
        assertEquals(DepositOutcome.NOT_IMPORTED, tv.outcome())
        assertEquals(SetAside.Failed(RefreshFailure.REFUSED), tv.aside())
        clock.instant += 1.days
        answer()
        assertEquals(DepositOutcome.PUBLISHED, tv.outcome())
        assertNull(tv.aside())
        tellOther()
        assertNull(other.aside(), "its turn is over: opening it reads it")
        clock.instant += 1.minutes
        tv.hears(link(host = "shown.example.invalid"))
        assertEquals(SetAside.AddressRefused, tv.aside())
    }

    /** Whoever added it opens it on the screen as its turn comes: one download is enough for both. */
    @Test
    fun aListThatWasReadWhileAScreenWaitedForItIsNotAskedAgain() = test {
        val asked = CompletableDeferred<Unit>()
        val answered = CompletableDeferred<Unit>()
        answer()
        answer()
        add(link())
        val first = launch {
            tv.importer.import(SOURCE) { ask ->
                asked.complete(Unit)
                answered.await()
                ask()
            }
        }
        asked.await()
        val screen = async(start = CoroutineStart.UNDISPATCHED) { tv.importer.import(SOURCE) }
        delay(300.milliseconds)
        answered.complete(Unit)
        first.join()
        assertEquals(ImportResult.Unchanged, screen.await())
        assertEquals(1, server.requestCount)
        // Asked for again, it is.
        assertIs<ImportResult.Imported>(tv.importer.import(SOURCE))
        assertEquals(2, server.requestCount)
    }

    /** One after the other: they would ask the same provider at once, the list being told to both at once. */
    @Test
    fun televisionsWithNothingToShowTakeTurnsOnceTheListIsTold() = test {
        val third = Television(JournalBench.launch(inMemoryDriver().also(drivers::add), clock, io, THIRD).also { tv.bench.admit(it) }, "three")
        repeat(3) { answer() }
        listOf(tv, third).forEach { it.hears(link()) }
        assertEquals(DepositOutcome.PUBLISHED, tv.outcome())
        third.hears(tv.bench.overlay.read(SharedRecord.SourceIndex(SOURCE).encode()).values.toList())
        val run = third.run()
        assertEquals(mapOf(SOURCE to DepositOutcome.WAITS_ITS_TURN), run.outcomes)
        assertEquals(clock.instant + 15.minutes, run.again)
        clock.instant = run.again!!
        assertEquals(DepositOutcome.PUBLISHED_ELSEWHERE, third.outcome())
        assertEquals(2, third.names().size)
        assertEquals(2, server.requestCount)
    }

    /** The first one may be watching what it read, and the account allow no more: the other one goes without a list until its interval has passed, not for good. */
    @Test
    fun aTelevisionRefusedBesideThePlaybackOfAnotherOneReadsTheListLater() = test {
        answer()
        add(link())
        assertEquals(DepositOutcome.PUBLISHED, tv.outcome())
        tellOther()
        answer(code = 403)
        val refused = other.run()
        assertEquals(2, server.requestCount)
        assertNull(refused.again, "its regular refresh does the rest")
        assertNull(other.importer.importIfDue(SOURCE), "not at once")
        assertEquals(2, server.requestCount)
        assertNotNull(other.bench.registry.open(SOURCE)?.secrets)

        clock.instant += 1.days
        answer()
        assertIs<ImportResult.Imported>(other.importer.importIfDue(SOURCE))
        assertEquals(listOf("Fictive One", "Fictive Two"), other.names())
    }

    /** The network that is down for an evening is no refusal: the next launch asks. */
    @Test
    fun manyFailuresThatMayPassAreNoRefusalToKeep() = test {
        add(link().addedDaysAgo())
        val launched = Television(tv.bench, "one", keepsRefusals = true)
        repeat(7) {
            answer(code = 503)
            assertTrue(runCatching { launched.importer.import(SOURCE) }.isFailure)
        }
        assertEquals(emptyList(), tv.bench.texts(REFUSALS))
        answer()
        assertEquals(DepositOutcome.PUBLISHED, Television(tv.bench, "one", keepsRefusals = true).outcome())
    }

    /** Its import may end after it. */
    @Test
    fun aSourceDeletedDuringItsImportLeavesNoKey() = test {
        fun keys() = tv.bench.texts("SELECT key FROM device_setting WHERE key LIKE '%$SOURCE%'")
        answer()
        add(link())
        assertEquals(DepositOutcome.PUBLISHED, tv.outcome())
        assertTrue(keys().isNotEmpty())
        tv.bench.registry.delete(SOURCE)
        assertEquals(emptyList(), keys())

        other.hears(link())
        val failures = SourceFailures().also { it.takeUp(KeptRefusals(other.bench.database, clock)) }
        other.bench.registry.delete(SOURCE)
        failures.add(SOURCE, clock.instant, mayPass = false)
        assertEquals(emptyList(), other.bench.texts(REFUSALS))
    }

    @Test
    fun aSourceAddedHereIsRefreshedAsBefore() = test {
        val id = tv.bench.registry.add("Own", SourceAddress("list.example.invalid"), SourceSecrets.M3u(LINK))
        assertNull(tv.importer.importIfDue(id), "its screens import it")
        clock.instant += 2.days
        answer()
        assertIs<ImportResult.Imported>(tv.importer.importIfDue(id))
    }

    /** The host that is shown is the one that is asked, as when the address is typed here. */
    @Test
    fun whatCouldNotHaveBeenTypedIsNotAsked() = test {
        listOf(link(url = "file:///data/fictive"), link(host = "shown.example.invalid"), link(url = " $LINK ")).forEach { fields ->
            clock.instant += 1.minutes
            tv.hears(fields.map { it.copy(hlc = it.hlc.copy(physicalMillis = at())) })
            assertEquals(DepositOutcome.REFUSED, tv.outcome())
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun aRefusalIsNotAskedAgain() = test {
        answer(code = 403)
        add(link())
        repeat(2) { assertEquals(DepositOutcome.NOT_IMPORTED, tv.outcome()) }
        assertEquals(1, server.requestCount)
        assertEquals(RefreshFailure.REFUSED, tv.failure())
    }

    /** Its regular refresh leaves it alone: only another call would ever read it. */
    @Test
    fun aProviderInTroubleIsAskedAgainInATurnOfThisTelevision() = test {
        answer(code = 503)
        add(link())
        val failed = tv.run()
        assertEquals(mapOf(SOURCE to DepositOutcome.NOT_IMPORTED), failed.outcomes)
        // The wait after a failure ends in the turn of the other one.
        assertEquals(clock.instant + 30.minutes, failed.again)
        clock.instant += 15.minutes
        val early = tv.run()
        assertEquals(mapOf(SOURCE to DepositOutcome.WAITS_ITS_TURN), early.outcomes)
        assertEquals(failed.again, early.again)
        assertEquals(1, server.requestCount)
        clock.instant = failed.again!!
        answer()
        val done = tv.run()
        assertEquals(mapOf(SOURCE to DepositOutcome.PUBLISHED), done.outcomes)
        assertNull(done.again)
        assertEquals(2, server.requestCount)
    }

    /** The wait goes on from the refusal, however often this is called. */
    @Test
    fun aRefusalIsAskedAgainOnceItsIntervalHasPassed() = test {
        answer(code = 403)
        add(link().addedDaysAgo())
        val at = clock.instant
        repeat(3) {
            assertEquals(at + 1.days, tv.run().again)
            clock.instant += 30.minutes
        }
        assertEquals(1, server.requestCount)
        clock.instant = at + 1.days
        answer()
        assertEquals(DepositOutcome.PUBLISHED, tv.outcome())
        assertEquals(2, server.requestCount)
    }

    @Test
    fun aListThatCouldNotBeToldHasATimeToBe() = test {
        answer()
        add(link())
        attachments.isDown = true
        // Just read, then read before: neither asks the provider.
        repeat(2) {
            val run = tv.run()
            assertEquals(mapOf(SOURCE to DepositOutcome.NOT_PUBLISHED), run.outcomes)
            assertEquals(clock.instant + 30.minutes, run.again)
            clock.instant += 30.minutes
        }
        attachments.isDown = false
        val done = tv.run()
        assertEquals(mapOf(SOURCE to DepositOutcome.PUBLISHED), done.outcomes)
        assertNull(done.again)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun aListThatWasNotToldIsToldLaterWithoutAskingAgain() = test {
        answer()
        add(link())
        attachments.isDown = true
        assertEquals(DepositOutcome.NOT_PUBLISHED, tv.outcome())
        attachments.isDown = false
        assertEquals(DepositOutcome.NOT_PUBLISHED, tv.outcome(), "not at each call")
        clock.instant += 30.minutes
        assertEquals(DepositOutcome.PUBLISHED, tv.outcome())
        assertEquals(1, server.requestCount)
    }

    @Test
    fun aFileIsReadWithoutAskingAnyProviderAndNothingOfItsAccountIsTold() = test {
        add(file(LIST))
        assertEquals(DepositOutcome.PUBLISHED, tv.outcome())
        assertEquals(listOf("Fictive One", "Fictive Two"), tv.names())
        assertEquals(0, server.requestCount)
        val index = tv.bench.indexTextOf(SOURCE) { attachments.kept.getValue(it) }
        assertTrue("Fictive One" in index)
        listOf("fictive-user", "fictive-pass", "example.invalid", "http").forEach { assertFalse(it in index, it) }
        assertEquals(emptyList(), tv.folder.list().orEmpty().toList(), "nothing of the list stays in clear")
    }

    /** The connection is given back before anything is read, and what was read is neither asked again nor by another television. */
    @Test
    fun aLinkIsDownloadedWholeInItsTurnThenRead() = test {
        val archive = ByteArrayOutputStream().also { bytes -> GZIPOutputStream(bytes).use { it.write(LIST.encodeToByteArray()) } }.toByteArray()
        server.enqueue(MockResponse.Builder().body(okio.Buffer().write(archive)).build())
        add(link().addedDaysAgo())
        assertNull(tv.importer.importIfDue(SOURCE), "not before its turn")
        val seen = mutableListOf<Any?>()
        val read = tv.importer.import(SOURCE) { ask ->
            seen.add(server.requestCount)
            ask()
            seen.addAll(listOf(server.requestCount, tv.folder.list()!!.single().substringBefore('-'), tv.importer.progress.value[SOURCE]))
        }
        assertEquals(ImportResult.Imported(channels = 2, skipped = 0), read)
        assertEquals(listOf<Any?>(0, 1, "m3u", 0), seen)
        assertEquals(emptyList(), tv.folder.list().orEmpty().toList())
        assertEquals(DepositOutcome.PUBLISHED, tv.outcome())
        tellOther()
        other.watches()
        assertEquals(DepositOutcome.PUBLISHED_ELSEWHERE, other.outcome())
        assertEquals(1, server.requestCount)
    }

    /** What is downloaded is not begun either. */
    @Test
    fun whatCouldNotHaveBeenTypedTakesNoConnection() = test {
        add(link(host = "shown.example.invalid"))
        assertEquals(ImportResult.MissingSecrets, tv.importer.import(SOURCE) { error("asked") })
        assertEquals(emptyList(), tv.folder.list().orEmpty().toList())
    }

    /** They share the folder that holds what is to be read: neither takes the files of the other for those of a killed process. */
    @Test
    fun aFileIsImportedWhileAGuideWaitsToBeRead() = test {
        add(file(LIST.replace("group-title", "tvg-id=\"one.example\" group-title")))
        val guide = tv.bench.guides.add("http://list.example.invalid/guide.xml")
        assertTrue(tv.bench.guides.link(SOURCE, guide, GuideOrigin.MANUAL))
        val start = clock.instant.toString().filter(Char::isDigit).take(14)
        answer("<tv><channel id=\"one.example\"/><programme start=\"$start +0000\" channel=\"one.example\"><title>Fictive</title></programme></tv>")

        val read = tv.guides.import(guide) { ask ->
            ask()
            assertEquals(DepositOutcome.PUBLISHED, tv.outcome())
            assertEquals(listOf("xmltv"), tv.folder.list()!!.map { it.substringBefore('-') }, "nothing of the list stays in clear")
        }

        assertEquals(GuideImportResult.Imported(channels = 1, programmes = 1, skipped = 0), read)
        assertEquals(1, server.requestCount, "the guide alone")
        assertEquals(emptyList(), tv.folder.list().orEmpty().toList())
    }

    /** The site may have sent the file just before a device was taken out of the vault. */
    @Test
    fun aFileSealedBeforeTheKeyOfTheVaultChangedIsRead() = test {
        val fields = file(LIST)
        val epoch = tv.bench.household.open()!!.use { it.keyring.epoch }
        tv.bench.changeCode(words)
        assertNotEquals(epoch, tv.bench.household.open()!!.use { it.keyring.epoch })
        tv.hears(fields)
        assertEquals(DepositOutcome.PUBLISHED, tv.outcome())
    }

    @Test
    fun aFileThatIsDamagedOrTooLargeLeavesTheListInPlace() = test {
        tv.hears(file(LIST))
        assertEquals(DepositOutcome.PUBLISHED, tv.outcome())
        val last = { bytes: ByteArray -> bytes.also { it[it.size - 1] = (it.last() + 1).toByte() } }
        val cut = { bytes: ByteArray -> bytes.copyOf(bytes.size / 2) }
        for ((change, failure) in listOf(last to RefreshFailure.ANSWER, cut to RefreshFailure.ANSWER)) {
            clock.instant += 1.minutes
            tv.hears(file("$LIST\n#EXTINF:-1,Three\nhttp://s.example.invalid/3\n", change))
            assertEquals(DepositOutcome.NOT_IMPORTED, tv.outcome())
            assertEquals(failure, tv.failure())
            assertEquals(listOf("Fictive One", "Fictive Two"), tv.names())
            clock.instant += 1.minutes
            // The failure is that of one file: another one is read at once.
            tv.hears(file(LIST))
            assertEquals(DepositOutcome.PUBLISHED, tv.outcome())
        }
        clock.instant += 1.minutes
        val reads = attachments.reads
        tv.hears(file(LIST).map { if (it.field.endsWith("size")) it.copy(value = OverlayValue.Integer(60L shl 20)) else it })
        assertEquals(DepositOutcome.NOT_IMPORTED, tv.outcome())
        assertEquals(RefreshFailure.TOO_LARGE, tv.failure())
        assertEquals(reads, attachments.reads, "refused before it is asked for")
        assertEquals(listOf("Fictive One", "Fictive Two"), tv.names())
        assertEquals(emptyList(), tv.folder.list().orEmpty().toList())
    }

    @Test
    fun aFileThatCannotBeHadIsAskedForAgainLater() = test {
        tv.hears(file(LIST))
        attachments.isDown = true
        assertEquals(DepositOutcome.NOT_IMPORTED, tv.outcome())
        assertEquals(RefreshFailure.UNREACHABLE, tv.failure())
        attachments.isDown = false
        assertEquals(DepositOutcome.NOT_IMPORTED, tv.outcome(), "not at once")
        clock.instant += 30.minutes
        assertEquals(DepositOutcome.PUBLISHED, tv.outcome())
    }

    private companion object {
        const val THIRD = "9d3f1c52-7e0a-4b6d-a1c4-3e5f7a9b0c2d"
        const val REFUSALS = "SELECT key FROM device_setting WHERE key LIKE 'source_refused:%'"
        const val SOURCE = "5d0f6a1e-9b1c-4a73-8f35-2c7d8e9fa0b1"
        const val LINK = "http://list.example.invalid/lists/fictive-user/fictive-pass.m3u"
        const val LIST = "#EXTM3U\n#EXTINF:-1 group-title=\"Sport\",Fictive One\nhttp://s.example.invalid/fictive-user/fictive-pass/1\n" +
            "#EXTINF:-1 group-title=\"Sport\",Fictive Two\nhttp://s.example.invalid/fictive-user/fictive-pass/2"
    }
}
