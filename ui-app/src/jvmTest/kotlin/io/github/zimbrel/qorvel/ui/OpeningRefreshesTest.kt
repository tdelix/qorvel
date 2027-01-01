package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.refresh.RefreshPlan
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.work.RefreshSchedule
import io.github.zimbrel.qorvel.tv.work.RefreshTask
import io.github.zimbrel.qorvel.tv.work.RefreshTasks
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest

/** What is late has its turn as the app opens, once in each interval. Fictive values only. */
class OpeningRefreshesTest {
    private class SettableClock(@Volatile var instant: Instant) : Clock {
        override fun now(): Instant = instant
    }

    private val clock = SettableClock(Instant.fromEpochMilliseconds(1_797_069_600_000))
    private val mayUpdate = MutableStateFlow(true)
    private val support = TestAppData(clock, mayUpdate = mayUpdate)
    private val data get() = support.data
    private val server = MockWebServer()
    private val asked = CopyOnWriteArrayList<String>()
    private val release = CountDownLatch(1)

    @Volatile
    private var isHeld = false

    @Volatile
    private var status = 200

    @BeforeTest
    fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                asked += path
                if (isHeld) release.await(30, TimeUnit.SECONDS)
                if (status != 200) return MockResponse(code = status)
                return MockResponse(body = if (path == GUIDE) guide() else "#EXTM3U\n#EXTINF:-1 tvg-id=\"one\",One\nhttp://stream.invalid/one\n")
            }
        }
        server.start()
    }

    @AfterTest
    fun stop() {
        release.countDown()
        support.close()
        server.close()
    }

    private fun guide(): String {
        val start = java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss +0000").withZone(java.time.ZoneOffset.UTC).format((clock.instant + 60.hours).toJavaInstant())
        return "<tv><channel id=\"one\"/><programme channel=\"one\" start=\"$start\"><title>Film</title></programme></tv>"
    }

    private fun test(body: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(60_000) { body() } }

    private suspend fun until(what: String, condition: suspend () -> Boolean) {
        if (!comes({ delay(50) }) { condition() }) error("never: $what; asked $asked")
    }

    private suspend fun late(guide: String) = data.guides.await().plans().single { it.id == guide }.isDue(clock.instant)

    /** A list and its guide in place, the app then behind another one. */
    private suspend fun kept(): Pair<String, String> {
        val source = data.sources.await().add("List", null, SourceSecrets.M3u(server.url(LIST).toString()))
        data.importer.await().import(source)
        val guides = data.guides.await()
        val guide = guides.add(server.url(GUIDE).toString()).also { guides.link(source, it, GuideOrigin.MANUAL) }
        data.open()
        until("the guide in place") { guides.hasProgrammes(guide) && !late(guide) && data.guideImporter.await().downloadingNow.value == null }
        behind()
        return source to guide
    }

    private fun behind() {
        mayUpdate.value = false
        asked.clear()
    }

    @Test
    fun nothingIsWaitedForNorAskedWhenNothingIsLate() = test {
        kept()
        clock.instant += 1.hours

        assertEquals(emptySet(), data.openingRefreshes.begin())
        mayUpdate.value = true
        delay(700)

        assertEquals(emptyList<String>(), asked.toList())
    }

    @Test
    fun theLateListAndGuideAreRefreshedAndWaitedFor() = test {
        val (source, guide) = kept()
        clock.instant += 25.hours

        val turn = data.openingRefreshes.begin()
        assertEquals(setOf(source, guide), turn)
        assertEquals(emptyList<String>(), asked.toList(), "nothing before the refreshes may run")
        mayUpdate.value = true
        withTimeout(20_000) { data.openingRefreshes.settled(turn) }

        assertEquals(setOf(LIST, GUIDE), asked.toSet())
        assertEquals(2, asked.size, "each once")
        assertFalse(late(guide))
    }

    /** Too long for the turn: cut by the channel at each opening, it would be asked for each time. */
    @Test
    fun whatWasCutHasNoOtherTurnBeforeItsNextInterval() = test {
        val (_, guide) = kept()
        clock.instant += 13.hours
        isHeld = true
        assertEquals(setOf(guide), data.openingRefreshes.begin())
        mayUpdate.value = true
        until("the download") { GUIDE in asked }
        val playback = launch { data.whilePlaying() }
        until("the download cut") { data.priority.isPlaying && data.guideImporter.await().downloadingNow.value == null }
        behind()
        playback.cancelAndJoin()
        delay(300)

        clock.instant += 1.hours
        assertTrue(late(guide))
        assertEquals(emptySet(), data.openingRefreshes.begin(), "no wait for it again")
        mayUpdate.value = true
        delay(700)
        assertEquals(emptyList<String>(), asked.toList(), "nor any request, before the channel or beside it")

        behind()
        clock.instant += 12.hours
        assertTrue(guide in data.openingRefreshes.begin(), "its next interval")
    }

    /** Cut by no channel: the next opening has it, but a viewer who only ever looks in does not have it asked for each time. */
    @Test
    fun whatTheViewerCutByLeavingHasItsTurnAgainOnceInEachInterval() = test {
        val (_, guide) = kept()
        isHeld = true
        suspend fun openedThenLeft(what: String) {
            val turn = data.openingRefreshes.begin()
            assertTrue(guide in turn, what)
            mayUpdate.value = true
            until("$what: the download") { GUIDE in asked }
            assertEquals(1, asked.count { it == GUIDE }, what)
            behind()
            data.openingRefreshes.giveBack(turn)
            until("$what: cut") { data.guideImporter.await().downloadingNow.value == null }
            clock.instant += 1.minutes
        }
        clock.instant += 13.hours
        openedThenLeft("the first opening")
        openedThenLeft("the next one")
        assertEquals(emptySet(), data.openingRefreshes.begin(), "no third time")
        mayUpdate.value = true
        delay(700)
        assertEquals(emptyList<String>(), asked.toList())

        behind()
        clock.instant += 12.hours
        openedThenLeft("its next interval")
        openedThenLeft("once more there too")
    }

    @Test
    fun aRefusalIsNotWaitedForLonger() = test {
        val (source, guide) = kept()
        clock.instant += 25.hours
        status = 403

        val turn = data.openingRefreshes.begin()
        mayUpdate.value = true

        withTimeout(10_000) { data.openingRefreshes.settled(turn) }
        assertEquals(setOf(source, guide), turn)
        assertEquals(2, asked.size)
    }

    /** It comes whatever plays where the account allows it: no channel has to wait for it. Elsewhere it has no better time than before the channel. */
    @Test
    fun aGuideWithoutAnyProgrammeIsWaitedForWhereASingleConnectionIsAllowed() = test {
        val (source, _) = kept()
        val guides = data.guides.await()
        val empty = guides.add(server.url("/other.xml").toString()).also { guides.link(source, it, GuideOrigin.MANUAL) }
        clock.instant += 5.minutes

        data.sources.await().setMaxConnections(source, 2)
        assertEquals(emptySet(), data.openingRefreshes.begin())
        data.sources.await().setMaxConnections(source, 1)
        assertEquals(setOf(empty), data.openingRefreshes.begin())
    }

    /** Both run already as the app opens again: the turn of the one is no reason to run the other again at once. */
    @Test
    fun whatHadItsTurnIsPutOffThoughItRunsAndAnotherHasItsOwn() = test {
        fun late(id: String) = RefreshPlan(id, 12.hours.inWholeMilliseconds, (clock.instant - 13.hours).toEpochMilliseconds(), createdAt = null)
        val had = late("had")
        val plans = MutableStateFlow(listOf(had))
        val planned = mutableListOf<Pair<String, Instant>>()
        val tasks = object : RefreshTasks {
            override suspend fun all() = plans.value.associate { it.id to RefreshTask(it.interval, next = null, running = true) }
            override suspend fun plan(id: String, interval: Duration, at: Instant) {
                planned += id to at
            }
            override suspend fun cancel(id: String) = Unit
        }
        val content = LateContents({ plans.value }, { true }, RefreshSchedule(plans, tasks, clock).let { { it } }, tasks)
        val turns = OpeningRefreshes(listOf(content), { DeviceSettingStore(data.database.await(), clock) }, clock, Dispatchers.IO)
        assertEquals(setOf("had"), turns.begin())
        assertEquals(emptyList(), planned.toList(), "they run")

        clock.instant += 5.minutes
        plans.value = listOf(had, late("new"))
        assertEquals(setOf("new"), turns.begin())

        assertEquals(listOf("had" to clock.instant + RefreshSchedule.YIELD), planned.toList())
    }

    /** Refreshed more often than the viewer is to wait for it. */
    @Test
    fun twoTurnsAreNoCloserThanAsked() = test {
        val started = clock.instant
        val plan = RefreshPlan("guide", 6.hours.inWholeMilliseconds, (started - 7.hours).toEpochMilliseconds(), createdAt = null)
        val tasks = object : RefreshTasks {
            override suspend fun all() = emptyMap<String, RefreshTask>()
            override suspend fun plan(id: String, interval: Duration, at: Instant) = Unit
            override suspend fun cancel(id: String) = Unit
        }
        val content = LateContents({ listOf(plan) }, { true }, { RefreshSchedule(flowOf(listOf(plan)), tasks, clock) }, tasks)
        // Made anew each time, as by a process that was killed.
        suspend fun begin(least: Duration) = OpeningRefreshes(listOf(content), { DeviceSettingStore(data.database.await(), clock) }, clock, Dispatchers.IO, least).begin()

        assertEquals(setOf("guide"), begin(12.hours))
        clock.instant = started + 7.hours
        assertEquals(emptySet(), begin(12.hours))
        clock.instant = started + 12.hours
        assertEquals(setOf("guide"), begin(12.hours))
        clock.instant = started + 18.hours
        assertEquals(setOf("guide"), begin(Duration.ZERO), "its own interval, as before")
    }

    /** By a key, then as the app is left. */
    @Test
    fun aTurnGivenBackTwiceMovesBackOnce() = test {
        val started = clock.instant
        val plan = RefreshPlan("guide", 6.hours.inWholeMilliseconds, (started - 7.hours).toEpochMilliseconds(), createdAt = null)
        val tasks = object : RefreshTasks {
            override suspend fun all() = emptyMap<String, RefreshTask>()
            override suspend fun plan(id: String, interval: Duration, at: Instant) = Unit
            override suspend fun cancel(id: String) = Unit
        }
        val content = LateContents({ listOf(plan) }, { true }, { RefreshSchedule(flowOf(listOf(plan)), tasks, clock) }, tasks)
        val turns = OpeningRefreshes(listOf(content), { DeviceSettingStore(data.database.await(), clock) }, clock, Dispatchers.IO, 12.hours, againAfter = 1.hours)

        val turn = turns.begin()
        turns.giveBack(turn)
        turns.giveBack(turn)

        clock.instant = started + 50.minutes
        assertEquals(emptySet(), turns.begin())
        clock.instant = started + 1.hours
        assertEquals(setOf("guide"), turns.begin())
    }

    private companion object {
        const val LIST = "/list.m3u"
        const val GUIDE = "/guide.xml"
    }
}
