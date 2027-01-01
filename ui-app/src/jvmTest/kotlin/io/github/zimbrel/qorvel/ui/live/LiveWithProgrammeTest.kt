package io.github.zimbrel.qorvel.ui.live

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.classify.RatedProgramme
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.live.RatingGate
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.TestAppData
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.comes
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.Rule
import org.junit.rules.TestRule

/** What the banner is told of the programme that plays, with a cap and without. Fictive values only. */
class LiveWithProgrammeTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val support = TestAppData(object : Clock { override fun now() = START + 0.5.hours })
    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse.Builder().body(if (request.url.encodedPath.endsWith(".xml")) GUIDE else LIST).build()
        }
        start()
    }
    private val loop = SceneLoop()
    private val scope = CoroutineScope(SupervisorJob() + loop)
    private val rated = MutableStateFlow<RatedProgramme?>(null)
    private val gate = RatingGate<Channel>("p", cap = 12) { _, _ -> rated.filterNotNull() }
    private var session: LiveSession<Channel>? = null
    private var scene: ImageComposeScene? = null
    private var nanos = 0L

    /** All that the banner was ever told, the last one last. */
    private val told = mutableListOf<LiveAbout>()

    @AfterTest
    fun stop() {
        scene?.close()
        session?.close()
        scope.cancel()
        support.close()
        server.close()
    }

    private fun imported(): Channel = runBlocking {
        withTimeout(60_000) {
            val data = support.data
            val source = data.sources.await().add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString()))
            data.importer.await().import(source)
            val guide = data.guides.await().add(server.url("/g.xml").toString())
            data.guides.await().link(source, guide, GuideOrigin.MANUAL)
            data.guideImporter.await().import(guide)
            data.effectiveList(ListGrouping.PROVIDER).first { !it?.groups.isNullOrEmpty() }!!.channels.keys.single()
        }
    }

    private fun open(gate: RatingGate<Channel>?) {
        val channel = imported()
        val session = LiveSession(scope, FakePlaybackEngine<Any>(), MutableStateFlow(listOf(channel)), channel, gate = gate) { PlaybackItem("http://stream.invalid/live") }.also { session = it }
        session.start()
        scene = ImageComposeScene(360, 740, density = Density(1f), coroutineContext = loop) {
            UiAppTheme { LiveWithProgramme(support.data, emptyList(), session, HeldProgramme()) { told += it } }
        }
        until("the title") { it.title == "Evening News" }
    }

    private fun frame() {
        loop.run()
        nanos += 16_000_000
        scene!!.render(nanos).close()
        Thread.sleep(2)
    }

    private fun until(what: String, isTold: (LiveAbout) -> Boolean) =
        assertTrue(comes({ frame() }) { told.lastOrNull()?.let(isTold) == true }, "never: $what, but ${told.lastOrNull()}")

    private fun assertSaysNoMore(where: String) {
        repeat(20) { frame() }
        assertTrue(told.none { it.summary != null || it.onDetails != null }, where)
    }

    @Test
    fun withoutACapItsSummaryIsTold() {
        open(gate = null)
        until("the summary") { it.summary == "What happened today." && it.onDetails != null }
    }

    /** Not for an instant before it is known to be locked, nor while it is; its title alone. */
    @Test
    fun whatIsLockedOrNotLookedAtYetSaysNoMoreThanItsTitle() {
        open(gate)
        assertSaysNoMore("not looked at yet")
        rated.value = RatedProgramme(START, age = 16, isOnAdultChannel = false)
        assertTrue(comes({ frame() }) { session!!.playback.value is LivePlayback.Blocked })
        assertSaysNoMore("locked")
        session!!.unlock(PinPass::class.java.getDeclaredConstructor(String::class.java).newInstance("p"))
        until("the summary") { it.summary == "What happened today." }
        assertNotNull(told.last().onDetails)
    }

    /** The one before was let: what follows it is not, before the gate looked at it. */
    @Test
    fun aProgrammeThatTheGateDidNotLookAtSaysNoMore() {
        rated.value = RatedProgramme(START - 1.hours, age = 3, isOnAdultChannel = false)
        open(gate)
        assertTrue(comes({ frame() }) { session!!.playback.value == LivePlayback.Playing })
        assertSaysNoMore("of the one before")
        rated.value = RatedProgramme(START, age = 3, isOnAdultChannel = false)
        until("the summary") { it.summary != null }
        assertEquals(LivePlayback.Playing, session!!.playback.value)
    }

    private companion object {
        val START = Instant.parse("2026-12-23T19:30:00Z")
        const val LIST = "#EXTM3U\n#EXTINF:-1 tvg-id=\"alpha.invalid\" group-title=\"Sport\",Alpha\nhttp://s.invalid/1\n"
        val GUIDE = """
            <tv><channel id="alpha.invalid"><display-name>Alpha</display-name></channel>
            <programme start="20261223193000 +0000" stop="20261223210000 +0000" channel="alpha.invalid"><title>Evening News</title><desc>What happened today.</desc></programme></tv>
        """.trimIndent()
    }
}
