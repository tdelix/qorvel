package io.github.zimbrel.qorvel.desktop

import androidx.compose.ui.input.key.Key
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PictureOutput
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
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
        runBlocking { withTimeout(60_000) { window.session.data.qualitiesOf(line).first { it?.size == 2 } } }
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

        window.click("Choisir la qualité")
        window.waitFor("they are listed") { window.shows("Qualités") }
        window.capture("quality-menu-1280")
        window.click("HD", last = true)
        window.waitFor("the one chosen plays") { engine.item?.url == "http://other.invalid/1" && engine.state.value == PlaybackState.Playing }
        window.waitFor("the menu is gone") { !window.shows("Qualités") }
        assertEquals(line, window.onUi { window.session.playing.live.session!!.state.value.channel })
        assertEquals(1 to breaks + 2, engines.size to engine.preparations)

        // By the keys alone: they are on the one that plays, and the arrows go to the other.
        fun isOnControl() = "Choisir la qualité" in window.onUi { window.focused() }
        // The sheet keeps the keys until it has faded away: they are on the control it was clicked from until one gets through.
        repeat(60) { if (isOnControl()) window.press(Key.Tab) }
        repeat(60) { if (!isOnControl()) window.press(Key.Tab) }
        assertTrue(isOnControl())
        window.press(Key.Enter)
        window.waitFor("they are listed again") { window.shows("Qualités") && "HD" in window.focused() }
        window.press(Key.DirectionDown)
        assertTrue("SD" in window.onUi { window.focused() })
        window.press(Key.DirectionUp)
        window.press(Key.DirectionDown)
        window.press(Key.Enter)
        window.waitFor("the one chosen plays") { engine.item?.url == "http://other.invalid/2" && engine.state.value == PlaybackState.Playing }
        assertEquals(1 to breaks + 3, engines.size to engine.preparations)
    }

    /** The best one is not opened before it. */
    @Test
    fun theNumberOfAnotherQualityOfTheLineOpensItAlone() {
        server.enqueue(MockResponse.Builder().body("#EXTM3U\n#EXTINF:-1 tvg-chno=\"11\" group-title=\"News\",Kilo HD\nhttp://other.invalid/1\n#EXTINF:-1 tvg-chno=\"12\" group-title=\"News\",Kilo SD\nhttp://other.invalid/2\n#EXTINF:-1 tvg-chno=\"13\" group-title=\"News\",Lima\nhttp://other.invalid/3\n").build())
        server.start()
        window.launch()
        runBlocking {
            withTimeout(60_000) { window.session.data.sources.await().add("Voyage", null, SourceSecrets.M3u(server.url("/b.m3u").toString())).also { window.session.data.importer.await().import(it) } }
        }
        fun plays(address: Int, streams: Int) {
            window.waitFor("$address plays") { engines.isNotEmpty() && engine.item?.url == "http://other.invalid/$address" && engine.state.value == PlaybackState.Playing }
            assertEquals(1 to streams, engines.size to engine.preparations, "one engine, one stream after the other")
        }
        fun type(last: Int) {
            window.press(Key.One, '1')
            window.press(Key(java.awt.event.KeyEvent.VK_0 + last), '0' + last)
            window.press(Key.Enter)
        }
        plays(1, 1)
        type(3)
        plays(3, 2)
        type(2)
        plays(2, 3)
        window.moment()
        plays(2, 3)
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
