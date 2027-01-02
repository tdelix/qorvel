package io.github.zimbrel.qorvel.desktop

import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.ReminderEnd
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PictureOutput
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer

/** The app of the PC with a list for each of two sources: Alpha is of the first one, which shows at first, Gamma of the other. Over simulated engines; fictive values only. */
class DesktopTwoSourcesTest {
    private val server = MockWebServer()
    private val engines = CopyOnWriteArrayList<FakePlaybackEngine<PictureOutput>>()
    private val window = WindowOnScene({ FakePlaybackEngine<PictureOutput>().also { engines += it } }, isListPerSource = true)

    @AfterTest
    fun stop() {
        window.close()
        server.close()
    }

    private fun chosen() = runBlocking { window.session.data.shownSource().first()!!.sourceId }

    private fun plays(name: String) = engines.lastOrNull()?.let { it.state.value == PlaybackState.Playing && it.item?.url == "http://stream.invalid/$name" } == true

    private lateinit var first: String
    private lateinit var second: String
    private lateinit var gamma: Channel

    /** Both are there, and the app opened on the first channel of the first one. */
    private fun opened() {
        val names = listOf("Alpha", "Gamma")
        names.forEach { server.enqueue(MockResponse.Builder().body("#EXTM3U\n#EXTINF:-1 group-title=\"News\",$it\nhttp://stream.invalid/$it\n").build()) }
        server.start()
        window.launch()
        val data = window.session.data
        val (its, other) = runBlocking {
            withTimeout(60_000) { names.map { name -> data.sources.await().add(name, null, SourceSecrets.M3u(server.url("/$name.m3u").toString())).also { data.importer.await().import(it) } } }
        }
        first = its
        second = other
        gamma = runBlocking { withTimeout(60_000) { data.listOfAll(ListGrouping.PROVIDER).first { it != null && it.isCurrent && it.channels.size == 2 } } }!!.channels.keys.first { it.sourceId == second }
        window.waitFor("the first channel") { plays("Alpha") }
    }

    @Test
    fun theLastChannelOpensTheListOfItsSource() {
        opened()
        val data = window.session.data
        window.onUi { window.session.playing.watch(gamma, listOf(gamma)) }
        window.waitFor("the one of the other source") { plays("Gamma") }
        assertEquals(first, chosen(), "playing it changes nothing")
        runBlocking { data.watched(data.profileId(), gamma, 10.seconds).join() }
        window.quit()

        window.launch()

        window.waitFor("the last channel") { plays("Gamma") }
        window.waitFor("its source") { chosen() == second }
    }

    @Test
    fun aReminderSaidYesToOpensItsChannelAndTheListOfItsSource() {
        opened()
        val now = Clock.System.now()
        assertEquals(ReminderEnd.DONE, runBlocking { window.session.data.remind(gamma, ListedProgramme(now - 10.minutes, now + 1.hours, "Grand film")).await() })
        window.waitFor("the reminder") { window.shows("Grand film") }
        assertEquals(first, chosen(), "it is only told")
        // Past the moment when a click is no answer.
        window.frames(150)
        window.click("Regarder")
        window.waitFor("its channel") { plays("Gamma") }
        window.waitFor("its source") { chosen() == second }
        window.waitFor("it is gone") { !window.shows("Grand film") }
    }
}
