package io.github.zimbrel.qorvel.tv.work

import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDiskIOException
import android.database.sqlite.SQLiteFullException
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.sources.SecretField
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.SecondGraphContext
import io.github.zimbrel.qorvel.tv.db.damage
import io.github.zimbrel.qorvel.tv.sources.DataFailure
import io.github.zimbrel.qorvel.tv.sources.SourceState
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.SocketEffect
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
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

    private companion object {
        const val LIST = "/secret/list.m3u"
    }
}
