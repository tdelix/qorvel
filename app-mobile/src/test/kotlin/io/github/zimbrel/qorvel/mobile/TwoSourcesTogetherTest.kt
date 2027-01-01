package io.github.zimbrel.qorvel.mobile

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.ReminderEnd
import io.github.zimbrel.qorvel.core.device.StartScreen
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The phone with a list for each of two sources: Alpha and Beta are of the first one, which shows at first, Gamma and Delta of the other. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w360dp-h740dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class TwoSourcesTogetherTest : OpenedAppTest() {
    private lateinit var first: String
    private lateinit var second: String

    override fun beforeTheProcess() {
        application.isListPerSource = true
    }

    override fun prepare() = runBlocking<Unit> {
        val lists = listOf(listOf("Alpha", "Beta"), listOf("Gamma", "Delta"))
        lists.forEach { names -> server.enqueue(MockResponse.Builder().body(names.joinToString("\n", "#EXTM3U\n") { "#EXTINF:-1 group-title=\"News\",$it\nhttp://stream.invalid/$it" }).build()) }
        server.start()
        val (its, other) = lists.indices.map { at ->
            graph.data.sources.await().add("List $at", null, SourceSecrets.M3u(server.url("/$at.m3u").toString())).also { graph.data.importer.await().import(it) }
        }
        first = its
        second = other
    }

    private fun group(source: String): List<Channel> = runBlocking { graph.data.listOfAll(ListGrouping.PROVIDER).first { it != null && it.isCurrent && it.channels.size == 4 }!!.groups.first { it.channels.first().sourceId == source }.channels }

    private fun gamma() = group(second).first()

    private fun chosen() = runBlocking { graph.data.shownSource().first()!!.sourceId }

    private fun plays(name: String) = application.engines.isNotEmpty() && engine.state.value == PlaybackState.Playing && engine.item?.url == "http://stream.invalid/$name"

    private fun remind() = runBlocking {
        val now = Clock.System.now()
        assertEquals(ReminderEnd.DONE, graph.data.remind(gamma(), ListedProgramme(now - 10.minutes, now + 1.hours, "Feature film")).await())
    }

    private fun isTold() = words().any { "Feature film" in it }

    private fun answer(button: String) {
        waitFor("the reminder") { isTold() }
        // Past the moment when a touch is no answer.
        compose.mainClock.advanceTimeBy(1_100)
        compose.onAllNodes(hasText(button) and hasClickAction()).onFirst().performClick()
        waitFor("it is gone") { !isTold() }
    }

    /** One of the other source plays without the list moving; launched again on it, the app shows the list it is of. */
    @Test
    fun theLastChannelOpensTheListOfItsSource() {
        watch()
        assertEquals(first, chosen())
        graph.watch(gamma(), group(second))
        waitFor("it plays") { plays("Gamma") }
        keepsAsWatched(gamma())
        assertEquals("playing it changes nothing", first, chosen())

        openOnceKilled()

        waitFor("the last channel") { plays("Gamma") && chosen() == second }
        waitFor("its list") { "Delta" in words() || "Gamma" in words() }
    }

    @Test
    fun aReminderSaidYesToOpensItsChannelAndTheListOfItsSource() {
        assertEquals(SettingEnd.DONE, runBlocking { graph.data.chooseStartScreen(StartScreen.LIST).await() })
        remind()
        open()
        waitFor("the reminder") { isTold() }
        assertEquals("it is only told", first, chosen())
        answer("Watch")
        waitFor("its channel") { plays("Gamma") }
        waitFor("its source") { chosen() == second }
    }

    @Test
    fun aReminderIgnoredChangesNothing() {
        assertEquals(SettingEnd.DONE, runBlocking { graph.data.chooseStartScreen(StartScreen.LIST).await() })
        remind()
        open()
        answer("Ignore")
        moment()
        assertEquals(first to 0, chosen() to application.engines.size)
    }
}
