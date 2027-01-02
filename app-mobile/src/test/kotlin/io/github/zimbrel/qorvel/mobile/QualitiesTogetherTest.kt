package io.github.zimbrel.qorvel.mobile

import android.view.SurfaceView
import android.view.View
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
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
              <programme start="${at(-60)}" stop="${at(120)}" channel="kilo.invalid"><title>Evening Crime</title><desc>A fictive story.</desc><rating system="CSA"><value>-16</value></rating></programme>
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
        waitFor("its line is known") { runBlocking { graph.data.qualitiesOf(line).first { it?.size == 2 } } != null }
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

    /** Back closes it, and the channel plays on. */
    @Test
    fun theSheetOfALockedProgrammeIsThereOnceThePinOpenedItOnly() {
        openBlocked()
        val details = SemanticsMatcher("it leads to the sheet") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Programme details" }
        fun offered() = compose.onAllNodes(details).fetchSemanticsNodes().size
        waitFor("its title") { words().any { "Evening Crime" in it } }
        moment()
        assertEquals("nothing more is said of it", 0, offered())
        askThePin()
        typePin("1379")
        waitFor("it plays, and has a sheet") { application.engines.lastOrNull()?.state?.value == PlaybackState.Playing && offered() == 1 }
        compose.onNode(details).performClick()
        waitFor("its sheet") { passes(); words().any { "A fictive story." in it } }
        val streams = engine.preparations
        activity.onBackPressedDispatcher.onBackPressed()
        waitFor("it is closed") { passes(); words().none { "A fictive story." in it } }
        assertFalse(activity.isFinishing)
        assertEquals(streams to PlaybackState.Playing, engine.preparations to engine.state.value)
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

    private fun press(text: String, isLast: Boolean = false) {
        val asked = (hasText(text) or hasContentDescription(text)) and hasClickAction()
        waitFor(text) { compose.onAllNodes(asked).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(asked).run { if (isLast) onLast() else onFirst() }.performClick()
        compose.waitForIdle()
    }

    /** The viewer goes from one to the other, each by its mark, one connection after the other. */
    @Test
    fun anotherQualityIsChosenWhileItPlays() {
        open()
        waitFor("it plays") { application.engines.lastOrNull()?.state?.value == PlaybackState.Playing }
        fun isSaid(quality: String) = compose.onAllNodes(hasContentDescription("Choose quality") and hasStateDescription("Quality: $quality")).fetchSemanticsNodes().isNotEmpty()
        waitFor("the one that plays is said") { isSaid("HD") }
        press("Choose quality")
        waitFor("they are listed") { isAsked("HD") && isAsked("SD") }
        press("SD")
        waitFor("the other one plays") { engine.item?.url == "http://stream.invalid/2" && engine.state.value == PlaybackState.Playing }
        waitFor("the menu is gone") { !isAsked("Qualities") }
        waitFor("it is the one said now") { isSaid("SD") }
        moment()
        assertFalse("nothing is told: it was asked for", words().any { "Switched to" in it })
        assertEquals(1 to 2, application.engines.size to engine.preparations)
        press("Choose quality")
        press("HD")
        waitFor("the first one is back") { engine.item?.url == "http://stream.invalid/1" }
    }

    /** What plays goes on: only the list changes. */
    @Test
    fun aQualityIsSeparatedThenPutBack() {
        open()
        waitFor("it plays") { application.engines.lastOrNull()?.state?.value == PlaybackState.Playing }
        waitFor("they make one line") { lines().size == 1 }
        waitFor("it tells that it stands for both") { "2 qualities" in words() }
        press(lines().single())
        press("Separate a quality…")
        press("SD")
        waitFor("each has its line") { lines().size == 2 }
        waitFor("neither stands for several") { "2 qualities" !in words() }
        waitFor("nothing is left to choose") { compose.onAllNodes(hasContentDescription("Choose quality")).fetchSemanticsNodes().isEmpty() }
        press(lines().last(), isLast = true)
        press("Group with its other qualities")
        waitFor("they make one line again") { lines().size == 1 }
        assertEquals("http://stream.invalid/1" to 1, engine.item?.url to engine.preparations)
    }

    private fun lines() = words().filter { "Actions for" in it && "Kilo" in it }

    /** The one put apart plays: a touch on the line it was chosen for plays that line, by one connection after the other. */
    @Test
    fun aTouchOnTheLineOfAQualityPutApartPlaysItsOwn() {
        open()
        waitFor("it plays") { application.engines.lastOrNull()?.state?.value == PlaybackState.Playing }
        press("Choose quality")
        press("SD")
        waitFor("the other one plays") { engine.item?.url == "http://stream.invalid/2" }
        waitFor("they make one line") { lines().size == 1 }
        press(lines().single())
        press("Separate a quality…")
        press("SD", isLast = true)
        waitFor("each has its line") { lines().size == 2 }
        val line = graph.live.session!!.state.value.channel
        waitFor("it is known") { runBlocking { graph.data.qualitiesOf(line).first { it != null } }!!.isEmpty() }
        assertEquals("what plays goes on", "http://stream.invalid/2" to 2, engine.item?.url to engine.preparations)
        compose.onAllNodes(hasText("Kilo") and hasClickAction()).onFirst().performClick()
        waitFor("the line plays its own") { engine.item?.url == "http://stream.invalid/1" && engine.state.value == PlaybackState.Playing }
        assertEquals(1 to 3, application.engines.size to engine.preparations)
    }

    /** The list is the child's, and so is the PIN. */
    @Test
    fun aChildGivesItsPinToPutAQualityApart() {
        runBlocking {
            assertTrue(graph.data.viewers.source.create("Tim", checkNotNull(Pin.of("4826")), null).await().isMade)
            assertTrue(graph.data.viewers.use(graph.data.viewers.all.first().single { it.isChild }.id).await())
        }
        open()
        waitFor("they make one line") { lines().size == 1 }
        press(lines().single())
        press("Separate a quality…")
        press("SD")
        waitFor("its PIN is asked for") { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        assertEquals("nothing is changed before it", 1, lines().size)
        typePin("4826")
        waitFor("each has its line") { lines().size == 2 }
    }

    @Test
    fun theQualityChosenIsKeptOnceTheAppIsBack() {
        open()
        waitFor("it plays") { application.engines.lastOrNull()?.state?.value == PlaybackState.Playing }
        press("Choose quality")
        press("SD")
        waitFor("the other one plays") { engine.item?.url == "http://stream.invalid/2" }
        val its = engine
        controller.pause().stop()
        waitFor("nothing plays") { graph.live.session == null }
        controller.restart().resume()
        waitFor("it plays again") { engine !== its && engine.state.value == PlaybackState.Playing }
        assertEquals("http://stream.invalid/2" to 1, engine.item?.url to engine.preparations)
        waitFor("it is the one said") { compose.onAllNodes(hasContentDescription("Choose quality") and hasStateDescription("Quality: SD")).fetchSemanticsNodes().isNotEmpty() }
    }
}
