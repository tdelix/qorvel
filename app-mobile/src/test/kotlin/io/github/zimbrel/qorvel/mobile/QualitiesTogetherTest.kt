package io.github.zimbrel.qorvel.mobile

import android.view.SurfaceView
import android.view.View
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.live.LiveReplay
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.VideoSize
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.time.Duration.Companion.minutes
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

/**
 * A line of two qualities, the first of which has no guide of its own, on the page of the channels alone: neither the guide nor the search is
 * opened. Fictive values only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w360dp-h740dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class QualitiesTogetherTest : OpenedAppTest() {
    private lateinit var sourceId: String

    override suspend fun SourceRegistry.addList(): String {
        val list = """
            #EXTM3U
            #EXTINF:-1 group-title="News",Kilo HD
            http://stream.invalid/1
            #EXTINF:-1 tvg-id="kilo.invalid" catchup="default" catchup-days="3" catchup-source="http://stream.invalid/replay/{utc}.ts" group-title="News",Kilo SD
            http://stream.invalid/2
        """.trimIndent() + "\n"
        server.enqueue(MockResponse.Builder().body(list).build())
        server.start()
        return add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString())).also { sourceId = it }
    }

    /** When the programme before the one of now began. */
    private val past = Instant.now().minusSeconds(180 * 60).truncatedTo(ChronoUnit.SECONDS)

    /** Its guide gives the second quality alone a programme of now and one before it, meant to be seen from 16 on. */
    private fun importGuide() = runBlocking {
        fun at(minutes: Long) = DateTimeFormatter.ofPattern("yyyyMMddHHmmss +0000").withZone(ZoneOffset.UTC).format(Instant.now().plusSeconds(minutes * 60))
        val guide = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tv>
              <channel id="kilo.invalid"><display-name>Station</display-name></channel>
              <programme start="${DateTimeFormatter.ofPattern("yyyyMMddHHmmss +0000").withZone(ZoneOffset.UTC).format(past)}" stop="${at(-60)}" channel="kilo.invalid"><title>Night Crime</title><rating system="CSA"><value>-16</value></rating></programme>
              <programme start="${at(-60)}" stop="${at(120)}" channel="kilo.invalid"><title>Evening Crime</title><rating system="CSA"><value>-16</value></rating></programme>
            </tv>
        """.trimIndent()
        server.enqueue(MockResponse.Builder().body(guide).build())
        val id = graph.data.guides.await().add(server.url("/g.xml").toString())
        graph.data.guides.await().link(sourceId, id, GuideOrigin.MANUAL)
        graph.data.guideImporter.await().import(id)
    }

    /** The first quality breaks off: the other one goes on in its place, by one connection after the other, and is told by its mark. */
    @Test
    fun theOtherQualityTakesOverOnceTheFirstOneBreaksOff() {
        open()
        waitFor("it plays") { application.engines.lastOrNull()?.state?.value == PlaybackState.Playing }
        val session = graph.live.session!!
        val line = session.state.value.channel
        assertEquals("http://stream.invalid/1", engine.item?.url)
        waitFor("its line is known") { runBlocking { graph.data.qualitiesOf(line).first { it.size == 2 } }.isNotEmpty() }
        // The session follows the line by itself, and may know of the other one a little later: until then the same one is tried again.
        var breaks = 0
        waitFor("the other one plays") {
            val plays = engine.item?.url.takeIf { engine.state.value == PlaybackState.Playing }
            if (plays == "http://stream.invalid/1") {
                breaks++
                engine.fail(PlaybackError.NETWORK)
            }
            plays == "http://stream.invalid/2"
        }
        waitFor("it is told") { "Switched to SD" in words() }
        assertEquals(1 to breaks + 1, application.engines.size to engine.preparations)
        assertEquals("the line is the one asked for", line, graph.live.session!!.state.value.channel)
        waitFor("it may stay over the other apps still") { graph.mayStayOver.value == line }
    }

    /** The cap was set the time before: the app is opened on it. */
    @Test
    fun aProgrammeAboveTheCapDoesNotPlayAsTheAppOpens() {
        openBlocked()
        moment()
        val said = graph.live.session?.playback?.value
        assertTrue("$said", said is LivePlayback.Blocked)
        assertEquals("the rating of its guide", 16, (said as LivePlayback.Blocked).age)
        assertTrue("nothing was opened", application.engines.none { it.preparations > 0 || it.state.value == PlaybackState.Playing })

        assertTrue("${words()}", listOf("Programme locked", "Meant for ages 16 and over").all { it in words() })
        askThePin()
        typePin("2468")
        waitFor("a wrong one opens nothing") { isAsked("That is not the PIN.") }
        assertTrue(graph.live.session?.playback?.value is LivePlayback.Blocked)
        typePin("1379")
        waitFor("it plays") { application.engines.lastOrNull()?.state?.value == PlaybackState.Playing }
        assertFalse(isAsked("PIN"))
        controller.pause().stop()
        controller.restart().resume()
        waitFor("it is asked for again once the app was left") { "Enter the PIN" in words() }
        askThePin()
        controller.pause().stop()
        controller.restart().resume()
        waitFor("no PIN is left to be typed") { !isAsked("PIN") }
    }

    /** The profile watches nothing from above 12 on without its PIN. */
    private fun cap() {
        runBlocking {
            val viewers = graph.data.viewers
            checkNotNull(viewers.createPin(checkNotNull(Pin.of("1379"))).await())
            assertTrue(viewers.source.cap(checkNotNull(viewers.current.value).profile.id, 12, null).await())
        }
    }

    /** Opens the app on a programme meant to be seen from 16 on, the cap being 12 and the PIN 1379. */
    private fun openBlocked() {
        importGuide()
        cap()
        open()
        waitFor("it is blocked, or plays") { graph.live.session?.playback?.value.let { it is LivePlayback.Blocked || it == LivePlayback.Playing } }
    }

    private fun openByThePin() {
        openBlocked()
        askThePin()
        typePin("1379")
        waitFor("it plays") { application.engines.lastOrNull()?.state?.value == PlaybackState.Playing }
        engine.offerVideoSize(VideoSize(768, 576))
        compose.waitForIdle()
    }

    /** The small window stays over the other apps, and comes back to the whole screen without a question. */
    @Test
    fun whatThePinOpenedStopsOnceTheAppIsLeftForTheSmallWindow() {
        openByThePin()
        moment()
        assertFalse("it is not offered", opensByItself)
        goSmall()
        assertNull("nothing plays", graph.live.session)
        assertTrue("the window closes", activity.isFinishing)
    }

    @Test
    fun aReplayThePinOpenedIsBlockedAgainOnceTheAppWasLeft() {
        openBlocked()
        val channel = runBlocking { Channel(sourceId, graph.data.channels.await().names(sourceId).single { it.name == "Kilo SD" }.key) }
        val began = kotlin.time.Instant.fromEpochSeconds(past.epochSecond)
        graph.watch(channel, LiveReplay(ReplaySlot(began, began + 110.minutes), "Night Crime"), listOf(channel))
        fun isBlocked() = graph.live.session?.let { it.state.value.replay != null && (it.playback.value as? LivePlayback.Blocked)?.age == 16 } == true
        waitFor("it is blocked") { isBlocked() }
        askThePin()
        typePin("1379")
        waitFor("the replay plays") { engine.state.value == PlaybackState.Playing && "/replay/" in engine.item?.url.orEmpty() }
        controller.pause().stop()
        controller.restart().resume()
        waitFor("it is blocked again") { isBlocked() }
        moment()
        assertEquals("nothing was opened", 0, engine.preparations)
        assertTrue("${words()}", "Enter the PIN" in words())
    }

    /** Pinned to the screen, the app stays there. */
    @Test
    fun whatThePinOpenedIsBlockedAgainOnceTheAppIsLeftOnTheScreen() {
        openByThePin()
        system.isPinned = true
        graph.leave()
        waitFor("it is asked for again") { "Enter the PIN" in words() }
        moment()
        assertTrue(graph.live.session?.playback?.value is LivePlayback.Blocked)
        assertEquals("nothing was opened", 0, engine.preparations)
    }

    @Test
    fun whatThePinOpenedIsNotKeptAsWatched() {
        openByThePin()
        watchesForAWhile()
        val kept = runBlocking { graph.data.database.await().historyQueries.selectLatest(checkNotNull(graph.data.viewers.current.value).profile.id, 50).executeAsList() }
        assertEquals(emptyList<Any>(), kept)
    }

    @Test
    fun anOrdinaryProgrammeGoesOnInTheSmallWindowUnderACap() {
        cap()
        watch()
        waitFor("it is offered") { opensByItself }
        val its = engine
        goSmall()
        moment()
        assertEquals(PlaybackState.Playing, its.state.value)
        assertFalse(activity.isFinishing)

        // The screen goes dark, then comes back.
        controller.stop()
        controller.restart()
        waitFor("it plays again") { engine !== its && engine.state.value == PlaybackState.Playing }
        assertFalse(activity.isFinishing)
    }

    /** The surface keeps the last picture drawn on it: gone with the programme, it comes back new. */
    @Test
    fun noPictureIsLeftUnderAProgrammeThatIsBlocked() {
        openBlocked()
        fun isPictureShown() = views().filterIsInstance<SurfaceView>().single().visibility == View.VISIBLE
        waitFor("the surface goes") { !isPictureShown() }
        askThePin()
        typePin("1379")
        waitFor("it comes back") { isPictureShown() }
    }

    @Test
    fun theRecentAppsShowNothingOfWhatThePinOpened() {
        openBlocked()
        moment()
        assertTrue("there is nothing to hide yet", system.isInRecents)
        askThePin()
        typePin("1379")
        waitFor("it is hidden") { !system.isInRecents }
        controller.pause().stop()
        assertFalse("as long as the app is behind", system.isInRecents)
        controller.restart().resume()
        waitFor("nothing is to be hidden any more") { system.isInRecents }
    }

    @Test
    @Config(sdk = [32])
    fun beforeAndroid13TheWindowIsSecureForThatTimeAlone() {
        fun isSecure() = activity.window.attributes.flags and FLAG_SECURE != 0
        openBlocked()
        moment()
        assertFalse(isSecure())
        askThePin()
        typePin("1379")
        waitFor("it is hidden") { isSecure() }
        controller.pause().stop()
        assertTrue(isSecure())
        controller.restart().resume()
        waitFor("nothing is to be hidden any more") { !isSecure() }
    }

    private fun askThePin() {
        compose.onNode(hasText("Enter the PIN") and hasClickAction()).performClick()
        waitFor("the PIN is asked for") { isAsked("PIN") }
    }

    @Test
    fun theListAndTheBannerTellWhatIsOn() {
        importGuide()
        watch()
        waitFor("the line and the banner tell it") { words().count { "Evening Crime" in it } >= 2 }
    }
}
