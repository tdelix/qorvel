package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.signedEpoch
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.issued
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** When the device talks to the storage, and how it holds when that fails. */
class SyncEngineTest : SyncBench() {
    private lateinit var engine: SyncEngine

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

    /** The storage says that the keyring held is the last one, and an entry says that it is not. */
    @Test
    fun anEntryOfALaterKeyStopsTheExchangeWhateverTheStorageSays() = test {
        phone.changeCode(words)
        phone.name("one", "One")
        phone.seal()
        storage.entries += phone.journal.sealed(1).single().bytes
        tv.name("two", "Two")
        val app = launch(tv)
        delay(1.seconds)
        app.cancelAndJoin()
        assertEquals(emptyList(), tv.texts("SELECT position FROM sync_cursor"), "it is to be read again")
        assertEquals(1, storage.entries.size)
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
        var failure: Throwable? = null
        for ((name, isThere) in listOf("one" to false, "two" to true)) {
            val before = storage.entries.size
            var isChanged = false
            val change: suspend (String) -> Unit = {
                if (!isChanged && it == (if (isThere) FakeStorage.APPEND else FakeStorage.KEYRING) && tv.journal.sealed(10).isNotEmpty()) {
                    isChanged = true
                    try {
                        words = tv.changeCode(words)
                    } catch (e: Throwable) {
                        println("DEBUG " + e.stackTraceToString()); System.out.flush()
                        failure = e
                    }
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
            failure?.let { throw AssertionError(name + it.stackTraceToString().take(1500).replace("\n", " ")) }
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
        assertEquals(listOf("1", "2"), phone.texts("SELECT counter || '' FROM entry_seen ORDER BY counter"))
    }
}
