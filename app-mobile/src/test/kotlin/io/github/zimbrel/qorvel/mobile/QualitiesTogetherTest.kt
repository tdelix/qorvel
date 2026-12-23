package io.github.zimbrel.qorvel.mobile

import org.junit.Assert.assertFalse
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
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
            #EXTINF:-1 tvg-id="kilo.invalid" group-title="News",Kilo SD
            http://stream.invalid/2
        """.trimIndent() + "\n"
        server.enqueue(MockResponse.Builder().body(list).build())
        server.start()
        return add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString())).also { sourceId = it }
    }

    /** Its guide gives the second quality alone a programme of now, meant to be seen from 16 on. */
    private fun importGuide() = runBlocking {
        fun at(minutes: Long) = DateTimeFormatter.ofPattern("yyyyMMddHHmmss +0000").withZone(ZoneOffset.UTC).format(Instant.now().plusSeconds(minutes * 60))
        val guide = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tv>
              <channel id="kilo.invalid"><display-name>Station</display-name></channel>
              <programme start="${at(-60)}" stop="${at(120)}" channel="kilo.invalid"><title>Evening Crime</title><rating system="CSA"><value>-16</value></rating></programme>
            </tv>
        """.trimIndent()
        server.enqueue(MockResponse.Builder().body(guide).build())
        val id = graph.data.guides.await().add(server.url("/g.xml").toString())
        graph.data.guides.await().link(sourceId, id, GuideOrigin.MANUAL)
        graph.data.guideImporter.await().import(id)
    }

    /** The cap was set the time before: the app is opened on it. */
    @Test
    fun aProgrammeAboveTheCapDoesNotPlayAsTheAppOpens() {
        importGuide()
        runBlocking {
            val viewers = graph.data.viewers
            checkNotNull(viewers.createPin(checkNotNull(Pin.of("1379"))).await())
            assertTrue(viewers.source.cap(checkNotNull(viewers.current.value).profile.id, 12, null).await())
        }
        open()
        waitFor("it is blocked, or plays") { graph.live.session?.playback?.value.let { it is LivePlayback.Blocked || it == LivePlayback.Playing } }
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
        controller.start().resume()
        waitFor("it is asked for again once the app was left") { "Enter the PIN" in words() }
        askThePin()
        controller.pause().stop()
        controller.start().resume()
        var n = 0
        println("DBG back")
        waitFor("no PIN is left to be typed") {
            if (n++ % 100 == 0) println("DBG " + n + " left " + graph.departures.value + " " + compose.onAllNodes(hasText("PIN")).fetchSemanticsNodes().map { it.root.toString() + it.config + it.boundsInRoot })
            !isAsked("PIN")
        }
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
