package io.github.zimbrel.qorvel.tv.work

import android.os.Process
import io.github.zimbrel.qorvel.core.db.EpgMatchStore
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.GuideWindow
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sync.Viewing
import io.github.zimbrel.qorvel.tv.HANG_GUARD_MS
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

/** The scheduled import of the guides, from their tasks to the programmes of the channels. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
class GuideRefreshWorkTest : RefreshWorkTest(Refreshed.GUIDE) {

    private lateinit var source: String

    /** A source with its [channels], which announces no guide. */
    private fun addSource(vararg channels: String = arrayOf("one")): String = runBlocking {
        graph.start()
        serveChannels(*channels)
        graph.sources.await().add("List", null, SourceSecrets.M3u(app.address(LIST))).also { graph.importer.await().import(it) }
    }.also { app.routes() }

    private fun serveChannels(vararg ids: String) =
        app.answer(LIST, "#EXTM3U\n" + ids.joinToString("") { "#EXTINF:-1 tvg-id=\"$it\",$it\nhttp://stream.invalid/$it\n" })

    private fun serveGuide(vararg ids: String = arrayOf("one")) = app.answer(GUIDE, guide(*ids))

    /** Its programmes are to come at the next import still: a guide without any gives way to nothing. */
    private fun guide(vararg ids: String): String {
        val start = XMLTV.format(Instant.ofEpochMilli((clock.instant + 20.hours).toEpochMilliseconds()))
        return ids.joinToString("", "<tv>", "</tv>") { "<channel id=\"$it\"/><programme channel=\"$it\" start=\"$start\"><title>Film</title></programme>" }
    }

    /** The connections the account of the source allows. */
    private var allowed = 1

    private fun addGuide(): String {
        source = addSource()
        runBlocking { graph.sources.await().setMaxConnections(source, allowed) }
        val id = runBlocking {
            val guides = graph.guides.await()
            guides.add(app.address(GUIDE)).also { guides.link(source, it, GuideOrigin.MANUAL) }
        }
        await("the task") { task(id) != null }
        return id
    }

    /** A guide imported by its task, whose next one is half a day later. */
    private fun addImportedGuide(): String {
        serveGuide()
        val id = addGuide()
        launch(id)
        await("the next import") { next(id) == clock.instant + 12.hours }
        app.routes()
        return id
    }

    private fun matched() = runBlocking { graph.guideMatches.await().matches(source).values.map { it.xmltvId }.toSet() }

    @Test
    fun aGuideHasOnePeriodicTaskWhichBringsItsProgrammes() {
        serveGuide()
        val id = addGuide()
        assertEquals(12.hours, task(id)!!.interval)
        assertEquals(clock.instant, next(id))
        assertEquals(emptySet<String>(), matched())

        launch(id)

        await("the match of its channel") { matched() == setOf("one") }
        await("the next import") { next(id) == clock.instant + 12.hours }
        assertEquals(listOf(GUIDE), app.routes())
        assertEquals(RefreshEnd.DONE, run(id))
        assertEquals("it is not due", emptyList<String>(), app.routes())

        serveGuide("other")
        clock.instant += 12.hours
        launch(id)
        await("the match undone") { matched().isEmpty() }
    }

    /** What is computed from the lists and the guides asks nothing of a provider. */
    @Test
    fun whatAsksNothingDoesNotWaitForTheStreamToClose() {
        allowed = 2
        serveGuide()
        val id = addGuide()
        val stream = graph.streamGate.ticket()
        graph.streamGate.enter(stream)

        val first = measureTime { assertEquals(RefreshEnd.DONE, run(id)) }
        val late = measureTime { runBlocking { graph.refreshLate().join() } }
        graph.streamGate.leave(stream)

        assertTrue("a first guide: $first", first < 5.seconds)
        assertTrue("what is late: $late", late < 5.seconds)
    }

    @Test
    fun aGuideDeletedUnlinkedOrGoneWithItsSourceLosesItsTaskAlone() {
        val deleted = addGuide()
        val (unlinked, announced) = runBlocking {
            val guides = graph.guides.await()
            app.answer(LIST, "#EXTM3U url-tvg=\"${app.address("/announced.xml")}\"\n#EXTINF:-1,one\nhttp://stream.invalid/one\n")
            graph.importer.await().import(source)
            val other = guides.add(app.address("/other.xml")).also { guides.link(source, it, GuideOrigin.MANUAL) }
            val announced = graph.announcedGuides.await()
            app.answer("/announced.xml") { MockResponse(code = 503) }
            runCatching { announced.accept(announced.proposals(source).single()) }
            other to guides.all().single { it.announcedBy == source }.id
        }
        await("the tasks") { listOf(unlinked, announced).all { task(it) != null } }

        runBlocking { graph.guides.await().delete(deleted) }
        await("the end of the first") { task(deleted) == null }
        runBlocking { graph.guides.await().unlink(source, unlinked) }
        await("the end of the second") { task(unlinked) == null }
        assertTrue(task(announced) != null)
        assertTrue("the tasks of the sources are not its own", task(source, Refreshed.SOURCE) != null)

        runBlocking { graph.sources.await().delete(source) }
        await("the end of the last") { task(announced) == null }
    }

    /** A broken guide, or an empty one, may be as long to download as a good one: opening the app must not ask for it each time. */
    @Test
    fun aGuideThatGivesNothingWaitsLongerEachTimeWhateverTheAppDoes() {
        val id = addImportedGuide()
        clock.instant += 12.hours
        app.answer(GUIDE) { MockResponse(code = 503) }
        launch(id)
        await("the second try") { next(id) == clock.instant + 15.minutes }
        assertEquals(listOf(GUIDE), app.routes())
        assertEquals(setOf("one"), matched())
        assertEquals("the guide alone counts its tries", 0, task(id)!!.tries)

        clock.instant += 10.minutes
        runBlocking { graph.refreshLate().join() }
        assertEquals(clock.instant + 5.minutes, next(id))
        assertEquals(RefreshEnd.DONE, run(id))
        assertEquals(emptyList<String>(), app.routes())

        clock.instant += 5.minutes
        app.answer(GUIDE, "<tv></tv>")
        launch(id)
        await("the third try") { next(id) == clock.instant + 30.minutes }

        clock.instant += 30.minutes
        app.answer(GUIDE) { MockResponse(code = 403) }
        launch(id)
        await("the next period") { next(id) == clock.instant + 12.hours }
    }

    @Test
    fun aChannelTheSourceGainsHasTheGuideAskedForAgain() {
        val id = addImportedGuide()
        serveGuide("one", "two")
        clock.instant += 12.hours
        launch(id)
        await("the next import") { next(id) == clock.instant + 12.hours }
        clock.instant += 2.hours
        serveChannels("one", "two")

        runBlocking { graph.importer.await().import(source) }

        await("the task asked for") { next(id)!! <= clock.instant }
        launch(id)
        await("the channel gained") { matched() == setOf("one", "two") && next(id) == clock.instant + 12.hours }
    }

    /** The guide is in place, its task not over yet: the next run, half a day later, is planned already. */
    @Test
    fun aChannelGainedWhileTheTaskClassifiesHasTheGuideAskedSoon() {
        val id = addImportedGuide()
        serveGuide("one", "two")
        clock.instant += 12.hours
        val classifying = CountDownLatch(1)
        app.beforeQuery = { sql ->
            if ("AS epg_channel_id" in sql) {
                classifying.countDown()
                release.await(HANG_GUARD_MS, TimeUnit.MILLISECONDS)
            }
        }
        launch(id)
        await("the channels to be classified") { classifying.count == 0L }
        assertTrue(task(id)!!.running)
        serveChannels("one", "two")

        runBlocking { graph.importer.await().import(source) }
        release.countDown()

        await("the task asked for") { next(id) == clock.instant + 1.hours }
        clock.instant += 1.hours
        launch(id)
        await("the next import") { next(id) == clock.instant + 12.hours }
        assertEquals(setOf("one", "two"), matched())
    }

    @Test
    fun anAddressChangedDuringTheImportIsAskedSoon() = assertNewAddressIsAskedSoon(MockResponse(body = guide("one")))

    /** Often why it is changed: the previous account is refused. */
    @Test
    fun anAddressChangedWhileTheOldOneIsRefusedIsAskedSoon() = assertNewAddressIsAskedSoon(MockResponse(code = 403))

    @Test
    fun anAddressChangedWhileTheOldOneGivesNothingIsAskedSoon() = assertNewAddressIsAskedSoon(MockResponse(body = "<tv></tv>"))

    /** Behind another app nothing is asked: the guide is no later for it once the app is back. */
    @Test
    fun anImportStoppedBehindAnotherAppIsNotPutOff() {
        val id = addImportedGuide()
        clock.instant += 12.hours
        val asked = CountDownLatch(1)
        app.answer(GUIDE) { asked.countDown(); release.await(HANG_GUARD_MS, TimeUnit.MILLISECONDS); MockResponse(body = guide("other")) }
        launch(id)
        await("the download") { asked.count == 0L }

        graph.setInFront(false)

        await("the run stopped") { task(id)?.running == false }
        assertEquals(clock.instant, next(id))
        assertEquals(setOf("one"), matched())
    }

    /** The address changes before the old one gives its [answer]. */
    private fun assertNewAddressIsAskedSoon(answer: MockResponse) {
        val id = addGuide()
        val asked = CountDownLatch(1)
        app.answer(GUIDE) { asked.countDown(); release.await(HANG_GUARD_MS, TimeUnit.MILLISECONDS); answer }
        launch(id)
        await("the download") { asked.count == 0L }

        runBlocking { graph.guides.await().update(id, 0, 12.hours.inWholeMilliseconds, app.address("/moved.xml")) }
        release.countDown()

        await("the task asked for") { task(id)?.running == false && next(id) == clock.instant + 30.minutes }
        assertEquals(emptySet<String>(), matched())
    }

    // --- a playback goes first

    private fun awaitPostponed(id: String) {
        await("the task put off") { task(id)?.running == false && next(id) == clock.instant + 30.minutes }
        assertEquals("no try was spent", 0, task(id)!!.tries)
        assertEquals("nor any failure counted", true, runBlocking { graph.guides.await().plans().single().isDue(clock.instant) })
        assertEquals(setOf("one"), matched())
    }

    /** At the end of [playback]. */
    private fun assertImported(id: String, playback: Job) {
        serveGuide("other")
        clock.instant += 1.minutes
        playback.cancel()
        await("the task asked for") { next(id) == clock.instant }
        launch(id)
        await("the guide") { matched().isEmpty() }
    }

    @Test
    fun anImportDoesNotStartDuringAPlayback() {
        val id = addImportedGuide()
        clock.instant += 12.hours
        val playback = watch()

        launch(id)

        awaitPostponed(id)
        assertEquals(emptyList<String>(), app.routes())
        assertImported(id, playback)
    }

    /** The channels whose programmes end first show none, for as long as something plays whenever the app is in front. */
    @Test
    fun aGuideThatEndsForSomeChannelsIsNotImportedDuringAPlayback() {
        val began = clock.instant
        fun hours(id: String, count: Int) = (0 until count).joinToString("") {
            val (start, stop) = listOf(it, it + 1).map { hour -> XMLTV.format(Instant.ofEpochMilli((began + hour.hours).toEpochMilliseconds())) }
            "<programme channel=\"$id\" start=\"$start\" stop=\"$stop\"><title>$id $it</title></programme>"
        }
        app.answer(GUIDE, "<tv><channel id=\"one\"/><channel id=\"two\"/>${hours("one", 150)}${hours("two", 24)}</tv>")
        val id = addGuide()
        serveChannels("one", "two")
        runBlocking { graph.importer.await().import(source) }
        launch(id)
        await("the match of both") { matched() == setOf("one", "two") && task(id)?.running == false }
        app.routes()
        fun lines() = runBlocking {
            val from = clock.instant
            val window = GuideWindow(listOf("one", "two").map { Channel(source, "t:$it") }, from, from + 1.hours)
            graph.guideWindows(flowOf(window), "fr").first().rows.map { row -> row.lastOrNull { it.start <= from && from < it.stop }?.title }
        }
        assertEquals(listOf("one 0", "two 0"), lines())
        watch()

        repeat(4) {
            clock.instant += 12.hours
            launch(id)
            await("the task put off") { task(id)?.running == false && next(id) == clock.instant + 30.minutes }
            // As the app comes back in front.
            runBlocking { graph.refreshLate().join() }
        }

        assertEquals(listOf("one 48", null), lines())
        assertEquals(emptyList<String>(), app.routes().filter { it == GUIDE })
    }

    @Test
    fun aPlaybackStopsAnImport() {
        val id = addImportedGuide()
        clock.instant += 12.hours
        val asked = CountDownLatch(1)
        app.answer(GUIDE) { asked.countDown(); release.await(HANG_GUARD_MS, TimeUnit.MILLISECONDS); MockResponse(body = guide("other")) }
        launch(id)
        await("the download") { asked.count == 0L }

        val playback = watch()
        runBlocking { graph.awaitYield() }

        awaitPostponed(id)
        release.countDown()
        assertImported(id, playback)
    }

    /** Downloaded, it asks nothing more: the channel starts at once, and the guide is not to be asked for again. */
    @Test
    fun aGuideThatIsDownloadedIsWrittenBesideThePlayback() {
        val (id, isWriting) = writeHeld()
        val playback = watch()
        val start = System.nanoTime()
        runBlocking { graph.awaitYield() }
        val waited = System.nanoTime() - start
        assertTrue("the channel waited", waited < TimeUnit.SECONDS.toNanos(1))

        release.countDown()

        await("the guide in place") { matched().isEmpty() }
        await("the next import") { next(id) == clock.instant + 12.hours }
        assertEquals("asked once", listOf(GUIDE), app.routes())
        assertEquals(0L, isWriting.count)
        playback.cancel()
    }

    @Test
    fun aGuideThatIsWrittenStopsBehindAnotherAppAndIsNotPutOff() {
        val (id, _) = writeHeld()
        assertEquals("the file the guide is written from", 1, app.lists().size)

        graph.setInFront(false)
        // Let go before, so short a guide would be in place first.
        await("the stop") { isToldToStop() }
        release.countDown()

        await("the run stopped") { task(id)?.running == false }
        assertEquals(clock.instant, next(id))
        assertEquals(setOf("one"), matched())
        assertEquals("files left", emptyList<File>(), app.lists())
    }

    /** A guide in place, the next one downloaded, whose first programmes are about to be written until [release]. */
    private fun writeHeld(): Pair<String, CountDownLatch> {
        val id = addImportedGuide()
        clock.instant += 12.hours
        serveGuide("other")
        val writing = CountDownLatch(1)
        app.beforeQuery = { sql ->
            if (WRITES.first() in sql) {
                writing.countDown()
                release.await(HANG_GUARD_MS, TimeUnit.MILLISECONDS)
            }
        }
        launch(id)
        await("its programmes") { writing.count == 0L }
        return id to writing
    }

    /** The match of a new list failed. What plays does not hold it back: nothing is asked of the provider. */
    @Test
    fun aListLeftUnmatchedIsMatchedOnceTheFirstScreenIsShown() {
        val id = addUnmatchedList()
        val playback = watch()

        graph.firstScreenShown()

        await("its channels matched") { areMatched() }
        assertEquals(setOf("one"), matched())
        assertEquals(emptyList<String>(), app.routes())
        assertTrue(hasProgrammes(id))
        playback.cancel()
    }

    @Test
    fun aListLeftUnmatchedWaitsForAChannelThatOpens() {
        addUnmatchedList()
        val scope = CoroutineScope(Dispatchers.Default)
        val opening = scope.launch { graph.priority.opening() }
        await("the opening") { runBlocking { graph.priority.viewing.first() } == Viewing.OPENING }

        graph.firstScreenShown()
        Thread.sleep(700)
        assertFalse("beside the opening", areMatched())

        opening.cancel()
        await("its channels matched") { areMatched() }
    }

    /** With a guide in place, which is returned. */
    private fun addUnmatchedList(): String {
        val id = addImportedGuide()
        app.beforeQuery = { if (Throwable().stackTrace.any { call -> call.className == EpgMatchStore::class.java.name && call.methodName == "match" }) error("fictive") }
        serveChannels("one", "two")
        runBlocking { graph.importer.await().import(source) }
        assertFalse("the match failed", areMatched())
        app.beforeQuery = {}
        app.routes()
        return id
    }

    private fun areMatched() = runBlocking { graph.sources.await().all().single { it.id == source }.last_checked_at != null }

    // --- a guide without any programme does not wait

    private fun hasProgrammes(id: String) = runBlocking { graph.guides.await().hasProgrammes(id) }

    /** A guide added, its download under way until [release]. */
    private fun addHeldGuide(answer: () -> MockResponse = { MockResponse(body = guide("one")) }): String {
        val asked = CountDownLatch(1)
        app.answer(GUIDE) { asked.countDown(); release.await(HANG_GUARD_MS, TimeUnit.MILLISECONDS); answer() }
        val id = addGuide()
        launch(id)
        await("the download") { asked.count == 0L }
        return id
    }

    @Test
    fun theFirstImportStartsDuringAPlayback() {
        allowed = 2
        serveGuide()
        watch()
        val id = addGuide()

        launch(id)

        await("the guide") { matched() == setOf("one") }
        await("the next import") { next(id) == clock.instant + 12.hours }
        assertTrue(hasProgrammes(id))
    }

    /** Nor does it wait for the stream to be closed: it comes beside it. */
    @Test
    fun theFirstImportGoesBesideAStreamThatStaysOpen() {
        allowed = 2
        serveGuide()
        watch()
        val stream = graph.streamGate.ticket()
        graph.streamGate.enter(stream)
        val id = addGuide()
        val start = System.nanoTime()

        launch(id)

        await("the guide") { matched() == setOf("one") }
        assertTrue("it waited", System.nanoTime() - start < TimeUnit.SECONDS.toNanos(5))
        graph.streamGate.leave(stream)
    }

    @Test
    fun aPlaybackNeitherStopsTheFirstImportNorWaitsForIt() {
        allowed = 2
        val id = addHeldGuide()

        watch()
        val start = System.nanoTime()
        runBlocking { graph.awaitYield() }
        val waited = System.nanoTime() - start

        assertTrue("the channel waited", waited < TimeUnit.SECONDS.toNanos(1))
        release.countDown()
        await("the guide") { matched() == setOf("one") }
        await("the next import") { next(id) == clock.instant + 12.hours }
        assertEquals("asked once", listOf(GUIDE), app.routes())
    }

    /** Once there, the same guide gives way as any other. */
    @Test
    fun theImportAfterTheFirstGivesWay() {
        allowed = 2
        serveGuide()
        watch()
        val id = addGuide()
        launch(id)
        await("the next import") { next(id) == clock.instant + 12.hours }
        app.routes()
        clock.instant += 12.hours

        launch(id)

        awaitPostponed(id)
        assertEquals(emptyList<String>(), app.routes())
    }

    /** The one connection is that of what plays: the guide comes once it is over, first of all. */
    @Test
    fun theFirstImportWaitsForTheEndOfAPlaybackWhereASingleConnectionIsAllowed() {
        serveGuide()
        watch()
        val id = addGuide()
        app.routes()

        launch(id)

        await("the task put off") { next(id) == clock.instant + 30.minutes }
        assertEquals(emptyList<String>(), app.routes())
        assertFalse(hasProgrammes(id))
    }

    /** Put off for the channel of a viewer without a cap, it would come too late for the one that waits for it to be known below the cap. */
    @Test
    fun aFirstImportThatWasPutOffIsAskedForAtOnceByTheChannelOfAProfileWithARatingCap() {
        serveGuide()
        val id = addGuide()
        watch()
        launch(id)
        await("the task put off") { task(id)?.running == false && next(id) == clock.instant + 30.minutes }
        assertEquals(emptyList<String>(), app.routes())

        runBlocking {
            assertTrue(graph.createProfile("Zoé").await().isMade)
            val limited = graph.profiles().first { all -> all.any { it.name == "Zoé" } }.first { it.name == "Zoé" }.id
            // It gives itself its PIN: the one in use before is either of them, both being as old by a clock that stands still.
            assertTrue(graph.useProfile(limited).await())
            checkNotNull(graph.createPin(limited, checkNotNull(Pin.of("1234"))).await())
            assertTrue(graph.capRating(limited, 12).await())
        }
        assertEquals("nothing asks for it yet", clock.instant + 30.minutes, next(id))
        assertTrue(runBlocking { graph.rated(Channel(source, "t:one"), start = null).first() }.isAwaited)

        await("the task asked for") { next(id) == clock.instant }
        launch(id)
        await("the guide") { hasProgrammes(id) }
        assertTrue("beside what plays", graph.priority.isPlaying)
        assertEquals(listOf(GUIDE), app.routes())
    }

    /** A guide whose programmes are all gone shows nothing either. */
    @Test
    fun aGuideLeftWithoutAnyProgrammeIsImportedDuringAPlayback() {
        allowed = 2
        val id = addImportedGuide()
        clock.instant += 12.days
        runBlocking { graph.guideImporter.await().purgeOrphans() }
        assertFalse(hasProgrammes(id))
        serveGuide()
        watch()

        launch(id)

        await("the guide") { hasProgrammes(id) }
    }

    @Test
    fun aFirstImportThatFailsDuringAPlaybackWaitsAsAnyOther() {
        allowed = 2
        val id = addHeldGuide { MockResponse(code = 503) }
        watch()

        release.countDown()

        await("the second try") { next(id) == clock.instant + 15.minutes }
        serveGuide()
        clock.instant += 15.minutes
        launch(id)
        await("the guide") { matched() == setOf("one") }
    }

    /** The account may allow fewer connections than it says: it would be let in later. */
    @Test
    fun aRefusalDuringAPlaybackIsNotTakenForTheLastWord() {
        allowed = 2
        val id = addHeldGuide { MockResponse(code = 403) }
        watch()

        release.countDown()

        await("the second try") { next(id) == clock.instant + 15.minutes }
    }

    /** It is held in memory, and no more after a restart: nothing is asked then, again and again. */
    @Test
    fun theFirstImportOfAnAddressKeptInMemoryOnlyRunsDuringAPlayback() {
        allowed = 2
        graph = app.start(key = null)
        val unreadable = addGuide()
        graph = app.start(key = null)
        watch()
        app.routes()

        assertEquals(RefreshEnd.DONE, run(unreadable))
        assertEquals(emptyList<String>(), app.routes())
        assertFalse("planned again", next(unreadable) == clock.instant + 30.minutes)

        serveGuide()
        runBlocking { graph.guides.await().update(unreadable, 0, 12.hours.inWholeMilliseconds, app.address(GUIDE)) }
        assertEquals(RefreshEnd.DONE, run(unreadable))
        assertEquals(setOf("one"), matched())
    }

    /** The picture and the screen go first on a box of few cores. */
    @Test
    fun anImportRunsBehindThePictureAndTheScreen() {
        allowed = 2
        val priorities = ConcurrentHashMap<String, Int>()
        app.beforeQuery = { sql ->
            WRITES.filter { it in sql }.forEach { priorities[it] = Process.getThreadPriority(Process.myTid()) }
        }
        serveGuide()
        watch()
        val id = addGuide()

        launch(id)

        await("the guide") { hasProgrammes(id) }
        assertEquals(WRITES.associateWith { Process.THREAD_PRIORITY_BACKGROUND }, priorities.toMap())
        assertEquals(Process.THREAD_PRIORITY_DEFAULT, Process.getThreadPriority(Process.myTid()))
    }

    private companion object {
        /** Read by an import alone: where its programmes go, then the matches they give. */
        val WRITES = listOf("SELECT xmltv_id, id FROM epg_channel", "CASE epg_source.id WHEN")
        val XMLTV: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC)
        const val LIST = "/secret/list.m3u"
        const val GUIDE = "/secret/guide.xml"
    }
}
