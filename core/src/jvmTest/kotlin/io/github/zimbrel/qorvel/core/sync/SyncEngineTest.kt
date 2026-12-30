package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.KeptStorage
import io.github.zimbrel.qorvel.core.crypto.SeenCounters
import io.github.zimbrel.qorvel.core.crypto.signedEpoch
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.ResumePoint
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.vault.VaultState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** When the device talks to the storage, and how it holds when that fails. */
class SyncEngineTest : SyncBench() {
    private lateinit var engine: SyncEngine
    private lateinit var source: String

    private fun CoroutineScope.launch(device: JournalBench): Job {
        val launched = device.engine(storage)
        engine = launched
        return launch { launched.run() }
    }

    private suspend fun JournalBench.name(channel: String, name: String) {
        overlay.write("channel_meta/S/$channel", mapOf("name" to OverlayValue.Text(name))).issued()
    }

    private suspend fun JournalBench.nameOf(channel: String) = overlay.read("channel_meta/S/$channel")["name"]?.value

    @Test
    fun changesMadeTogetherLeaveTogetherAFewAnEntry() = test {
        val app = launch(tv)
        delay(2.seconds)
        assertEquals(SyncState.UP_TO_DATE, engine.state.value)
        storage.appends.clear()
        repeat(100) {
            tv.name("$it", "One")
            delay(2.milliseconds)
        }
        assertEquals(emptyList(), storage.appends)
        delay(1.seconds)
        assertEquals(listOf(2), storage.appends, "64 changes at most in an entry, all of them in a request")
        assertEquals(emptySet(), tv.waiting())
        assertEquals(emptyList(), tv.journal.sealed(10))
        app.cancelAndJoin()
        open(phone)
        repeat(100) { assertEquals(OverlayValue.Text("One"), phone.nameOf("$it")) }
    }

    @Test
    fun aChangeReachesTheOtherDeviceWhileBothAreOpen() = test {
        val apps = listOf(launch(tv), launch(phone))
        delay(2.seconds)
        tv.name("one", "One")
        delay(1.5.seconds)
        assertEquals(OverlayValue.Text("One"), phone.nameOf("one"))
        apps.forEach { it.cancelAndJoin() }
    }

    /** Only what comes while this device listens is news: not what waited for it, nor what comes at once by the page. */
    @Test
    fun whatIsToldWhileThisDeviceListensIsNewsAndWhatWaitedIsNot() = test(before = { tv.profiles.ensureDefault() }) {
        val viewer = tv.profiles.current().id
        val source = tv.registry.add("Panel", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        tv.sql("UPDATE source SET last_refreshed_at = 1")
        val app = launch(tv)
        delay(2.seconds)
        tv.movies.write(viewer, source, "1", 60_000, 600_000)
        delay(2.seconds)
        val heard = mutableListOf<Pair<Long, Boolean>>()
        lateinit var listening: SyncEngine
        listening = phone.engine(storage, receiver = phone.receiverTelling { at -> heard += at to listening.isHearingNews })
        val other = launch { listening.run() }
        delay(3.seconds)
        assertEquals(listOf(clock.now().toEpochMilliseconds() to false), heard)
        clock.instant += 30.seconds
        tv.movies.write(viewer, source, "1", 90_000, 600_000)
        delay(3.seconds)
        assertEquals(clock.now().toEpochMilliseconds() to true, heard.last())
        listOf(app, other).forEach { it.cancelAndJoin() }
    }

    /** What was played here meanwhile stays, being later: where the other device was is told all the same, and that it ended it. */
    @Test
    fun aStopThatComesTooLateIsToldThoughItIsNotWritten() = test(before = { tv.profiles.ensureDefault() }) {
        val viewer = tv.profiles.current().id
        val source = tv.registry.add("Panel", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        tv.sql("UPDATE source SET last_refreshed_at = 1")
        exchange()
        tv.movies.write(viewer, source, "1", 300_000, 600_000)
        val there = clock.now().toEpochMilliseconds()
        clock.instant += 1.minutes
        phone.movies.write(viewer, source, "1", 60_000, 600_000)
        val told = mutableListOf<ResumePoint?>()
        val listening = phone.engine(storage, receiver = phone.receiverTelling(told = { told += it }) {})
        open(tv)
        val app = launch { listening.run() }
        delay(3.seconds)
        assertEquals(listOf<ResumePoint?>(ResumePoint(300_000, 600_000, "Living room", there)), told)
        assertEquals(60_000L, phone.movies.read(viewer, source, "1")?.positionMs)
        clock.instant += 1.minutes
        tv.movies.writeSeen(viewer, source, "1")
        open(tv)
        delay(3.seconds)
        assertEquals(null, told.last())
        assertEquals(2, told.size)
        app.cancelAndJoin()
    }

    /** Before the storage has it, then after. */
    @Test
    fun aCutInTheMiddleLosesNothingAndDoublesNothing() = test {
        repeat(100) { tv.name("$it", "One") }
        var tries = 0
        storage.before = { if (it == FakeStorage.APPEND && ++tries == 1) error("cut") }
        storage.after = { if (it == FakeStorage.APPEND && tries == 2) error("cut") }
        open(tv, 20.seconds)
        assertEquals(3, tries)
        assertEquals(2, storage.entries.size)
        assertEquals(emptyList(), tv.journal.sealed(10))

        tries = 0
        storage.after = { if (it == FakeStorage.READ && ++tries == 1) error("cut") }
        open(phone, 20.seconds)
        repeat(100) { assertEquals(OverlayValue.Text("One"), phone.nameOf("$it")) }
        exchange()
        assertEquals(2, storage.entries.size)
        assertSame()
    }

    /** The app is killed once the entry left, before it knows; then at any step of the reading. */
    @Test
    fun anAppKilledGoesOnFromWhereItWas() = test {
        tv.name("one", "One")
        storage.after = { if (it == FakeStorage.APPEND) delay(1.hours) }
        open(tv)
        assertEquals(1, storage.entries.size)
        assertEquals(1, tv.journal.sealed(10).size)
        storage.after = {}
        open(tv)
        assertEquals(listOf(1, 1), storage.appends)
        assertEquals(1, storage.entries.size)

        phone.sql("CREATE TRIGGER fail_here BEFORE INSERT ON sync_cursor BEGIN SELECT RAISE(ABORT, 'fictive'); END")
        open(phone)
        assertEquals(null, phone.nameOf("one"), "a page is applied with its position, or not at all")
        assertEquals(emptyList(), phone.texts("SELECT counter || '' FROM entry_seen"))
        phone.sql("DROP TRIGGER fail_here")
        open(phone)
        assertEquals(OverlayValue.Text("One"), phone.nameOf("one"))
    }

    @Test
    fun aStorageThatFailsIsAskedLessAndLess() = test {
        storage.before = { error("down") }
        val app = launch(tv)
        delay(1.seconds)
        assertEquals(SyncState.WAITING, engine.state.value)
        repeat(600) {
            tv.name("one", "$it")
            delay(1.seconds)
        }
        assertEquals(1, storage.mostAtOnce)
        val waits = storage.requests.zipWithNext { a, b -> b - a - FakeStorage.LATENCY }
        assertEquals(listOf(2, 4, 8, 16, 32, 64, 120, 120, 120).map { it.seconds }, waits)

        storage.before = {}
        delay(2.minutes)
        assertEquals(SyncState.UP_TO_DATE, engine.state.value)
        assertEquals(emptySet(), tv.waiting())
        storage.requests.clear()
        storage.before = { error("down") }
        tv.name("one", "Again")
        delay(3.seconds)
        assertEquals(2.seconds, storage.requests.let { it[1] - it[0] } - FakeStorage.LATENCY, "it starts again from the first wait")
        app.cancelAndJoin()
    }

    /** Not the end of one that had begun: what it had read already may have changed since. */
    @Test
    fun whoeverAsksForAnExchangeHasOneThatBeganAfter() = test {
        val app = launch(tv)
        delay(2.seconds)
        val quiet = storage.requests.size
        delay(1.hours)
        assertEquals(quiet, storage.requests.size)
        engine.bringUpToDate()
        assertTrue(storage.requests.size > quiet)

        storage.before = { if (it == FakeStorage.KEYRING) delay(10.seconds) }
        val first = launch { engine.bringUpToDate() }
        delay(5.seconds)
        val before = storage.readFrom.size
        val second = launch { engine.bringUpToDate() }
        first.join()
        assertTrue(second.isActive)
        second.join()
        assertEquals(before + 2, storage.readFrom.size)
        app.cancelAndJoin()
    }

    /** It asks for nothing sooner than the storage allows, and waits for as long as it takes. */
    @Test
    fun anExchangeAskedForWaitsForAStorageThatIsDown() = test {
        storage.before = { error("down") }
        val app = launch(tv)
        delay(1.seconds)
        val waiting = List(20) { launch { engine.bringUpToDate() } }
        delay(10.minutes)
        assertTrue(waiting.all { it.isActive })
        assertEquals(listOf(2, 4, 8, 16, 32, 64, 120).map { it.seconds }, storage.requests.zipWithNext { a, b -> b - a - FakeStorage.LATENCY }.take(7))
        storage.before = {}
        delay(3.minutes)
        assertTrue(waiting.none { it.isActive })
        app.cancelAndJoin()
    }

    @Test
    fun aStorageThatAsksToBeLeftAloneIs() = test {
        storage.before = { throw StorageException(retryAfter = 5.minutes) }
        val app = launch(tv)
        delay(299.seconds)
        assertEquals(1, storage.requests.size)
        delay(2.seconds)
        assertEquals(2, storage.requests.size)
        app.cancelAndJoin()
    }

    @Test
    fun anotherNetworkHasTheStorageAskedAtOnce() = test {
        storage.before = { throw StorageException(retryAfter = 15.minutes) }
        val app = launch(tv)
        delay(1.minutes)
        assertEquals(1, storage.requests.size)
        storage.before = {}
        engine.askAgain()
        delay(1.seconds)
        assertEquals(SyncState.UP_TO_DATE, engine.state.value)
        app.cancelAndJoin()
    }

    /** The stream of the changes opened again, for instance, while the exchange waited for the end of its time. */
    @Test
    fun aStorageThatAnswersSomeoneElseAgainIsAskedAtOnce() = test {
        storage.before = { throw StorageException(retryAfter = 15.minutes) }
        val app = launch(tv)
        delay(1.minutes)
        storage.before = {}
        storage.answersAgain.emit(Unit)
        delay(1.seconds)
        assertEquals(SyncState.UP_TO_DATE, engine.state.value)
        app.cancelAndJoin()
    }

    @Test
    fun aDeviceIsTakenOutAtOnceThoughTheStorageIsLeftAlone() = test {
        storage.before = { throw StorageException(retryAfter = 15.minutes) }
        val app = launch(tv)
        delay(1.minutes)
        storage.before = {}
        val askedAgain = storage.askedAgain
        engine.revoke(setOf("${phone.id}"))
        delay(1.seconds)
        assertEquals(askedAgain + 1, storage.askedAgain)
        assertEquals(listOf("${phone.id}"), storage.dropped)
        app.cancelAndJoin()
    }

    @Test
    fun aDeviceThatTheStorageKeepsRefusingStopsAskingAndKeepsWhatItHas() = test {
        assertTrue(tv.household.keepingStorage(KeptStorage("https://vault.example.org", "fictive-token"), tv.device) { true })
        assertFalse(tv.household.isCutOff())
        storage.before = { throw StorageException(isTokenRefused = true) }
        val app = launch(tv)
        delay(5.seconds)
        assertEquals(SyncState.WAITING, engine.state.value)
        assertFalse(tv.household.isCutOff(), "twice is not enough")
        delay(5.seconds)
        assertEquals(SyncState.REFUSED, engine.state.value)
        assertTrue(tv.household.isCutOff())
        assertEquals(VaultState.OPEN, tv.household.state())
        assertEquals("fictive-token", tv.household.storage()?.deviceToken)
        tv.name("one", "Mine")
        delay(1.hours)
        assertEquals(SyncEngine.REFUSALS, storage.requests.size, "nothing is asked any more")
        assertEquals(0, storage.listeners)
        assertEquals(OverlayValue.Text("Mine"), tv.nameOf("one"))
        assertTrue(tv.waiting().isNotEmpty())
        app.cancelAndJoin()

        storage.requests.clear()
        val again = launch(tv)
        delay(1.hours)
        assertEquals(1, storage.requests.size, "the next launch asks once")
        again.cancelAndJoin()

        storage.before = { error("down") }
        val away = launch(tv)
        delay(1.minutes)
        assertEquals(SyncState.REFUSED, engine.state.value, "it is not told otherwise")
        storage.before = {}
        delay(3.minutes)
        assertEquals(SyncState.UP_TO_DATE, engine.state.value, "the storage was put right")
        assertFalse(tv.household.isCutOff())
        assertEquals(emptySet(), tv.waiting())
        away.cancelAndJoin()
    }

    @Test
    fun noFailureOfTheNetworkOrOfTheStorageIsARefusal() = test {
        tv.household.keepingStorage(KeptStorage("https://vault.example.org", "fictive-token"), tv.device) { true }
        var asked = 0
        // A refusal now and then, between answers that say nothing of the token.
        storage.before = { if (++asked % 4 != 0) throw StorageException(isTokenRefused = asked % 4 == 1) }
        val app = launch(tv)
        repeat(100) {
            tv.name("one", "$it")
            delay(1.minutes)
            assertNotEquals(SyncState.REFUSED, engine.state.value)
        }
        app.cancelAndJoin()
        assertFalse(tv.household.isCutOff())
    }

    @Test
    fun oneRequestAtATimeWhateverChanges() = test {
        storage.before = { delay(3.seconds) }
        val app = launch(tv)
        val again = launch { engine.run() }
        repeat(200) {
            tv.name("$it", "One")
            delay(100.milliseconds)
        }
        delay(1.minutes)
        assertEquals(1, storage.mostAtOnce)
        assertEquals(emptySet(), tv.waiting())
        app.cancelAndJoin()
        again.cancelAndJoin()
    }

    /** What is left once the app is closed: neither a request, nor a connection, nor a coroutine that could make one. */
    @Test
    fun nothingRunsOnceTheAppIsClosed() = test {
        tv.engine(storage)
        delay(1.hours)
        assertEquals(emptyList(), storage.requests, "nothing starts by itself")

        val before = scope.coroutineContext.job.children.toList()
        val app = launch(tv)
        delay(2.seconds)
        assertEquals(1, storage.listeners)
        // Closed in the middle of a request, with changes that wait.
        storage.before = { delay(1.hours) }
        tv.name("one", "One")
        delay(1.seconds)
        assertEquals(1, storage.atOnce)
        app.cancelAndJoin()

        assertEquals(SyncState.STOPPED, engine.state.value)
        assertEquals(0, storage.atOnce + storage.listeners)
        assertEquals(emptyList(), scope.coroutineContext.job.children.toList() - before.toSet())
        storage.requests.clear()
        tv.name("two", "Two")
        delay(48.hours)
        assertEquals(emptyList(), storage.requests)
        assertTrue(tv.waiting().isNotEmpty())
        storage.before = {}
        open(tv)
        assertEquals(emptySet(), tv.waiting())
    }

    @Test
    fun withoutAVaultTheStorageIsNotAsked() = test {
        val alone = JournalBench.launch(driver(), clock, io)
        alone.name("one", "One")
        val lone = alone.engine(storage)
        lone.run()
        assertEquals(SyncState.STOPPED, lone.state.value)
        assertEquals(emptyList(), storage.requests)
    }

    @Test
    fun nothingIsWrittenUnderAWrongClock() = test {
        phone.name("two", "Two")
        open(phone)
        tv.name("one", "One")
        storage.after = { storage.says(clock.instant + 6.minutes, clock.instant) }
        val app = launch(tv)
        delay(1.seconds)
        assertEquals(SyncState.WRONG_CLOCK, engine.state.value)
        assertEquals(1, storage.entries.size)
        assertEquals(setOf("channel_meta/S/one name"), tv.waiting())
        assertEquals(OverlayValue.Text("Two"), tv.nameOf("two"), "what the others tell is read")

        storage.after = { storage.says(clock.instant + 1.minutes, clock.instant) }
        delay(3.seconds)
        assertEquals(SyncState.UP_TO_DATE, engine.state.value)
        assertEquals(2, storage.entries.size)
        app.cancelAndJoin()
    }

    /** The television again, its clock being [ahead] of that of everybody else, which the storage has. */
    private suspend fun televisionAhead(ahead: Duration): SettableClock {
        val own = SettableClock().also { it.instant = clock.instant + ahead }
        tv = JournalBench.launch(tv.driver, own, io)
        storage.after = { storage.says(clock.instant, clock.instant) }
        return own
    }

    /** Opens the television, whose clock is [own]: it hears the time of the storage by it. */
    private suspend fun openTelevision(own: SettableClock): SyncEngine {
        storage.after = { storage.says(clock.instant, own.instant) }
        return open(tv).also { storage.after = { storage.says(clock.instant, clock.instant) } }
    }

    /** What was written meanwhile keeps its order, but not its dates: they would win over the household for as long as the clock was ahead. */
    @Test
    fun whatWasWrittenAheadOfTimeIsBroughtBackOnceTheTimeIsRight() = test(before = {
        tv.profiles.ensureDefault()
        source = tv.registry.add("Panel", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        tv.sql("UPDATE source SET last_refreshed_at = 1")
    }) {
        val viewer = tv.profiles.current().id
        exchange()
        val own = televisionAhead(400.days)
        tv.name("one", "Ahead")
        tv.name("two", "First")
        own.instant += 1.seconds
        tv.name("two", "Second")
        tv.registry.setOffset(source, 60)
        tv.editor.profile(viewer).addFavourite(Delivered(Channel(source, "c1"), "c1")).issued()
        own.instant += 1.seconds
        tv.editor.profile(viewer).addFavourite(Delivered(Channel(source, "c2"), "c2")).issued()
        tv.editor.profile(viewer).removeFavourite(Channel(source, "c1")).issued()
        openTelevision(own)
        assertEquals(SealOutcome.CLOCK_REFUSED, tv.seal())

        clock.instant += 1.minutes
        own.instant = clock.instant
        openTelevision(own)
        assertEquals(emptySet(), tv.waiting())
        clock.instant += 1.minutes
        open(phone)
        assertEquals(listOf("Ahead", "Second"), listOf("one", "two").map { (phone.nameOf(it) as OverlayValue.Text).value })
        assertEquals(60L, phone.rows.get(source)?.offset_minutes)
        assertEquals(setOf(Channel(source, "c2")), phone.editor.profile(viewer).favourites())
        val latest = clock.instant.toEpochMilliseconds()
        listOf("max(hlc_time) || '' FROM overlay_field", "max(removed_at) || '' FROM overlay_set", "max(substr(tag, 1, 15) + 0) || '' FROM overlay_set").forEach {
            assertTrue(phone.texts("SELECT $it").single().toLong() <= latest, it)
        }
        // What the others do from then on wins.
        phone.name("one", "Later")
        phone.registry.setOffset(source, 90)
        phone.editor.profile(viewer).removeFavourite(Channel(source, "c2")).issued()
        open(phone)
        own.instant = clock.instant
        openTelevision(own)
        assertEquals(OverlayValue.Text("Later"), tv.nameOf("one"))
        assertEquals(90L, tv.rows.get(source)?.offset_minutes)
        assertEquals(emptySet(), tv.editor.profile(viewer).favourites())
        assertSame()
    }

    /** Its value was asked for before the clock was brought back, and is written after. */
    @Test
    fun aGestureUnderWayAsTheTimeIsPutRightIsBroughtBackToo() = test {
        val own = televisionAhead(400.days)
        tv.name("one", "One")
        openTelevision(own)
        own.instant = clock.instant
        openTelevision(own)
        val late = Hlc((clock.instant + 400.days).toEpochMilliseconds(), 7, tv.device)
        tv.database.overlayFieldQueries.replace("channel_meta/S/two", "name", "Two", null, late.physicalMillis, 7, tv.device, null, null)
        tv.sql("INSERT INTO outbox (record_id, item, is_element, created_at) VALUES ('channel_meta/S/two', 'name', 0, 1)")
        openTelevision(own)
        assertEquals(emptySet(), tv.waiting())
        assertTrue(tv.overlay.read("channel_meta/S/two").getValue("name").hlc.physicalMillis <= clock.instant.toEpochMilliseconds())
    }

    /** Reading alone, under a clock that is ahead, is no reason for what is written next to be ahead too. */
    @Test
    fun whatIsOnlyReadUnderAWrongClockLeavesTheClockWhereTheOthersAre() = test {
        phone.name("one", "One")
        open(phone)
        val own = televisionAhead(400.days)
        openTelevision(own)
        assertEquals(OverlayValue.Text("One"), tv.nameOf("one"))
        assertTrue(Hlc.decode(tv.texts("SELECT value FROM device_setting WHERE key = 'hlc_last'").single())!!.physicalMillis <= clock.instant.toEpochMilliseconds())
        own.instant = clock.instant
        tv.name("one", "Two")
        assertTrue(tv.overlay.read("channel_meta/S/one").getValue("name").hlc.physicalMillis <= clock.instant.toEpochMilliseconds())
    }

    /** A clock that is ahead by half a year does not make this device one that comes back after so long, nor forget what was removed. */
    @Test
    fun aClockFarAheadDoesNotPassForALongAbsence() = test(before = { tv.profiles.ensureDefault() }) {
        val viewer = tv.profiles.current().id
        exchange()
        tv.editor.profile(viewer).addFavourite(Delivered(Channel("S", "c1"), "c1")).issued()
        tv.editor.profile(viewer).removeFavourite(Channel("S", "c1")).issued()
        exchange()
        phone.sql("UPDATE snapshot_read SET entry_count = 5000")
        phone.name("one", "One")
        open(phone)
        assertEquals(1, storage.snapshots.size)
        val removed = tv.texts("SELECT element FROM overlay_set WHERE removed_at IS NOT NULL")
        assertEquals(1, removed.size)
        val own = televisionAhead(200.days)
        tv.sql("DELETE FROM entry_seen")
        val warnings = openTelevision(own).warnings.value
        assertFalse(JournalWarning.AWAY_TOO_LONG in warnings)
        assertEquals(removed, tv.texts("SELECT element FROM overlay_set WHERE removed_at IS NOT NULL"))
    }

    /** The refusal of a storage tells the time as well. */
    @Test
    fun theClockIsMeasuredByARefusalToo() = test {
        tv.name("one", "One")
        storage.before = {
            storage.says(clock.instant - 1.hours, clock.instant)
            throw StorageException()
        }
        open(tv)
        assertEquals(SealOutcome.CLOCK_REFUSED, tv.seal())
    }

    @Test
    fun aClockBeforeTheBuildReadsNothingAndLosesNothing() = test {
        phone.name("one", "One")
        open(phone)
        clock.instant = kotlin.time.Instant.fromEpochMilliseconds(5)
        val app = launch(tv)
        delay(1.seconds)
        assertEquals(SyncState.WRONG_CLOCK, engine.state.value)
        assertEquals(null, tv.nameOf("one"))
        clock.instant = FIXED_INSTANT
        delay(5.seconds)
        assertEquals(OverlayValue.Text("One"), tv.nameOf("one"))
        app.cancelAndJoin()
    }

    /** It was put back from a copy: the journal is read again, and each entry counts once. */
    @Test
    fun aStorageThatForgotThePositionIsReadFromItsBeginning() = test {
        repeat(100) { tv.name("$it", "One") }
        exchange()
        phone.name("0", "Other")
        open(phone)
        val seen = phone.texts("SELECT counter || '' FROM entry_seen").size
        phone.sql("UPDATE sync_cursor SET position = '999'")
        open(phone)
        assertEquals("${storage.entries.size}", phone.texts("SELECT position FROM sync_cursor").single())
        assertEquals(seen, phone.texts("SELECT counter || '' FROM entry_seen").size)
        assertEquals(OverlayValue.Text("Other"), phone.nameOf("0"))
        exchange()
        assertSame()
    }

    @Test
    fun aStorageThatNeverEndsIsNotAskedWithoutEnd() = test {
        val endless = object : JournalStorage by storage {
            var asked = 0
            override suspend fun readSince(position: String?, limit: Int): JournalPage {
                asked++
                return JournalPage(emptyList(), "1", hasMore = true)
            }
        }
        val app = launch { tv.engine(endless).run() }
        delay(1.seconds)
        app.cancelAndJoin()
        assertTrue(endless.asked <= 2)
        assertFalse(endless.asked == 0)
    }

    @Test
    fun aLongJournalIsReadPageAfterPage() = test {
        repeat(64 * 45) { tv.name("$it", "One") }
        open(tv, 20.seconds)
        assertEquals(45, storage.entries.size)
        assertTrue(storage.appends.all { it <= 20 })
        open(phone, 20.seconds)
        assertEquals(OverlayValue.Text("One"), phone.nameOf("${64 * 45 - 1}"))
        assertEquals(45, phone.texts("SELECT counter || '' FROM entry_seen").size)
    }

    /** Whoever lost its place still has the key of before. */
    @Test
    fun nothingLeavesUnderAKeyringThatIsNotTheLast() = test {
        tv.name("one", "One")
        storage.keyrings[3] = listOf(ByteArray(0))
        val app = launch(tv)
        delay(1.seconds)
        assertEquals(SyncState.KEYRING_BEHIND, engine.state.value)
        app.cancelAndJoin()
        assertEquals(emptyList(), storage.entries)
    }

    /** Two versions behind, one of which is a new key: it takes both, in turn, before it says anything. */
    @Test
    fun aDeviceThatWasAwayTakesTheKeyringsThatCameSince() = test {
        tv.changeCode(tv.changeCode(words))
        storage.learnFrom(tv)
        tv.name("one", "One")
        open(tv)
        phone.name("two", "Two")
        open(phone)
        assertEquals(listOf("2 1", "3 2", "4 3"), phone.texts("SELECT version || ' ' || epoch FROM keyring ORDER BY version"))
        assertEquals(OverlayValue.Text("One"), phone.nameOf("one"))
        assertEquals(listOf(3L, 3L), storage.entries.map(::signedEpoch))
        open(tv)
        assertEquals(OverlayValue.Text("Two"), tv.nameOf("two"))
    }

    /** One of them does not follow from the one before. */
    @Test
    fun aKeyringThatIsMissingOrChangedStopsEverything() = test {
        tv.changeCode(tv.changeCode(words))
        storage.learnFrom(tv)
        val good = storage.keyrings.getValue(3).single()
        phone.name("two", "Two")
        for (bad in listOf(emptyList(), listOf(good.copyOf().also { it[it.size - 1] = (it.last() + 1).toByte() }))) {
            storage.keyrings[3] = bad
            val app = launch(phone)
            delay(1.seconds)
            assertEquals(SyncState.KEYRING_BEHIND, engine.state.value)
            app.cancelAndJoin()
            assertEquals(emptyList(), storage.entries)
            assertEquals(listOf("2"), phone.texts("SELECT version || '' FROM keyring"))
        }
    }

    /** As put back from an old copy: those who read it would not have the key of what is sent. */
    @Test
    fun nothingIsSentToAStorageThatHasAnEarlierKeyring() = test {
        tv.changeCode(words)
        tv.name("one", "One")
        val app = launch(tv)
        delay(1.seconds)
        assertEquals(SyncState.KEYRING_BEHIND, engine.state.value)
        app.cancelAndJoin()
        assertEquals(emptyList(), storage.entries)
    }

    /** Sealed while the storage was away, and sent once the words are others: whoever knows the former ones is not to read it. */
    @Test
    fun whatWasSealedBeforeTheKeyChangedIsSealedAgain() = test {
        tv.name("one", "One")
        tv.seal()
        val counter = tv.journal.sealed(10).single().counter
        tv.changeCode(words)
        tv.name("two", "Two")
        storage.learnFrom(tv)
        open(tv)
        assertEquals(listOf(2L, 2L), storage.entries.map(::signedEpoch))
        assertEquals(listOf(counter, counter + 1), tv.texts("SELECT counter || '' FROM entry_seen ORDER BY counter").map(String::toLong))
        exchange()
        assertSame()
    }

    /** The code changes as the entry is about to leave, then once the storage has it but did not say so. */
    @Test
    fun anEntryOnItsWayIsSealedAgainOnceTheKeyChanged() = test {
        for ((name, isThere) in listOf("one" to false, "two" to true)) {
            val before = storage.entries.size
            var isChanged = false
            val change: suspend (String) -> Unit = {
                if (!isChanged && it == (if (isThere) FakeStorage.APPEND else FakeStorage.KEYRING) && tv.journal.sealed(10).isNotEmpty()) {
                    isChanged = true
                    words = tv.changeCode(words)
                    storage.learnFrom(tv)
                    if (isThere) error("cut")
                }
            }
            if (isThere) storage.after = change else storage.before = change
            tv.name(name, "One")
            open(tv)
            storage.before = {}
            storage.after = {}
            assertTrue(isChanged)
            val inForce = tv.texts("SELECT max(epoch) || '' FROM keyring").single().toLong()
            val sent = storage.entries.drop(before).map(::signedEpoch)
            assertEquals(if (isThere) listOf(inForce - 1, inForce) else listOf(inForce), sent, name)
        }
        assertEquals(emptyList(), tv.journal.sealed(10))
        assertEquals("2", tv.texts("SELECT last_counter || '' FROM vault").single())
        exchange()
        assertSame()
        val reading = open(phone)
        assertEquals(emptySet(), reading.warnings.value)
        assertEquals(listOf(SeenCounters(2)), JournalCounters(phone.database).held().values.toList())
    }

    /** The other device changed the key while this one was away: the storage refuses what it sealed before for as long as it is under the former key. */
    @Test
    fun aChangeSealedBeforeTheKeyChangedIsSealedAgainAndReachesTheStorage() = test {
        phone.name("one", "One")
        phone.seal()
        val former = phone.journal.sealed(10).single().bytes
        tv.changeCode(words)
        storage.learnFrom(tv)
        assertFailsWith<StorageException> { storage.append(listOf(former)) }
        open(phone, 20.seconds)
        assertEquals(listOf(2L), storage.entries.map(::signedEpoch))
        assertEquals(emptyList(), phone.journal.sealed(10))
        open(tv)
        assertEquals(OverlayValue.Text("One"), tv.nameOf("one"))
    }
}
