package io.github.zimbrel.qorvel.desktop

import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PictureOutput
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer

/** Two sources that have a channel in common, linked with the mouse: one takes over as the other refuses. Over simulated engines and a fictive panel. */
class DesktopStandInTest {
    private val provider = MovieProvider()
    private val server = MockWebServer()
    private val engines = CopyOnWriteArrayList<FakePlaybackEngine<PictureOutput>>()
    private val window = WindowOnScene({ FakePlaybackEngine<PictureOutput>().also { engines += it } })
    private val engine get() = engines.last()

    @AfterTest
    fun stop() {
        window.close()
        provider.close()
        server.close()
    }

    @Test
    fun theOtherQualityOfTheLineTakesOverOnceTheFirstOneBreaksOff() {
        server.enqueue(MockResponse.Builder().body("#EXTM3U\n#EXTINF:-1 group-title=\"News\",Kilo HD\nhttp://other.invalid/1\n#EXTINF:-1 group-title=\"News\",Kilo SD\nhttp://other.invalid/2\n").build())
        server.start()
        window.launch()
        runBlocking {
            withTimeout(60_000) { window.session.data.sources.await().add("Voyage", null, SourceSecrets.M3u(server.url("/b.m3u").toString())).also { window.session.data.importer.await().import(it) } }
        }
        window.waitFor("the first one plays") { engines.isNotEmpty() && engine.item?.url == "http://other.invalid/1" && engine.state.value == PlaybackState.Playing }
        val line = window.onUi { window.session.playing.live.session!!.state.value.channel }
        runBlocking { withTimeout(60_000) { window.session.data.qualitiesOf(line).first { it.size == 2 } } }
        // The session follows the line by itself, and may know of the other one a little later: until then the same one is tried again.
        var breaks = 0
        window.waitFor("the other one plays") {
            val plays = engine.item?.url.takeIf { engine.state.value == PlaybackState.Playing }
            if (plays == "http://other.invalid/1") {
                breaks++
                engine.fail(PlaybackError.NETWORK)
            }
            plays == "http://other.invalid/2"
        }
        window.waitFor("it is told") { window.shows("Basculé sur SD") }
        window.capture("quality-switched-1280")
        assertEquals(line, window.onUi { window.session.playing.live.session!!.state.value.channel }, "the line is the one asked for")
        assertEquals(1 to breaks + 1, engines.size to engine.preparations, "one engine, one stream after the other")
    }

    @Test
    fun theOtherSourceTakesOverOnceTheyAreSaidToBeTheSame() {
        window.launch(provider.source)
        window.waitFor("a channel plays") { engines.isNotEmpty() && engine.state.value == PlaybackState.Playing }
        server.enqueue(MockResponse.Builder().body("#EXTM3U\n#EXTINF:-1 group-title=\"News\",Gamma\nhttp://other.invalid/1\n").build())
        server.start()
        runBlocking {
            withTimeout(60_000) { window.session.data.sources.await().add("Voyage", null, SourceSecrets.M3u(server.url("/b.m3u").toString())).also { window.session.data.importer.await().import(it) } }
        }

        window.menu(5)
        window.click("Rangement")
        window.click("Chaînes en double")
        window.waitFor("what there is to confirm") { window.shows("À confirmer") }
        window.capture("same-list-1280")
        window.click("Gamma")
        window.waitFor("it is asked") { window.shows("Est-ce la même chaîne") }
        window.capture("same-ask-1280")
        window.click("Oui, la même chaîne")
        window.waitFor("it is linked") { window.shows("Liées") && !window.shows("À confirmer") }
        assertEquals(1 to 1, engines.size to engine.preparations, "what plays was left alone")

        window.menu(0)
        val line = window.onUi { window.session.playing.live.session!!.state.value.channel }
        window.onUi { engine.fail(PlaybackError.NETWORK, httpStatus = 403) }
        window.waitFor("the other source plays") { engine.item?.url == "http://other.invalid/1" && engine.state.value == PlaybackState.Playing }
        window.waitFor("it is told") { window.shows("Basculé sur Voyage") }
        window.capture("same-switched-1280")
        assertEquals(line, window.onUi { window.session.playing.live.session!!.state.value.channel }, "the line is the one asked for")
        assertEquals(1 to 2, engines.size to engine.preparations, "one engine, one stream after the other")
    }
}
