package io.github.zimbrel.qorvel.mobile

import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the PIN shows, and what is left of it once the app or the profile is, through the screens of the app. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w360dp-h740dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class ViewersTogetherTest : OpenedAppTest() {
    private val viewers get() = graph.data.viewers
    private lateinit var sourceId: String

    override suspend fun SourceRegistry.addList(): String {
        val lines = listOf("News" to "Alpha", "News" to "Mike", "Adult XXX" to "Zulu XXX").withIndex()
        server.enqueue(MockResponse.Builder().body(lines.joinToString("\n", "#EXTM3U\n") { (at, it) -> "#EXTINF:-1 group-title=\"${it.first}\",${it.second}\nhttp://stream.invalid/$at" }).build())
        server.start()
        return add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString())).also { sourceId = it }
    }

    private fun <T> ended(what: String, change: Deferred<T>): T {
        waitFor(what) { change.isCompleted }
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        return change.getCompleted()
    }

    private fun shows(name: String) = words().any { name in it }

    /** The PIN is given, and the adult channel plays. */
    private fun watchTheAdultOne(): Channel {
        watch()
        waitFor("the list") { shows("Mike") }
        assertFalse(shows("Zulu"))
        assertTrue(system.isInRecents)
        viewers.showAdults(checkNotNull(ended("the PIN", viewers.createPin(PIN))))
        var adult: Channel? = null
        waitFor("the adult channel is known") {
            adult = graph.live.names.entries.firstOrNull { "Zulu" in it.value }?.key
            adult != null
        }
        graph.watch(checkNotNull(adult), listOf(checkNotNull(adult)))
        waitFor("it plays") { graph.live.last == adult && engine.state.value == PlaybackState.Playing }
        return checkNotNull(adult)
    }

    @Test
    fun leavingTheAppLocksThemAndNothingOfTheOneThatPlayedIsLeft() {
        val adult = watchTheAdultOne()
        controller.pause().stop()
        assertNull(viewers.current.value?.adults)
        assertNull(graph.live.last)
        assertEquals("", graph.live.nameOf(adult))
        assertFalse("the recent apps show nothing of it", system.isInRecents)
        val engines = application.engines.size
        controller.restart().resume()
        waitFor("another channel plays") { application.engines.size > engines && engine.state.value == PlaybackState.Playing }
        waitFor("the list") { shows("Mike") }
        moment()
        assertFalse("${words()}", shows("Zulu"))
        assertTrue(graph.live.last != adult)
        listOf("Guide", "Search", "TV").forEach {
            goTo(it)
            moment()
            assertFalse("in $it: ${words()}", shows("Zulu"))
        }
    }

    /** What the PIN showed is kept nowhere: whoever opens the app again is not to find it. */
    @Test
    fun anAdultChannelIsNeverTheOneToComeBackTo() {
        val adult = watchTheAdultOne()
        val mike = graph.live.names.entries.first { "Mike" in it.value }.key
        graph.watch(mike, listOf(mike, adult))
        waitFor("it plays") { graph.live.last == mike && engine.state.value == PlaybackState.Playing }
        keepsAsWatched(mike)
        graph.watch(adult, listOf(mike, adult))
        waitFor("it plays") { graph.live.last == adult && engine.state.value == PlaybackState.Playing }
        watchesForAWhile()
        val engines = application.engines.size
        openOnceKilled()
        waitFor("a channel plays") { application.engines.size > engines && engine.state.value == PlaybackState.Playing }
        assertEquals("the ordinary one", mike, graph.live.last)
        val kept = runBlocking { graph.data.lastWatched() }
        // The first one may have played for long enough too, on a slow machine.
        assertEquals("the ordinary one", mike, kept.first())
        assertFalse("the adult one is not kept", adult in kept)
    }

    /** The system kills the process before the last channel could be written: an older one plays then, never the adult one watched before it. */
    @Test
    fun anAdultChannelIsNotComeBackToWhereTheLastOneWasNotWrittenYet() {
        val adult = watchTheAdultOne()
        val (alpha, mike) = listOf("Alpha", "Mike").map { name -> graph.live.names.entries.first { name in it.value }.key }
        watchesForAWhile()
        graph.watch(mike, listOf(mike, adult))
        waitFor("it plays, known to be an ordinary one") { graph.live.last == mike && engine.state.value == PlaybackState.Playing && graph.mayStayOver.value == mike }
        val profile = checkNotNull(viewers.current.value).profile.id
        whileNothingIsWritten {
            // Holds the one thread of the storage: what is written of the next one waits behind it, and goes with the process.
            graph.data.watched(profile, alpha, 5.seconds)
            watchesForAWhile()
            killed()
        }
        val engines = application.engines.size
        open()
        waitFor("a channel plays") { application.engines.size > engines && engine.state.value == PlaybackState.Playing }
        assertEquals("an older one", alpha, graph.live.last)
        val kept = runBlocking { graph.data.lastWatched() }
        assertFalse("the last one was not written", mike in kept)
        assertFalse("the adult one is not kept", adult in kept)
        assertFalse("${words()}", shows("Zulu"))
    }

    /** Runs [during] while another write holds the database: it can be read all the same. */
    private fun whileNothingIsWritten(during: () -> Unit) {
        val database = runBlocking { graph.data.database.await() }
        val isHeld = CountDownLatch(1)
        val isOver = CountDownLatch(1)
        val holder = thread { database.transaction { isHeld.countDown(); isOver.await() } }
        try {
            assertTrue("the database is held", isHeld.await(10, TimeUnit.SECONDS))
            during()
        } finally {
            isOver.countDown()
            holder.join()
        }
    }

    /** What plays while the adult channels show is an ordinary one: it goes on in the small window, and they are locked all the same. */
    @Test
    fun anOrdinaryChannelGoesOnInTheSmallWindowAndTheOthersAreLocked() {
        val adult = watchTheAdultOne()
        val mike = graph.live.names.entries.first { "Mike" in it.value }.key
        graph.watch(mike, listOf(mike, adult))
        waitFor("it plays, and may stay over the other apps") { graph.live.last == mike && opensByItself }
        val its = engine
        val engines = application.engines.size
        val preparations = its.preparations
        goSmall()
        assertNull("they are locked", viewers.current.value?.adults)
        fun goesOn(at: String) = assertTrue("the same engine $at: finishing ${activity.isFinishing}, ${application.engines.size} for $engines", engine === its && application.engines.size == engines && graph.live.session != null)
        moment()
        goesOn("once it is small")
        assertEquals("the stream was not opened again", preparations, its.preparations)
        assertEquals("the same channel plays", mike to PlaybackState.Playing, graph.live.last to its.state.value)
        assertFalse("Zulu" in graph.live.names.values.joinToString())
        comeBack()
        waitFor("the list, without them") { shows("Mike") }
        assertFalse("${words()}", shows("Zulu"))
        goesOn("once it is back")
        assertEquals("the same channel plays", mike to PlaybackState.Playing, graph.live.last to its.state.value)
    }

    @Test
    fun anOrdinaryChannelPausedBesideThemIsFoundPaused() {
        val adult = watchTheAdultOne()
        val mike = graph.live.names.entries.first { "Mike" in it.value }.key
        graph.watch(mike, listOf(mike, adult))
        waitFor("it plays, known not to be one of them") { graph.live.last == mike && graph.mayStayOver.value == mike && engine.state.value == PlaybackState.Playing }
        graph.live.session!!.togglePause()
        controller.pause().stop()
        assertNull(viewers.current.value?.adults)
        controller.restart().resume()
        waitFor("it is said") { "Paused" in words() }
        moment()
        assertEquals("no sound comes by itself", mike to 0, graph.live.last to engine.preparations)
        assertFalse("${words()}", shows("Zulu"))
    }

    /** Pinned to the screen, the app stays there: whoever comes by is not to find them. */
    @Test
    fun leftOnTheScreenItLocksThemAndNothingPlays() {
        val adult = watchTheAdultOne()
        system.isPinned = true
        graph.leave()
        assertNull(viewers.current.value?.adults)
        waitFor("the list") { shows("Mike") }
        waitFor("another channel waits") { graph.live.session?.state?.value?.paused == true }
        moment()
        assertTrue(graph.live.last != adult)
        assertEquals("nothing was opened", 0, engine.preparations)
        assertFalse("${words()}", shows("Zulu"))
    }

    @Test
    fun theNextProfileDoesNotGoRoundTheGroupOfTheOneBefore() {
        watch()
        graph.zaps.launchedInGuide(ListGrouping.THEME, "group")
        assertTrue(ended("another profile", viewers.source.create("Kim", null, null)).isMade)
        val before = checkNotNull(viewers.current.value).profile.id
        val other = runBlocking { viewers.all.first() }.first { it.id != before }.id
        assertTrue(ended("it is used", viewers.use(other)))
        waitFor("the group is forgotten") { graph.zaps.guideGrouping == null }
    }

    /** The small window stays over the other apps: it is not for what the PIN shows. */
    @Test
    fun theSmallWindowDoesNotOpenOnAnAdultChannel() {
        watchTheAdultOne()
        moment()
        assertFalse(opensByItself)
        controller.userLeaving().pause().stop()
        assertNull("nothing plays", graph.live.session)
        assertNull(graph.live.last)
        controller.restart().resume()
        waitFor("offered again on an ordinary channel") { opensByItself }
        assertFalse("${words()}", shows("Zulu"))
    }

    /** Were it to open all the same, on what was said a moment before: the stream stops, and the window closes. */
    @Test
    fun aSmallWindowOpenedOnAnAdultChannelCloses() {
        watchTheAdultOne()
        goSmall()
        assertNull(graph.live.session)
        assertNull(viewers.current.value?.adults)
        assertTrue(activity.isFinishing)
    }

    @Test
    fun hidingThemStopsTheOneThatPlaysAtOnce() {
        val adult = watchTheAdultOne()
        val before = engine
        viewers.hideAdults()
        waitFor("its engine is released") { runCatching { before.stop() }.isFailure }
        waitFor("another channel plays") { graph.live.last != null && engine !== before && engine.state.value == PlaybackState.Playing }
        assertTrue(graph.live.last != adult)
        assertFalse("${words()}", shows("Zulu"))
    }

    @Test
    fun aRatingCapIsHeldToFromTheChannelThatPlays() {
        watch()
        ended("the PIN", viewers.createPin(PIN))
        val viewer = checkNotNull(viewers.current.value).profile
        val before = engine
        assertTrue(ended("the cap", viewers.source.cap(viewer.id, 12, null)))
        // No guide says more: an ordinary channel plays on under a cap, once that is known.
        waitFor("it plays again, anew") { engine !== before && engine.state.value == PlaybackState.Playing }
        assertEquals(LivePlayback.Playing, graph.live.session?.playback?.value)
    }

    /** As the merge of what another device says leaves the database. */
    private fun capElsewhere(years: Long?) = runBlocking { graph.data.database.await() }.profileQueries.setRatingCap(years, System.currentTimeMillis(), checkNotNull(viewers.current.value).profile.id)

    @Test
    fun aRatingCapSetElsewhereIsHeldToFromTheChannelThatPlays() {
        watch()
        ended("the PIN", viewers.createPin(PIN))
        for (cap in listOf(12L, null)) {
            val before = engine
            capElsewhere(cap)
            waitFor("it plays again, anew, under $cap") { engine !== before && engine.state.value == PlaybackState.Playing }
        }
    }

    /** Nothing tells the age of an adult channel: it is above any cap, though its PIN showed it. */
    @Test
    fun anAdultChannelStopsUnderACapSetElsewhere() {
        val adult = watchTheAdultOne()
        val before = engine
        capElsewhere(16)
        waitFor("its engine is released") { runCatching { before.stop() }.isFailure }
        moment()
        assertFalse("it does not play on", graph.live.last == adult && graph.live.session?.playback?.value == LivePlayback.Playing)
    }

    /** Nobody answers there, and its picture is gone. */
    @Test
    fun theSmallWindowClosesUnderACapSetElsewhere() {
        watch()
        ended("the PIN", viewers.createPin(PIN))
        waitFor("it may stay over the other apps") { opensByItself }
        goSmall()
        assertFalse(activity.isFinishing)
        capElsewhere(12)
        waitFor("it closes") { activity.isFinishing }
        assertNull(graph.live.session)
    }

    /** The two may come as one: whoever leaves for the small window hides the adult channels as the cap comes. */
    @Test
    fun theSmallWindowClosesUnderACapThatComesAsTheAdultChannelsAreHidden() {
        val adult = watchTheAdultOne()
        val mike = graph.live.names.entries.first { "Mike" in it.value }.key
        graph.watch(mike, listOf(mike, adult))
        waitFor("it plays, and may stay over the other apps") { graph.live.last == mike && opensByItself }
        capElsewhere(12)
        // Nothing on this thread is told of it yet.
        val until = System.nanoTime() + 10_000_000_000
        while (viewers.current.value?.profile?.ratingCap == null && System.nanoTime() < until) Thread.sleep(5)
        goSmall()
        waitFor("it closes") { activity.isFinishing }
        assertNull(graph.live.session)
    }

    /** What its PIN showed is not for a child, while an ordinary channel would play on. */
    @Test
    fun anAdultChannelStopsOnceTheProfileIsMadeAChildsElsewhere() {
        val adult = watchTheAdultOne()
        val before = engine
        makeItAChildElsewhere()
        waitFor("its engine is released") { runCatching { before.stop() }.isFailure }
        moment()
        assertNull(viewers.current.value?.adults)
        assertTrue(graph.live.last != adult)
        assertFalse("${words()}", shows("Zulu"))
    }

    private companion object {
        val PIN = checkNotNull(Pin.of("1379"))
    }
}
