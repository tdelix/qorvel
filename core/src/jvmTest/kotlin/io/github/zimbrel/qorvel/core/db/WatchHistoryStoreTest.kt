package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class WatchHistoryStoreTest {

    private val driver = inMemoryDriver()
    private val database = createDatabase(driver)
    private val clock = SettableClock()
    private val sources = SourceStore(database, clock)
    private val profile = ProfileStore(database, clock).apply { ensureDefault() }.current().id
    private val source = sources.add(SourceType.STALKER, "Portal", SourceAddress("example.invalid"))

    @AfterTest
    fun closeDriver() = driver.close()

    private fun test(body: suspend TestScope.(WatchHistoryStore) -> Unit) =
        runTest { body(WatchHistoryStore(database, clock, StandardTestDispatcher(testScheduler))) }

    private fun channel(key: String) = Channel(source, key)

    private fun rows() = database.historyQueries.selectLatest(profile, 100).executeAsList()

    private suspend fun WatchHistoryStore.watch(key: String, time: Duration, profile: String = this@WatchHistoryStoreTest.profile) {
        add(profile, channel(key), time)
        clock.instant += time
    }

    @Test
    fun timeAddsUpAndTheLastTimeIsKept() = test { history ->
        history.watch("a", 10.minutes)
        history.watch("b", 30.seconds)
        history.watch("a", 5.minutes)

        val (first, second) = rows()
        assertEquals(listOf("a", "b"), listOf(first.channel_key, second.channel_key))
        assertEquals(listOf(15.minutes, 30.seconds).map { it.inWholeMilliseconds }, listOf(first.watched_ms, second.watched_ms))
        assertEquals((FIXED_INSTANT + 10.minutes + 30.seconds).toEpochMilliseconds(), first.watched_at)
        assertEquals((FIXED_INSTANT + 10.minutes).toEpochMilliseconds(), second.watched_at)
    }

    @Test
    fun clearingEmptiesThatProfileAndLeavesTheOthers() = test { history ->
        val another = assertNotNull(ProfileStore(database, clock).create("Another"))
        history.watch("a", 1.minutes)
        history.watch("b", 2.minutes, profile = another)

        history.clear(profile)

        assertEquals(emptyList(), history.latest(profile).first())
        assertEquals(listOf(channel("b")), history.latest(another).first())
        // Watching again starts a new list.
        history.watch("c", 1.minutes)
        assertEquals(listOf(channel("c")), history.latest(profile).first())
    }

    @Test
    fun eachProfileHasItsOwn() = test { history ->
        val another = assertNotNull(ProfileStore(database, clock).create("Another"))
        history.watch("a", 1.minutes)
        history.watch("b", 2.minutes, profile = another)

        assertEquals(listOf(channel("a")), history.latest(profile).first())
        assertEquals(listOf(channel("b")), history.latest(another).first())
    }

    /** A box without the time may have started in the future. */
    @Test
    fun aClockSetBackDoesNotChangeWhichOneWasLast() = test { history ->
        history.watch("a", 1.minutes)
        clock.instant -= 3_650.days
        history.watch("b", 1.minutes)
        assertEquals(listOf(channel("b"), channel("a")), history.latest(profile).first())
        history.watch("b", 1.minutes)
        history.watch("a", 1.minutes)
        assertEquals(listOf(channel("a"), channel("b")), history.latest(profile).first())
    }

    @Test
    fun theLatestAreToldAgainWhenTheirOrderChangesOnly() = test { history ->
        val told = mutableListOf<List<Channel>>()
        backgroundScope.launch { history.latest(profile).toList(told) }
        runCurrent()
        for (key in listOf("a", "a", "b", "b", "a")) {
            history.watch(key, 1.minutes)
            runCurrent()
        }
        assertEquals(listOf("", "a", "ba", "ab"), told.map { channels -> channels.joinToString("") { it.key } })
    }

    @Test
    fun aDeletedSourceTakesItsHistoryWithItInEveryProfile() = test { history ->
        val kept = sources.add(SourceType.STALKER, "Other", SourceAddress("other.invalid"))
        driver.execute(null, "INSERT INTO profile (id, name, created_at, updated_at) VALUES ('child', 'Child', 2, 2)", 0)
        history.watch("a", 1.minutes)
        history.watch("a", 1.minutes, profile = "child")
        history.add(profile, Channel(kept, "a"), 1.minutes)
        sources.delete(source)
        // What was playing is told once more as it stops.
        history.watch("a", 1.minutes)

        assertEquals(listOf(Channel(kept, "a")), history.latest(profile).first())
        assertEquals(emptyList(), history.latest("child").first())
    }
}
