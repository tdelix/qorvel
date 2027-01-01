package io.github.zimbrel.qorvel.tv

import android.os.Looper
import androidx.compose.ui.test.ExperimentalTestApi
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.GuideChange
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.work.ForegroundRefreshTasks
import io.github.zimbrel.qorvel.tv.work.RefreshEnd
import io.github.zimbrel.qorvel.tv.work.Refreshed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import okhttp3.Headers.Companion.headersOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Clock

/**
 * What the viewer does to the guides while a channel of their source plays, their server counting the connections: a guide that is downloaded
 * for it is never beside the stream; one its task alone asks for, a new one, comes beside it where the account allows it. Fictive values only.
 */
@OptIn(ExperimentalTestApi::class)
class GuideBesideStreamTest : ProfilesAppTest() {
    private var connections: WatchedConnections? = null
    private val relay get() = checkNotNull(connections)

    /** The streams and the guides, in the order they are asked for; what their server sees open as each guide is. */
    private val asked = CopyOnWriteArrayList<String>()
    private val openAtGuide = CopyOnWriteArrayList<Int>()
    private val release = CountDownLatch(1)

    /** The tasks of the guides run by themselves, as in the app. */
    private val tasksScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Before
    fun runTheTasks() {
        app.guideTasks = ForegroundRefreshTasks(tasksScope, MutableStateFlow(true), Clock.System) { graph.refresh(Refreshed.GUIDE, it) }
    }

    @After
    fun letGo() {
        tasksScope.cancel()
        release.countDown()
        connections?.close()
    }

    /** The app over the list, which announces [announced]. */
    private fun serve(announced: String?) {
        graph = app.start()
        graph.start()
        connections = WatchedConnections(app.server.port)
        app.answer("/1.ts") { asked += STREAM; app.heldStream() }
        app.answer("/2.ts") { asked += OTHER; app.heldStream() }
        val header = announced?.let { " url-tvg=\"${relay.url(it)}\"" }.orEmpty()
        app.answer("/list.m3u", "#EXTM3U$header\n" + (1..3).joinToString("") { "#EXTINF:-1 tvg-id=\"$it\",Fictive $it\n${relay.url("/$it.ts")}\n" })
    }

    /** The guides are given once [release] is down. */
    private fun holdTheGuides() = listOf(ONE, TWO, THREE).forEach { path ->
        app.answer(path) {
            openAtGuide += openNowOnceSeen()
            asked += path
            release.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)
            MockResponse(body = programmes("1"))
        }
    }

    /** The list, announcing [announced], with these [guides] of the user, each asked for once already when it is linked, and answered [body]. */
    private fun play(vararg guides: String, isLinked: Boolean = true, announced: String? = null, body: (path: String) -> String = { EMPTY }): List<String> {
        serve(announced)
        // Not kept for a next request: only what is asked for from the channel on is to be counted.
        listOf(ONE, TWO, THREE).forEach { app.answer(it) { MockResponse(headers = headersOf("Connection", "close"), body = body(it)) } }
        val kept = runBlocking {
            val entry = SourceEntry.M3u(app.address("/list.m3u")).resolve()
            source = graph.sources.await().add("Liste", entry.addresses.single(), entry.secrets).also { graph.importer.await().import(it) }
            guides.map { path ->
                graph.guides.await().add(relay.url(path)).also {
                    if (!isLinked) return@also
                    graph.guides.await().link(source, it, GuideOrigin.MANUAL)
                    graph.guideImporter.await().import(it)
                }
            }
        }
        show()
        awaitCursor("Fictive 1")
        if (announced != null) {
            awaitThat { runBlocking { graph.guides.await().guidesOf(source) }.isNotEmpty() }
            runBlocking { graph.guides.await().all().forEach { graph.guides.await().delete(it.id) } }
        }
        awaitThat { runBlocking { graph.guideImporter.await().downloadingNow.value } == null && relay.openNow() == 0 }
        press(Remote.OK)
        awaitAsked(STREAM)
        holdTheGuides()
        return kept
    }

    /** A closed connection takes a moment to be seen closed. */
    private fun openNowOnceSeen(): Int {
        val until = System.nanoTime() + SEEN_CLOSED_NS
        while (relay.openNow() > 1 && System.nanoTime() < until) Thread.sleep(5)
        return relay.openNow()
    }

    /** Until [done], the time of the main thread going on: the wait for the guides as the app opens is over after a while, which would never pass otherwise. */
    private fun awaitThat(done: () -> Boolean) = compose.waitUntil(TIMEOUT_MS) {
        shadowOf(Looper.getMainLooper()).idleFor(10, TimeUnit.MILLISECONDS)
        done()
    }

    private fun awaitAsked(vararg what: String) {
        awaitThat { asked.size >= what.size }
        assertEquals(what.toList(), asked)
    }

    private fun programmes(vararg channels: String): String {
        val start = OffsetDateTime.now(ZoneOffset.UTC).plusHours(2).format(XMLTV)
        return channels.joinToString("", "<tv>", "</tv>") { """<channel id="$it"/><programme channel="$it" start="$start"><title>Film</title></programme>""" }
    }

    private fun awaitRefreshed() = awaitThat { runBlocking { graph.sourceManager.refreshing.first() }.isEmpty() }

    /** [change] downloads [guide] alone, and the channel plays again after it. */
    private fun assertAside(guide: String, change: () -> Deferred<SettingEnd>) {
        assertEquals(SettingEnd.DONE, runBlocking { change().await() })
        awaitAsked(STREAM, guide)
        assertEquals("the download alone", listOf(1), openAtGuide)
        release.countDown()
        awaitAsked(STREAM, guide, STREAM)
        awaitRefreshed()
        assertEquals("downloaded once", listOf(STREAM, guide, STREAM), askedInTheEnd())
    }

    @Test
    fun aGuideGivenAnotherAddress() {
        val (guide) = play(ONE)
        assertAside(TWO) { graph.sourceManager.changeGuide(guide, GuideChange.Address(relay.url(TWO)), null) }
    }

    @Test
    fun aGuideLinked() {
        val (guide) = play(ONE, isLinked = false)
        assertAside(ONE) { graph.sourceManager.changeGuide(guide, GuideChange.Link(source), null) }
    }

    /** The guide left may know the channels of the one unlinked. */
    @Test
    fun aGuideUnlinked() {
        val (guide) = play(ONE, TWO)
        assertAside(TWO) { graph.sourceManager.changeGuide(guide, GuideChange.Unlink(source), null) }
    }

    @Test
    fun aGuideDeleted() {
        val (guide) = play(ONE, TWO)
        assertAside(TWO) { graph.sourceManager.changeGuide(guide, GuideChange.Delete, null) }
    }

    @Test
    fun aGuideAdded() {
        play()
        assertAside(ONE) { graph.sourceManager.addGuide(relay.url(ONE), null) }
    }

    @Test
    fun aGuideTheSourceOffers() {
        play(announced = ONE)
        val offered = runBlocking { graph.sourceManager.offered(source) }.single()
        assertAside(ONE) { offered.accept(null, null) }
    }

    /** The first channel is left for [OTHER] while the guide is held, too long for it. */
    private fun chooseTheOther() {
        press(Remote.DOWN)
        awaitCursor("Fictive 2")
        press(Remote.OK)
        awaitThat { OTHER in asked }
        awaitRefreshed()
    }

    /** What is asked for, once nothing more has been for a while. */
    private fun askedInTheEnd(): List<String> {
        val until = System.nanoTime() + SEEN_CLOSED_NS
        awaitThat { System.nanoTime() > until }
        return asked.toList()
    }

    /** A guide without any programme does not wait for the end of what plays, where the account allows it. */
    @Test
    fun aNewGuideGivenUpForAChannelComesWhileThatOnePlays() {
        play()
        runBlocking { graph.sources.await().setMaxConnections(source, 2) }
        runBlocking { graph.sourceManager.addGuide(relay.url(ONE), null).await() }
        awaitAsked(STREAM, ONE)
        chooseTheOther()
        awaitThat { asked.size == 4 }
        assertEquals("given up, then beside the other", listOf(STREAM, ONE), asked.take(2))
        assertEquals(setOf(OTHER, ONE), asked.drop(2).toSet())
        release.countDown()
        awaitThat { runBlocking { graph.guides.await().run { hasProgrammes(all().single().id) } } }
        assertEquals("neither stopped nor asked for again", 4, askedInTheEnd().size)
    }

    /**
     * The guide gave way to the channel of an adult, whose account allows one connection as far as is known, and is put off for long. The channel of a
     * child waits for it rather than play what nobody knows to be above the cap, and it goes on beside nothing.
     */
    @Test
    fun aGuidePutOffForAChannelComesAtOnceForAProfileWithARatingCap() {
        play()
        runBlocking { graph.sourceManager.addGuide(relay.url(ONE), null).await() }
        awaitAsked(STREAM, ONE)
        chooseTheOther()
        assertEquals("put off for what plays", listOf(STREAM, ONE, OTHER), askedInTheEnd())
        app.answer(ONE) {
            openAtGuide += openNowOnceSeen()
            asked += ONE
            release.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)
            val (start, stop) = listOf(-1L, 2L).map { OffsetDateTime.now(ZoneOffset.UTC).plusHours(it).format(XMLTV) }
            MockResponse(body = (1..3).joinToString("", "<tv>", "</tv>") { """<channel id="$it"/><programme channel="$it" start="$start" stop="$stop"><title>Polar</title><rating system="CSA"><value>-16</value></rating></programme>""" })
        }

        runBlocking {
            val pass = graph.createPin(inUse(), Pin.of("1234")!!).await()!!
            assertEquals(true, graph.capRating(inUse(), 12, pass).await())
        }
        awaitThat { graph.profile.value?.ratingCap == 12 }
        awaitCursor("Fictive 1")
        press(Remote.OK)
        await("Vérification du programme en cours")
        release.countDown()

        await("Programme verrouillé")
        assertEquals("no channel since", setOf(ONE), askedInTheEnd().drop(3).toSet())
        assertEquals("the guide alone", 1, openAtGuide.last())
    }

    /** One that has programmes waits for that end, late from then on, as those that were to follow; [change] asks for it at [TWO]. */
    private fun assertLateAfter(vararg guides: String, change: (guide: String) -> Deferred<SettingEnd>) {
        // Each keeps those of the channel the ones before do not know.
        val guide = play(*guides) { path -> programmes(*(1..listOf(ONE, TWO, THREE).indexOf(path) + 1).map(Int::toString).toTypedArray()) }.first()
        assertEquals(SettingEnd.DONE, runBlocking { change(guide).await() })
        awaitAsked(STREAM, TWO)
        chooseTheOther()
        assertEquals(listOf(STREAM, TWO, OTHER), askedInTheEnd())
        assertEquals("the stream alone", 1, relay.openNow())
        assertEquals("late", setOf(true), runBlocking { graph.guides.await().plans().map { it.isDue(Clock.System.now()) } }.toSet())
    }

    @Test
    fun aGuideGivenAnotherAddressThenGivenUpWaitsForTheEndOfTheChannel() =
        assertLateAfter(ONE) { graph.sourceManager.changeGuide(it, GuideChange.Address(relay.url(TWO)), null) }

    @Test
    fun aGuideThatTakesOverThenGivenUpWaitsForTheEndOfTheChannel() =
        assertLateAfter(ONE, TWO) { graph.sourceManager.changeGuide(it, GuideChange.Unlink(source), null) }

    /** The second is left with the first: the channel chosen is not stopped for it. */
    @Test
    fun theGuidesThatTakeOverAreGivenUpTogether() =
        assertLateAfter(ONE, TWO, THREE) { graph.sourceManager.changeGuide(it, GuideChange.Delete, null) }

    /** The first one is slow to be put in place: the channel does not start again before the second. */
    @Test
    fun theGuidesThatTakeOverStopTheChannelOnce() {
        val guide = play(ONE, TWO, THREE).first()
        val reads = AtomicInteger()
        app.beforeQuery = { sql -> if (MATCHES_OF_AN_IMPORT in sql && THREE !in asked && reads.incrementAndGet() > 1) Thread.sleep(SLOW_MS) }
        assertEquals(SettingEnd.DONE, runBlocking { graph.sourceManager.changeGuide(guide, GuideChange.Delete, null).await() })
        awaitAsked(STREAM, TWO)
        release.countDown()
        awaitAsked(STREAM, TWO, THREE, STREAM)
        awaitRefreshed()
        assertEquals(listOf(STREAM, TWO, THREE, STREAM), askedInTheEnd())
        assertEquals("each download alone", listOf(1, 1), openAtGuide)
    }

    /** What is written of it is far longer than its download, on a box. */
    @Test
    fun theChannelPlaysAgainBeforeTheGuideIsWritten() {
        val guide = play(ONE).first()
        val writes = CountDownLatch(1)
        // Read as its first programme comes.
        app.beforeQuery = { sql -> if (MATCHES_OF_AN_IMPORT in sql && TWO in asked) writes.await(TIMEOUT_MS, TimeUnit.MILLISECONDS) }
        try {
            runBlocking { graph.sourceManager.changeGuide(guide, GuideChange.Address(relay.url(TWO)), null).await() }
            release.countDown()
            awaitAsked(STREAM, TWO, STREAM)
            assertEquals("not in place yet", false, runBlocking { graph.sourceManager.refreshing.first() }.isEmpty())
        } finally {
            app.beforeQuery = {}
            writes.countDown()
        }
        awaitRefreshed()
        assertEquals(listOf(STREAM, TWO, STREAM), askedInTheEnd())
    }

    @Test
    fun theChannelPlaysAgainWhileTheLastGuideIsPutInPlace() {
        val guide = play(ONE, TWO, THREE).first()
        val inPlace = CountDownLatch(1)
        val reads = AtomicInteger()
        // Read as its programmes begin to come, then once they all have.
        app.beforeQuery = { sql -> if (MATCHES_OF_AN_IMPORT in sql && THREE in asked && reads.incrementAndGet() > 1) inPlace.await(TIMEOUT_MS, TimeUnit.MILLISECONDS) }
        try {
            runBlocking { graph.sourceManager.changeGuide(guide, GuideChange.Delete, null).await() }
            release.countDown()
            awaitAsked(STREAM, TWO, THREE, STREAM)
            assertEquals("not in place yet", false, runBlocking { graph.sourceManager.refreshing.first() }.isEmpty())
        } finally {
            app.beforeQuery = {}
            inPlace.countDown()
        }
        awaitRefreshed()
        assertEquals(listOf(STREAM, TWO, THREE, STREAM), askedInTheEnd())
    }

    /** The account says it allows a single connection, or says nothing: the guide leaves it to the channel, and comes after it. */
    @Test
    fun aNewGuideNothingButItsTaskAsksForLeavesASingleConnectionToTheChannel() {
        play()
        release.countDown()
        val guide = runBlocking { graph.guides.await().run { add(relay.url(ONE)).also { link(source, it, GuideOrigin.MANUAL) } } }
        assertEquals(RefreshEnd.DONE, runBlocking { graph.refresh(Refreshed.GUIDE, guide) })
        awaitAsked(STREAM)

        close()
        awaitThat { ONE in asked }
        assertEquals("the guide alone", listOf(1), openAtGuide)
    }

    /** As that of a source just added: the channel goes on, and does not wait. */
    @Test
    fun aNewGuideNothingButItsTaskAsksForComesBesideTheChannel() {
        play()
        runBlocking { graph.sources.await().setMaxConnections(source, 2) }
        runBlocking { graph.guides.await().run { link(source, add(relay.url(ONE)), GuideOrigin.MANUAL) } }
        awaitAsked(STREAM, ONE)
        assertEquals("the channel beside it", listOf(2), openAtGuide)
        release.countDown()
        assertEquals(listOf(STREAM, ONE), askedInTheEnd())
    }

    private companion object {
        const val STREAM = "stream"
        const val OTHER = "other stream"
        const val EMPTY = "<tv><channel id=\"1\"/></tv>"
        val XMLTV: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmss Z")
        const val ONE = "/one.xml"
        const val TWO = "/two.xml"
        const val MATCHES_OF_AN_IMPORT = "CASE epg_source.id WHEN"
        const val THREE = "/three.xml"
        const val SLOW_MS = 2_000L
        const val SEEN_CLOSED_NS = 1_000_000_000L
    }
}
