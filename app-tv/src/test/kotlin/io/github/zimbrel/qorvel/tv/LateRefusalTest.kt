package io.github.zimbrel.qorvel.tv

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.tv.live.LiveSource
import io.github.zimbrel.qorvel.tv.sources.SourceState
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.MAC
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.PASSWORD
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.USER
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** What was granted for an adult, and waits for its turn as the profile becomes a child's, never leaves for the source. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
class LateRefusalTest {

    @get:Rule
    val app = SourceTestApp()

    private val graph by lazy { app.start().apply { who.answered() } }
    private val asked = mutableListOf<String>()

    private val isAllowed = mutableStateOf(true)
    private val grants = AtomicInteger()
    private val refusals = AtomicInteger()
    private fun mayAsk() = isAllowed.value.also { (if (it) grants else refusals).incrementAndGet() }

    private fun allow(isIt: Boolean) {
        isAllowed.value = isIt
        Snapshot.sendApplyNotifications()
    }

    private suspend fun until(isSo: () -> Boolean) = withTimeout(TIMEOUT_MS) {
        while (!isSo()) {
            asked += app.routes()
            delay(20)
        }
    }

    private suspend fun watching(entry: SourceEntry): SourceState.Watching {
        val resolved = entry.resolve()
        graph.importer.await().import(graph.sources.await().add("Fictive", resolved.addresses.single(), resolved.secrets))
        graph.sourceFlow.start("")
        return withTimeout(TIMEOUT_MS) { graph.sourceFlow.state.first { it is SourceState.Watching } } as SourceState.Watching
    }

    private suspend fun SourceState.Watching.channel() = Channel(source.id, graph.channels.await().names(source.id).first().key)

    private fun SourceState.Watching.live(): LiveSource =
        liveSource(graph, this, graph.shortGuides(playbacks), checkNotNull(graph.profile.value), mayAsk = { mayAsk() })

    /** [asking] is granted while nothing may leave for the server, then refused before its turn comes: [route] is asked for once it is allowed again only. */
    private suspend fun CoroutineScope.refuseWhatWaits(route: String, asking: suspend () -> Unit) {
        val release = CountDownLatch(1)
        app.answer(HELD) { MockResponse(body = "").also { release.await(TIMEOUT_MS, TimeUnit.MILLISECONDS) } }
        try {
            // Every place the server has.
            repeat(2) { launch(Dispatchers.IO) { graph.net.get(app.address(HELD)) {} } }
            until { asked.count { it == HELD } == 2 }
            asked.clear()
            val waiting = launch(Dispatchers.IO) { asking() }
            until { grants.get() > 0 }
            allow(false)
            release.countDown()

            // It is refused, then waits to be allowed.
            until { refusals.get() >= 2 || route in asked }
            assertEquals(emptyList<String>(), (asked + app.routes()).filter(::isOfTheSource))
            assertTrue(waiting.isActive)
            val server = app.server.url("/")
            assertFalse("the server is left alone", graph.streamGate.pacer.resting(server.host, server.port))

            allow(true)
            until { route in asked }
        } finally {
            release.countDown()
        }
    }

    private fun isOfTheSource(route: String) = route.startsWith("/portal.php") || route == SHORT_GUIDE

    @Test
    fun whatIsOnIsNotAskedForOnceRefused() = runBlocking {
        app.serveXtream()
        app.answer(SHORT_GUIDE, """{"epg_listings":[]}""")
        val watching = watching(SourceEntry.Xtream(app.address("/panel"), USER, PASSWORD))
        val channel = watching.channel()
        val short = graph.shortGuides(watching.playbacks) { mayAsk() }
        launch { short.whileShown() }
        // Asked again within seconds: a refusal is no failure, which would leave the source alone for minutes.
        refuseWhatWaits(SHORT_GUIDE) { short.onAir(channel, flowOf(OnAir.NOTHING)).collect {} }
        coroutineContext.cancelChildren()
    }

    @Test
    fun aStreamIsNotAskedForOnceRefused() = runBlocking {
        app.servePortal()
        val watching = watching(SourceEntry.Stalker(app.address("/portal.php"), MAC, ""))
        val channel = watching.channel()
        val live = watching.live()
        val address = CompletableDeferred<String?>()
        refuseWhatWaits("/portal.php#create_link") { address.complete(live.itemOf(channel).url) }
        assertEquals(LINK, withTimeout(TIMEOUT_MS) { address.await() })
        coroutineContext.cancelChildren()
    }

    @Test
    fun aReplayIsNotAskedForOnceRefused() = runBlocking {
        app.servePortal()
        app.answer(
            "/portal.php#get_ordered_list",
            """{"js":{"total_items":"1","max_page_items":14,"data":[{"id":"1","name":"Delta","cmd":"ffmpeg http://localhost/ch/1_","tv_genre_id":"10","tv_archive":"1"}]}}""",
        )
        val start = Instant.fromEpochSeconds(1_700_000_000L)
        app.answer(GUIDE, """{"js":{"total_items":"1","max_page_items":10,"data":[{"id":"5","start_timestamp":"1700000000","stop_timestamp":"1700003600"}]}}""")
        val watching = watching(SourceEntry.Stalker(app.address("/portal.php"), MAC, ""))
        val channel = watching.channel()
        val live = watching.live()
        val address = CompletableDeferred<String?>()
        refuseWhatWaits(GUIDE) { address.complete(live.replayOf(channel, ReplaySlot(start, start + 1.hours), Duration.ZERO)?.item?.url) }
        assertEquals(LINK, withTimeout(TIMEOUT_MS) { address.await() })
        coroutineContext.cancelChildren()
    }

    /** The address of a list takes no request: what the stream waits for before it is enough for the profile to change. */
    @Test
    fun anAddressKnownAlreadyIsNotGivenOnceRefused() = runBlocking {
        app.serveList()
        val watching = watching(SourceEntry.M3u(app.address("/list.m3u")))
        val channel = watching.channel()
        val live = watching.live()
        graph.holdForOffer(true)
        val item = async(Dispatchers.IO) { live.itemOf(channel) }
        until { grants.get() > 0 }
        allow(false)
        graph.holdForOffer(false)
        until { refusals.get() >= 2 || item.isCompleted }
        assertFalse(item.isCompleted)
        allow(true)
        assertEquals("http://stream.invalid/Alpha", withTimeout(TIMEOUT_MS) { item.await() }.url)
    }

    private companion object {
        const val HELD = "/held"
        const val SHORT_GUIDE = "/panel/player_api.php#get_short_epg"
        const val LINK = "http://stream.invalid/play?token=FICTIVE"
        const val GUIDE = "/portal.php#get_simple_data_table"
    }
}
