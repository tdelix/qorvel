package io.github.zimbrel.qorvel.mobile

import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import kotlinx.coroutines.Deferred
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
        repeat(3) { touch("Next channel"); moment() }
        assertTrue("never the adult one", graph.live.last != adult)
        assertFalse("Zulu" in graph.live.names.values.joinToString())
        goesOn("after the next channels")
        comeBack()
        waitFor("the list, without them") { shows("Mike") }
        assertFalse("${words()}", shows("Zulu"))
        goesOn("once it is back")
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

    private companion object {
        val PIN = checkNotNull(Pin.of("1379"))
    }
}
