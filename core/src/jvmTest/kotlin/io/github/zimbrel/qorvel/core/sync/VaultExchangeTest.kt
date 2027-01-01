package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.KeptStorage
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.vault.StoragePlace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The exchange runs while the app is in front, and never otherwise. */
class VaultExchangeTest : SyncBench() {
    private val inFront = MutableStateFlow(true)

    /** Where each engine was made to exchange. */
    private val places = mutableListOf<StoragePlace>()
    private val failures = mutableListOf<Exception>()

    /** That of the last engine made. */
    private var token = ""
    private lateinit var exchange: VaultExchange

    private fun CoroutineScope.follow(device: JournalBench): Job {
        exchange = VaultExchange({ device.household }, inFront, engineAt = { _, place ->
            places += place
            token = place.deviceToken
            device.engine(storage)
        }, onFailed = { failures += it })
        return launch { exchange.follow() }
    }

    private suspend fun JournalBench.connect(token: String = "fictive-token") = household.keepingStorage(KeptStorage(ORIGIN, token), device) { true }

    private suspend fun JournalBench.name(channel: String, name: String) = overlay.write("channel_meta/S/$channel", mapOf("name" to OverlayValue.Text(name))).issued()

    @Test
    fun nothingIsAskedWithoutAVaultOrAToken() = test {
        val alone = JournalBench.launch(driver(), clock, io, "00000000-0000-4000-8000-0000000000d4", "Bedroom")
        for (device in listOf(alone, tv)) {
            assertNull(device.household.place())
            val app = follow(device)
            device.name("one", "One")
            delay(1.hours)
            assertEquals(emptyList(), storage.requests)
            assertEquals(0, storage.listeners)
            assertEquals(0, places.size)
            assertEquals(SyncState.STOPPED, exchange.state.value)
            app.cancelAndJoin()
        }
    }

    @Test
    fun nothingIsAskedBeforeTheAppIsInFront() = test {
        tv.connect()
        inFront.value = false
        val app = follow(tv)
        delay(1.hours)
        assertEquals(emptyList(), storage.requests)
        inFront.value = true
        delay(1.seconds)
        assertEquals(SyncState.UP_TO_DATE, exchange.state.value)
        assertEquals("fictive-token" to ORIGIN, places.single().run { deviceToken to origin })
        app.cancelAndJoin()
        assertEquals(SyncState.STOPPED, exchange.state.value)
    }

    private suspend fun waited() = scope.testScheduler.currentTime.let { from ->
        exchange.awaitNews(atMost = 2_500.milliseconds)
        (scope.testScheduler.currentTime - from).milliseconds
    }

    /** Back in the app: what the others did is awaited, for no longer than a moment, and not at all where nobody is to be heard. */
    @Test
    fun whatTheOthersDidIsAwaitedForAMoment() = test {
        inFront.value = false
        val app = follow(tv)
        assertEquals(0.milliseconds, waited(), "no place on a storage")
        app.cancelAndJoin()

        tv.connect()
        val connected = follow(tv)
        storage.before = { delay(300.milliseconds) }
        inFront.value = true
        assertTrue(waited() in 300.milliseconds..2.seconds)
        assertEquals(SyncState.UP_TO_DATE, exchange.state.value)
        assertEquals(0.milliseconds, waited(), "nothing is left to read")

        inFront.value = false
        delay(1.milliseconds)
        storage.before = { awaitCancellation() }
        inFront.value = true
        assertEquals(2_500.milliseconds, waited(), "it does not answer")
        inFront.value = false
        delay(1.milliseconds)
        storage.before = { throw StorageException() }
        inFront.value = true
        assertTrue(waited() < 1.seconds, "it cannot be reached")
        connected.cancelAndJoin()
    }

    /** A movie would open late for nothing each time, until the app is left and back. */
    @Test
    fun nothingIsAwaitedOfAnExchangeThatWasGivenUpUntilAnotherOneStarts() = test {
        tv.connect()
        val app = follow(tv)
        suspend fun giveUp() {
            tv.sql("ALTER TABLE vault RENAME TO away")
            inFront.value = false
            delay(1.milliseconds)
            inFront.value = true
            delay(24.hours)
            tv.sql("ALTER TABLE away RENAME TO vault")
            assertEquals(0.milliseconds, waited(), "nothing goes on")
        }
        storage.before = { delay(300.milliseconds) }
        giveUp()
        inFront.value = false
        delay(1.milliseconds)
        assertEquals(2_500.milliseconds, waited(), "it is over with the app being left, before it is back")
        inFront.value = true
        assertTrue(waited() in 300.milliseconds..2.seconds, "whoever opens a movie at once waits for the new one")
        assertEquals(SyncState.UP_TO_DATE, exchange.state.value)

        giveUp()
        exchange.whileStopped { tv.connect("other-token") }
        assertTrue(waited() in 300.milliseconds..2.seconds, "so it is of another place")
        assertEquals(SyncState.UP_TO_DATE, exchange.state.value)
        app.cancelAndJoin()
    }

    @Test
    fun anExchangeStopsAsTheAppIsLeft() = test {
        tv.connect()
        val app = follow(tv)
        delay(2.seconds)
        assertEquals(1, storage.listeners)
        storage.before = { awaitCancellation() }
        tv.name("one", "One")
        delay(2.seconds)
        assertEquals(1, storage.atOnce, "one is under way")

        inFront.value = false
        delay(1.milliseconds)
        assertEquals(0, storage.atOnce)
        assertEquals(0, storage.listeners)
        assertEquals(SyncState.STOPPED, exchange.state.value)
        storage.requests.clear()
        storage.before = {}
        tv.name("two", "Two")
        delay(1.hours)
        assertEquals(emptyList(), storage.requests)
        app.cancelAndJoin()
    }

    /** The app is left once the storage has what was sent, and before it says so. */
    @Test
    fun whatWasBeingSentIsThereOnceAndOnlyOnce() = test {
        tv.connect()
        val app = follow(tv)
        delay(2.seconds)
        storage.after = { if (it == FakeStorage.APPEND) awaitCancellation() }
        tv.name("one", "One")
        delay(2.seconds)
        assertEquals(1, storage.entries.size)
        inFront.value = false
        delay(1.seconds)
        storage.after = {}

        inFront.value = true
        delay(2.seconds)
        assertEquals(1, storage.entries.size)
        assertEquals(emptySet(), tv.waiting())
        assertEquals(emptyList(), tv.journal.sealed(10))
        assertEquals(SyncState.UP_TO_DATE, exchange.state.value)
        app.cancelAndJoin()
    }

    @Test
    fun theAppLeftAndBackTwiceRunsOneExchange() = test {
        tv.connect()
        storage.before = { delay(40.milliseconds) }
        val app = follow(tv)
        repeat(20) {
            tv.name("$it", "One")
            delay((7 * it % 50).milliseconds)
            inFront.value = false
            if (it % 2 == 0) delay(1.milliseconds)
            inFront.value = true
        }
        delay(5.seconds)
        assertEquals(1, storage.mostAtOnce)
        assertEquals(1, storage.listeners)
        assertEquals(emptySet(), tv.waiting())
        assertEquals(1, places.size, "the same one goes on")
        app.cancelAndJoin()
    }

    /** What the storage has nothing to do with: the app goes on, and the exchange starts again the next time that it is in front. */
    @Test
    fun aDatabaseThatFailsEndsTheExchangeAndNothingElse() = test {
        tv.connect()
        tv.sql("ALTER TABLE vault RENAME TO away")
        val app = follow(tv)
        delay(5.seconds)
        assertTrue(app.isActive)
        assertEquals(1, failures.size)
        tv.sql("ALTER TABLE away RENAME TO vault")
        inFront.value = false
        delay(1.seconds)
        inFront.value = true
        delay(5.seconds)
        assertEquals(SyncState.UP_TO_DATE, exchange.state.value)
        app.cancelAndJoin()
    }

    @Test
    fun anExchangeThatFailedStartsAgainWithoutTheAppBeingLeft() = test {
        tv.connect()
        tv.sql("ALTER TABLE vault RENAME TO away")
        val app = follow(tv)
        delay(5.seconds)
        assertEquals(1, failures.size, "not at once")
        tv.sql("ALTER TABLE away RENAME TO vault")
        delay(1.minutes)
        assertEquals(1, failures.size)
        assertEquals(SyncState.UP_TO_DATE, exchange.state.value)
        app.cancelAndJoin()
    }

    @Test
    fun anExchangeThatFailsEachTimeIsGivenUpUntilTheAppIsBack() = test {
        tv.connect()
        tv.sql("ALTER TABLE vault RENAME TO away")
        val app = follow(tv)
        delay(10.minutes)
        val soon = failures.size
        assertTrue(soon in 2..5, "$soon in ten minutes")
        delay(24.hours)
        val all = failures.size
        assertEquals(VaultExchange.TRIES, all)
        inFront.value = false
        delay(1.hours)
        assertEquals(all, failures.size)
        inFront.value = true
        delay(1.minutes)
        assertTrue(failures.size > all)
        val left = failures.size
        inFront.value = false
        delay(1.hours)
        assertEquals(left, failures.size, "nothing is tried once the app is left")
        app.cancelAndJoin()
    }

    /** One is held in the middle of what it receives, and takes its time to end. */
    @Test
    fun aNewPlaceStopsTheExchangeBeforeAnythingIsWritten() = test {
        tv.connect()
        val app = follow(tv)
        delay(2.seconds)
        storage.before = { withContext(NonCancellable) { delay(30.seconds) } }
        tv.name("one", "One")
        delay(5.seconds)
        assertEquals(1, storage.atOnce)

        val begun = testTime()
        exchange.whileStopped {
            assertEquals(0, storage.atOnce)
            assertEquals(0, storage.listeners)
            assertEquals(SyncState.STOPPED, exchange.state.value)
            assertTrue(testTime() - begun > 10.seconds, "it waited for its end")
            storage.requests.clear()
            tv.connect("other-token")
            delay(1.hours)
            assertEquals(emptyList(), storage.requests, "nor does another one start")
        }
        storage.before = {}
        delay(5.seconds)
        assertEquals(listOf("fictive-token", "other-token"), places.map { it.deviceToken })
        assertEquals(1, storage.entries.size)
        assertEquals(SyncState.UP_TO_DATE, exchange.state.value)
        app.cancelAndJoin()
    }

    @Test
    fun aRefusedDeviceIsUpToDateOnceItHasItsNewPlace() = test {
        tv.connect()
        val used = mutableListOf<String>()
        storage.before = { used += token; if (token == "fictive-token") throw StorageException(isTokenRefused = true) }
        val app = follow(tv)
        delay(1.hours)
        assertEquals(SyncState.REFUSED, exchange.state.value)
        assertEquals(SyncEngine.REFUSALS, used.size)

        exchange.whileStopped { tv.connect("other-token") }
        used.clear()
        delay(5.seconds)
        assertEquals(SyncState.UP_TO_DATE, exchange.state.value)
        assertEquals(setOf("other-token"), used.toSet())
        assertEquals(1, storage.listeners)
        app.cancelAndJoin()
    }

    @Test
    fun anAttemptThatFailsLetsTheFormerExchangeGoOn() = test {
        tv.connect()
        val app = follow(tv)
        delay(2.seconds)
        val attempts = listOf<suspend () -> Unit>({ awaitCancellation() }, {}, { throw StorageException() })
        attempts.forEachIndexed { i, attempt ->
            val trying = launch { runCatching { exchange.whileStopped { attempt() } } }
            delay(1.minutes)
            if (i == 0) assertEquals(0, storage.listeners)
            trying.cancelAndJoin()
            tv.name("$i", "One")
            delay(5.seconds)
            assertEquals(SyncState.UP_TO_DATE, exchange.state.value)
            assertEquals(emptySet(), tv.waiting())
        }
        assertEquals(3, storage.entries.size)
        assertEquals(1, places.size)
        app.cancelAndJoin()
    }

    /** The vault is put on a storage, or taken from one, while the app is in front: nothing was exchanged until then. */
    @Test
    fun aFirstPlaceIsUsedAtOnceAndAppsBehindWaitForTheFront() = test {
        val app = follow(tv)
        delay(1.minutes)
        assertEquals(emptyList(), storage.requests)
        exchange.whileStopped { tv.connect() }
        delay(5.seconds)
        assertEquals(SyncState.UP_TO_DATE, exchange.state.value)

        inFront.value = false
        delay(1.seconds)
        storage.requests.clear()
        exchange.whileStopped { tv.connect("other-token") }
        delay(1.hours)
        assertEquals(emptyList(), storage.requests)
        app.cancelAndJoin()
    }

    /** It is still so while the app is behind another, and is of that storage alone. */
    @Test
    fun whatIsWrongWithTheStorageIsToldUntilThereIsAnother() = test {
        tv.connect()
        storage.before = { if (it == FakeStorage.APPEND) throw StorageException(isFull = true) }
        val app = follow(tv)
        delay(2.seconds)
        assertEquals(emptySet(), exchange.warnings.value)
        tv.name("one", "One")
        delay(5.seconds)
        assertEquals(setOf(JournalWarning.STORAGE_FULL), exchange.warnings.value)
        inFront.value = false
        delay(1.minutes)
        assertEquals(setOf(JournalWarning.STORAGE_FULL), exchange.warnings.value)

        storage.before = {}
        exchange.whileStopped { tv.connect("other-token") }
        inFront.value = true
        delay(5.seconds)
        assertEquals(emptySet(), exchange.warnings.value)
        app.cancelAndJoin()
    }

    @Test
    fun aChangeTooShortToBeSeenCounts() = test {
        val app = follow(tv)
        delay(1.minutes)
        tv.connect()
        exchange.whileStopped { }
        delay(5.seconds)
        assertEquals(SyncState.UP_TO_DATE, exchange.state.value)
        app.cancelAndJoin()
    }

    private fun testTime() = scope.testScheduler.currentTime.milliseconds

    private companion object {
        const val ORIGIN = "https://vault.example.org"
    }
}
