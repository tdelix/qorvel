package io.github.zimbrel.qorvel.mobile

import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.live.LiveReplay
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A programme seen again takes the place of what plays, or of a refresh: never beside it, for an account may allow one connection. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w360dp-h740dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class ReplayTogetherTest : OpenedAppTest() {
    private val replay = (Clock.System.now() - 3.hours).let { LiveReplay(ReplaySlot(it, it + 30.minutes), "Night Film") }

    override suspend fun SourceRegistry.addList(): String {
        val replays = """catchup="default" catchup-days="3" catchup-source="http://stream.invalid/replay/{utc}.ts""""
        server.enqueue(MockResponse.Builder().body((1..2).joinToString("\n", "#EXTM3U\n") { "#EXTINF:-1 $replays group-title=\"News\",Lumo $it\nhttp://stream.invalid/$it" }).build())
        server.start()
        return add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString()))
    }

    private val channels: List<Channel> by lazy { runBlocking { graph.data.effectiveList(ListGrouping.PROVIDER).first { !it?.groups.isNullOrEmpty() }!!.groups.first().channels } }

    private val playsTheReplay get() = engine.item?.url == "http://stream.invalid/replay/${replay.slot.start.epochSeconds}.ts" && engine.state.value == PlaybackState.Playing

    @Test
    fun itWaitsForTheStreamThatPlaysToBeClosed() {
        watch()
        // The connection of what plays, as an engine holds it.
        val ticket = graph.data.streamGate.ticket()
        graph.data.streamGate.enter(ticket)
        graph.watch(channels[1], replay, channels)
        moment()
        assertEquals("nothing is opened beside it", 1, engine.preparations)

        graph.data.streamGate.leave(ticket)
        waitFor("the replay") { playsTheReplay }
        assertEquals("one after the other", 1 to 2, application.engines.size to engine.preparations)
    }

    @Test
    fun itStopsARefreshUnderWayAndWaitsForItsEnd() {
        val scope = CoroutineScope(Dispatchers.Default)
        val closes = CompletableDeferred<Unit>()
        val runs = CompletableDeferred<Unit>()
        scope.launch {
            graph.data.priority.unlessPlaying {
                runs.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) { closes.await() }
                }
            }
        }
        runBlocking { runs.await() }
        graph.watch(channels[1], replay, channels)
        moment()
        assertEquals("nothing is opened beside it", 0, engine.preparations)

        closes.complete(Unit)
        waitFor("the replay") { playsTheReplay }
        assertEquals("one stream", 1 to 1, application.engines.size to engine.preparations)
        scope.cancel()
    }
}
