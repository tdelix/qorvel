package io.github.zimbrel.qorvel.tv.work

import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDiskIOException
import android.database.sqlite.SQLiteFullException
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.sources.SecretField
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import io.github.zimbrel.qorvel.tv.SecondGraphContext
import io.github.zimbrel.qorvel.tv.db.damage
import io.github.zimbrel.qorvel.tv.sources.DataFailure
import io.github.zimbrel.qorvel.tv.sources.SourceState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.SocketEffect
import okhttp3.Request
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** The scheduled refresh, from its task to the cache, over a local provider. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
class SourceRefreshWorkTest : RefreshWorkTest(Refreshed.SOURCE) {

    private fun add(secrets: SourceSecrets = SourceSecrets.M3u(app.address(LIST)), address: SourceAddress? = null): String {
        graph.start()
        val id = runBlocking { graph.sources.await().add("List", address, secrets) }
        await("the task") { task(id) != null }
        return id
    }

    /** A source whose list was imported, then one day went by. */
    private fun late(): String {
        app.serveList(LIST, "Alpha")
        val id = add()
        runBlocking { graph.importer.await().import(id) }
        clock.instant += 1.hours
        await("the next refresh") { next(id) == clock.instant + 23.hours }
        clock.instant += 23.hours
        app.routes()
        return id
    }

    private fun names(id: String) = runBlocking { graph.channels.await().names(id).map { it.name } }
    private fun refreshedAt(id: String) = runBlocking { graph.sources.await().open(id)!!.source.last_refreshed_at }?.let(Instant::fromEpochMilliseconds)

    @Test
    fun aSourceHasOnePeriodicTaskUntilItIsDeleted() {
        val id = add()

        assertEquals(24.hours, task(id)!!.interval)
        assertEquals(clock.instant + 24.hours, next(id))

        runBlocking { graph.sources.await().delete(id) }
        await("the end of the task") { task(id) == null }
        assertEquals("nothing was asked of the provider", emptyList<String>(), app.routes())
    }

    @Test
    fun anotherIntervalChangesTheTaskSixHoursAtLeast() {
        val id = add()

        runBlocking { graph.sources.await().setRefreshInterval(id, 1.hours) }

        await("the interval") { task(id)!!.interval == 6.hours }
        assertEquals(clock.instant + 6.hours, next(id))
    }

    /** At the opening of the app, which finds the source late. */
    @Test
    fun aLateSourceIsRefreshedWhenTheAppOpens() {
        val id = late()
        app.serveList(LIST, "Beta", "Gamma")

        runBlocking { graph.refreshLate().join() }
        assertEquals(clock.instant, next(id))
        launch(id)

        await("the list") { names(id) == listOf("Beta", "Gamma") }
        await("the next refresh") { next(id) == clock.instant + 24.hours }
        assertEquals(clock.instant, refreshedAt(id))
        assertEquals(listOf(LIST), app.routes())
    }

    @Test
    fun aSourceUpToDateIsNotAskedFor() {
        val id = late()
        clock.instant -= 1.minutes

        assertEquals(RefreshEnd.DONE, run(id))
        runBlocking { graph.refreshLate().join() }

        assertEquals(clock.instant + 1.minutes, next(id))
        assertEquals(emptyList<String>(), app.routes())
    }

    /** Its wait is counted with the source, longer than that of its task. */
    private fun failsAgain(id: String, wait: Duration) {
        launch(id)
        await("the new try, $wait later") { task(id)?.running == false && next(id) == clock.instant + wait }
        clock.instant += wait
    }

    @Test
    fun aSilentProviderIsAskedAgainAfterAWait() {
        val id = late()
        app.answer(LIST) { MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build() }

        failsAgain(id, 15.minutes)
        assertEquals(listOf("Alpha"), names(id))
        failsAgain(id, 30.minutes)

        app.serveList(LIST, "Beta")
        launch(id)
        await("the list") { names(id) == listOf("Beta") }
        await("the next refresh") { next(id) == clock.instant + 24.hours }
        clock.instant += 24.hours
        app.answer(LIST) { MockResponse(code = 503) }
        failsAgain(id, 15.minutes)
    }

    @Test
    fun theTriesEndAndLeaveTheSourceToItsNextPeriod() {
        val id = late()
        app.answer(LIST) { MockResponse(code = 503) }

        listOf(15.minutes, 30.minutes, 1.hours, 2.hours, 4.hours, 24.hours).forEach { failsAgain(id, it) }
        assertEquals(6, app.routes().size)
    }

    /** What the viewer does within a quarter of an hour: neither the way back into the app, nor the end of a playback, nor the task asks again. */
    private fun assertAskedOnce(answer: () -> MockResponse) {
        val id = late()
        app.answer(LIST, answer)
        launch(id)
        await("the end of the run") { task(id)?.running == false }
        assertEquals(1, app.routes().size)

        repeat(5) {
            clock.instant += 2.minutes
            graph.setInFront(false)
            graph.setInFront(true)
            runBlocking { graph.refreshLate().join() }
            runBlocking { watch().cancelAndJoin(); graph.refreshLate().join() }
            launch(id)
            await("the end of the run") { task(id)?.running == false }
        }
        assertEquals(emptyList<String>(), app.routes())
        assertTrue("its task waits", next(id)!! > clock.instant)
        assertEquals(listOf("Alpha"), names(id))

        // By hand, at any time; what it brings ends the wait.
        app.serveList(LIST, "Beta")
        runBlocking { graph.importer.await().import(id) }
        assertEquals(1, app.routes().size)
        assertEquals(listOf("Beta"), names(id))
        await("the next refresh") { next(id) == clock.instant + 24.hours }
    }

    @Test
    fun aSourceThatIsRefusedIsNotAskedForAtEachReturn() = assertAskedOnce { MockResponse(code = 403) }

    @Test
    fun norOneThatIsAskedForTooOften() = assertAskedOnce { MockResponse(code = 429) }

    @Test
    fun norOneWhoseServerIsInTrouble() = assertAskedOnce { MockResponse(code = 503) }

    @Test
    fun norOneWhoseListIsEmpty() = assertAskedOnce { MockResponse(body = "#EXTM3U\n") }

    @Test
    fun whatTheProviderRefusesIsNotAskedAgain() {
        val id = late()
        app.answer(LIST) { MockResponse(code = 403) }

        assertEquals(RefreshEnd.DONE, run(id))
        assertEquals(1, app.routes().size)

        assertEquals(listOf("Alpha"), names(id))
        await("a whole interval") { next(id) == clock.instant + 24.hours }
    }

    @Test
    fun withoutItsSecretsOrTheSourceNothingIsAsked() {
        val id = late()
        runBlocking { graph.vault.await().remove(SecretField.LIST_URL.keyOf(id)) }

        assertEquals(RefreshEnd.DONE, run(id))
        assertEquals(RefreshEnd.DONE, run("gone"))

        assertEquals(emptyList<String>(), app.routes())
    }

    /**
     * The list on its way, credentials included, is in the private folder the importer empties, and goes with the run, which stops
     * as the app goes behind another: that one may use the same account. No failure: it is due still, for when the app is back.
     */
    @Test
    fun aRunStoppedHalfwayLeavesTheListAsItWas() {
        val id = late()
        val before = refreshedAt(id)
        val due = next(id)
        app.holdList(LIST, release)

        launch(id)
        await("the download") { app.lists().isNotEmpty() }
        assertEquals(emptyList<File>(), SecondGraphContext().externalCacheDir?.walk()?.filter { it.isFile }?.toList().orEmpty())
        graph.setInFront(false)

        await("the end of the run") { task(id)?.running == false && app.lists().isEmpty() }
        assertEquals(listOf("Alpha"), names(id))
        assertEquals(before, refreshedAt(id))
        assertEquals(RefreshTask(24.hours, due, tries = 0), task(id))
        assertEquals(null, runBlocking { graph.sources.await().all().single { it.id == id }.failure })
    }

    @Test
    fun aDatabaseThatDoesNotOpenIsTriedAgainLater() {
        graph = app.start { throw SQLiteDiskIOException("fictive") }
        graph.start()

        assertEquals(RefreshEnd.TRY_AGAIN, run("any"))
    }

    /** It waits for the user to set it aside. */
    @Test
    fun aDamagedDatabaseIsLeftAsItIs() {
        val id = late()
        app.stop()
        app.database.damage()
        val damaged = app.database.readBytes()
        graph = app.start()
        graph.start()

        assertEquals(RefreshEnd.DONE, run(id))

        assertArrayEquals(damaged, app.database.readBytes())
        assertTrue("its task waits too", task(id) != null)
    }

    @Test
    fun aFullStorageIsNotWrittenToAgainAtOnce() {
        graph = app.start { throw SQLiteFullException("fictive") }

        assertEquals(RefreshEnd.DONE, run("any"))
    }

    /** The empty database has no source left, and none of them was deleted one by one. */
    @Test
    fun theTasksOfADatabaseSetAsideGoWithIt() {
        val id = late()
        app.stop()
        app.database.damage()
        graph = app.start()
        graph.start()
        graph.sourceFlow.start("")
        await("the failure") { (graph.sourceFlow.state.value as? SourceState.Unavailable)?.reason == DataFailure.DAMAGED }
        assertTrue(task(id) != null)

        graph.sourceFlow.startOver()

        await("the end of the task") { task(id) == null }
    }

    // --- a playback goes first

    private fun allowConnections(count: Int) =
        SQLiteDatabase.openDatabase(app.database.path, null, SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING)
            .use { it.execSQL("UPDATE source SET max_connections = $count") }

    private fun awaitPostponed(id: String) {
        await("the task put off") { task(id)?.running == false && next(id) == clock.instant + 30.minutes }
        assertEquals("no try was spent", 0, task(id)!!.tries)
        assertEquals(listOf("Alpha"), names(id))
    }

    /** At the end of [playback]. */
    private fun assertRefreshed(id: String, playback: Job) {
        app.serveList(LIST, "Beta")
        clock.instant += 1.minutes
        playback.cancel()
        await("the task asked for") { next(id) == clock.instant }
        launch(id)
        await("the list") { names(id) == listOf("Beta") }
        await("the next refresh") { next(id) == clock.instant + 24.hours }
    }

    private fun assertNotStartedDuringAPlayback(connections: Int) {
        val id = late()
        allowConnections(connections)
        val playback = watch()

        launch(id)

        awaitPostponed(id)
        assertEquals(emptyList<String>(), app.routes())
        assertRefreshed(id, playback)
    }

    private fun assertStoppedByAPlayback(connections: Int) {
        val id = late()
        allowConnections(connections)
        val before = refreshedAt(id)
        app.holdList(LIST, release)
        launch(id)
        await("the download") { app.lists().isNotEmpty() }

        val playback = watch()

        awaitPostponed(id)
        assertEquals(emptyList<File>(), app.lists())
        assertEquals(before, refreshedAt(id))
        assertRefreshed(id, playback)
    }

    @Test
    fun aRefreshDoesNotStartDuringAPlayback() = assertNotStartedDuringAPlayback(connections = 1)

    @Test
    fun itDoesNotStartEitherWithConnectionsToSpare() = assertNotStartedDuringAPlayback(connections = 3)

    @Test
    fun aPlaybackStopsARefresh() = assertStoppedByAPlayback(connections = 1)

    @Test
    fun aPlaybackStopsItTooWithConnectionsToSpare() = assertStoppedByAPlayback(connections = 3)

    // --- one connection at a time

    /** The player stops its stream without waiting: what is late as it ends is not asked for beside it. */
    @Test
    fun aRefreshWaitsForTheStreamThatIsClosing() {
        val id = late()
        app.serveList(LIST, "Beta")
        val stream = graph.streamGate.ticket()
        graph.streamGate.enter(stream)

        launch(id)
        Thread.sleep(A_WHILE_MS)
        assertEquals("beside the stream", emptyList<String>(), app.routes())
        graph.streamGate.leave(stream)

        await("the list") { names(id) == listOf("Beta") }
    }

    /** The first import of a source, by the screen that opens it once the player is left. */
    @Test
    fun aSourceOpenedWaitsForTheStreamThatIsClosing() {
        app.serveList(LIST, "Beta")
        val id = add()
        val stream = graph.streamGate.ticket()
        graph.streamGate.enter(stream)

        graph.sourceFlow.start("")
        Thread.sleep(A_WHILE_MS)
        assertEquals("beside the stream", emptyList<String>(), app.routes())
        graph.streamGate.leave(stream)

        await("the list") { names(id) == listOf("Beta") }
    }

    /** Nothing was asked of the provider: the source waits as one that gave way, not as one that failed, and keeps its list. */
    @Test
    fun aRefreshPutOffForAStreamThatStaysOpenIsNoFailure() {
        val id = late()
        app.serveList(LIST, "Beta")
        val stream = graph.streamGate.ticket()
        graph.streamGate.enter(stream)

        launch(id)
        await("the task put off") { task(id)?.running == false && next(id) == clock.instant + 30.minutes }
        assertEquals("no try was spent", 0, task(id)!!.tries)
        assertEquals(listOf("Alpha"), names(id))
        assertEquals(emptyList<String>(), app.routes())

        graph.streamGate.leave(stream)
        runBlocking { graph.refreshLate().join() }
        assertEquals("nor a wait counted with the source", clock.instant, next(id))
        launch(id)
        await("the list") { names(id) == listOf("Beta") }
    }

    /** The user opens it again at once: no wait is counted with it. */
    @Test
    fun aSourceThatCouldNotBeOpenedBesideAStreamOpensOnTheNextTry() {
        app.serveList(LIST, "Beta")
        val id = add()
        val stream = graph.streamGate.ticket()
        graph.streamGate.enter(stream)

        graph.sourceFlow.start("")
        await("the failure") { (graph.sourceFlow.state.value as? SourceState.Editing)?.failure != null }
        assertEquals(emptyList<String>(), app.routes())
        assertEquals("still there", listOf(id), runBlocking { graph.sources.await().all().map { it.id } })

        graph.streamGate.leave(stream)
        graph.sourceFlow.open(id)
        await("the channels") { graph.sourceFlow.state.value is SourceState.Watching }
        assertEquals(listOf("Beta"), names(id))
    }

    /** Its server is slow, or does not answer any more: the connection is closed before the channel opens its own, whatever it was doing. */
    @Test
    fun aRefreshThatGivesWayHasClosedItsConnection() = WatchedConnections(app.server.port).use { relay ->
        app.serveList(LIST, "Alpha")
        val id = add(SourceSecrets.M3u(relay.url(LIST)))
        val downloading = CountDownLatch(1)
        for (answer in listOf(LIST_ON_ITS_WAY, NO_ANSWER)) {
            if (answer == LIST_ON_ITS_WAY) app.holdList(LIST, release) else app.answer(LIST) { downloading.countDown(); release.await(); MockResponse(code = 503) }
            clock.instant += 30.hours
            launch(id)
            try {
                await("the download, $answer") { if (answer == LIST_ON_ITS_WAY) app.lists().isNotEmpty() else downloading.count == 0L }
            } catch (e: AssertionError) {
                throw AssertionError("${e.message}; still running: ${task(id)?.running}, lists asked of the provider: ${app.routes().size}", e)
            }

            assertEquals(answer, 1, relay.openNow())
            val playback = watch()
            runBlocking { graph.awaitYield() }
            Thread.sleep(SEEN_CLOSED_MS)
            assertEquals(answer, 0, relay.openNow())
            holdPlaybacks()
            // Over for good: the next run would give way to it, and ask for nothing.
            runBlocking { playback.cancelAndJoin() }
            await("the end of the run") { task(id)?.running == false }
        }
    }

    // Each has its own app, database and server.
    @Test
    fun bench01() = aRefreshThatGivesWayHasClosedItsConnection()

    @Test
    fun bench02() = aRefreshThatGivesWayHasClosedItsConnection()

    @Test
    fun bench03() = aRefreshThatGivesWayHasClosedItsConnection()

    @Test
    fun bench04() = aRefreshThatGivesWayHasClosedItsConnection()

    @Test
    fun bench05() = aRefreshThatGivesWayHasClosedItsConnection()

    @Test
    fun bench06() = aRefreshThatGivesWayHasClosedItsConnection()

    @Test
    fun bench07() = aRefreshThatGivesWayHasClosedItsConnection()

    @Test
    fun bench08() = aRefreshThatGivesWayHasClosedItsConnection()

    @Test
    fun bench09() = aRefreshThatGivesWayHasClosedItsConnection()

    @Test
    fun bench10() = aRefreshThatGivesWayHasClosedItsConnection()

    @Test
    fun bench11() = aRefreshThatGivesWayHasClosedItsConnection()

    @Test
    fun bench12() = aRefreshThatGivesWayHasClosedItsConnection()

    @Test
    fun bench13() = aRefreshThatGivesWayHasClosedItsConnection()

    @Test
    fun bench14() = aRefreshThatGivesWayHasClosedItsConnection()

    @Test
    fun bench15() = aRefreshThatGivesWayHasClosedItsConnection()

    @Test
    fun bench16() = aRefreshThatGivesWayHasClosedItsConnection()

    @Test
    fun bench17() = aRefreshThatGivesWayHasClosedItsConnection()

    @Test
    fun bench18() = aRefreshThatGivesWayHasClosedItsConnection()

    @Test
    fun bench19() = aRefreshThatGivesWayHasClosedItsConnection()

    @Test
    fun bench20() = aRefreshThatGivesWayHasClosedItsConnection()

    @Test
    fun bench21() = aRefreshThatGivesWayHasClosedItsConnection()

    @Test
    fun bench22() = aRefreshThatGivesWayHasClosedItsConnection()

    @Test
    fun bench23() = aRefreshThatGivesWayHasClosedItsConnection()

    @Test
    fun bench24() = aRefreshThatGivesWayHasClosedItsConnection()

    @Test
    fun bench25() = aRefreshThatGivesWayHasClosedItsConnection()

    @Test
    fun bench26() = aRefreshThatGivesWayHasClosedItsConnection()

    @Test
    fun bench27() = aRefreshThatGivesWayHasClosedItsConnection()

    @Test
    fun bench28() = aRefreshThatGivesWayHasClosedItsConnection()

    @Test
    fun bench29() = aRefreshThatGivesWayHasClosedItsConnection()

    @Test
    fun bench30() = aRefreshThatGivesWayHasClosedItsConnection()

    /** What it reads may take long to be written on an old box: its connection does not wait for that. */
    @Test
    fun aRefreshBusyWithWhatItReadHasClosedItsConnection() = WatchedConnections(app.server.port).use { relay ->
        app.holdList(LIST, release)
        val reading = CountDownLatch(1)
        val written = CountDownLatch(1)
        val refresh = CoroutineScope(Dispatchers.IO).async {
            graph.priority.unlessPlaying {
                graph.net.get(relay.url(LIST)) { reading.countDown(); written.await() }
            }
        }
        await("the download") { reading.count == 0L }
        assertEquals(1, relay.openNow())

        val playback = watch()
        runBlocking { graph.awaitYield() }
        Thread.sleep(SEEN_CLOSED_MS)
        try {
            assertEquals(0, relay.openNow())
        } finally {
            written.countDown()
            playback.cancel()
        }
        assertFalse(runBlocking { refresh.await() })
    }

    /** Another device may use the account from then on. */
    @Test
    fun noConnectionIsKeptOnceTheAppIsLeft() = WatchedConnections(app.server.port).use { relay ->
        app.serveList(LIST, "Alpha")
        val id = add(SourceSecrets.M3u(relay.url(LIST)))
        runBlocking { graph.importer.await().import(id) }
        assertEquals("one waits for the next request", 1, relay.openNow())

        graph.setInFront(false)
        Thread.sleep(SEEN_CLOSED_MS)
        assertEquals("left", 0, relay.openNow())

        // Such as one that was ending as the app was left.
        graph.okHttp.newCall(Request.Builder().url(relay.url(LIST)).build()).execute().use { it.body.string() }
        Thread.sleep(SEEN_CLOSED_MS)
        assertEquals("a request that ends later", 0, relay.openNow())
    }

    /** The app left for a moment, such as for a window of the system: what is being read goes on, and nothing is asked for again. */
    @Test
    fun whatIsBeingReadOutlivesAShortAbsence() = WatchedConnections(app.server.port).use { relay ->
        val body = "#EXTM3U\n".repeat(100)
        app.answer(LIST) { MockResponse.Builder().body(body).throttleBody(body.length / 4L, 200, TimeUnit.MILLISECONDS).build() }

        val read = graph.okHttp.newCall(Request.Builder().url(relay.url(LIST)).build()).execute().use {
            graph.setInFront(false)
            Thread.sleep(SEEN_CLOSED_MS)
            assertEquals("in use", 1, relay.openNow())
            graph.setInFront(true)
            it.body.string()
        }

        assertEquals(body, read)
        Thread.sleep(SEEN_CLOSED_MS)
        assertEquals(listOf(LIST), app.routes())
    }

    private companion object {
        const val A_WHILE_MS = 500L
        const val SEEN_CLOSED_MS = 300L
        const val LIST_ON_ITS_WAY = "a list on its way"
        const val NO_ANSWER = "no answer yet"
        const val LIST = "/secret/list.m3u"
    }
}
