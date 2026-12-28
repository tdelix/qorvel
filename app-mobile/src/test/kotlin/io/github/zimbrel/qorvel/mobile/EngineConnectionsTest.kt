package io.github.zimbrel.qorvel.mobile

import android.app.Application
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.DeviceKey
import io.github.zimbrel.qorvel.core.secret.VaultCipher
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.player.SwitchingEngine
import io.github.zimbrel.qorvel.tv.player.libvlc.FakeVlcCore
import io.github.zimbrel.qorvel.tv.player.libvlc.LibVlcPlaybackEngine
import io.github.zimbrel.qorvel.tv.player.media3.Media3PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.media3.RealPacePlayers
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import kotlin.time.Instant
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * From one engine to the other on the channel that plays, as the app puts them together, both real but for the native code of libVLC, over a
 * server whose streams never end: its panel never sees two connections. Fictive values only.
 */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = Application::class)
class EngineConnectionsTest {
    private val scope = MainScope()
    private val realPace = RealPacePlayers()
    private val lists = MockWebServer()
    private val streams = MockWebServer()
    private lateinit var connections: WatchedConnections
    private lateinit var channels: List<Channel>
    private var core: FakeVlcCore? = null
    private val key = object : DeviceKey {
        private var stored: VaultCipher? = null
        override fun existing(): VaultCipher? = stored
        override fun create(): VaultCipher = AesGcmCipher.sessionKey().also { stored = it }
    }
    private val graph = MobileGraph(
        ApplicationProvider.getApplicationContext(), Instant.fromEpochSeconds(0), deviceKey = key, scope = scope,
        engineIn = { context, okHttp, data ->
            SwitchingEngine(Media3PlaybackEngine(context, okHttp, AGENT, data.streamGate, playerFactory = { realPace.create(it) })) {
                LibVlcPlaybackEngine(context, okHttp, AGENT, data.streamGate) { listener -> FakeVlcCore(listener).also { core = it } }
            }
        },
    )

    /** How many streams libVLC was asked for. */
    private val byLibVlc get() = core?.opened?.size ?: 0

    @Before
    fun start() {
        val stream = TestStreams.ts.first()
        // Each answer falls silent, its connection left open.
        streams.dispatcher = TestStreams.stallingDispatcher(stream, TestStreams.Stall.SILENT, everyTime = true)
        streams.start(InetAddress.getLoopbackAddress(), 0)
        connections = WatchedConnections(streams.port)
        lists.enqueue(MockResponse.Builder().body((1..2).joinToString("\n", "#EXTM3U\n") { "#EXTINF:-1 group-title=\"News\",Channel $it\n${connections.url(stream.path)}?$it" }).build())
        lists.start()
        graph.inFront(true)
        channels = runBlocking {
            graph.data.importer.await().import(graph.data.sources.await().add("List", null, SourceSecrets.M3u(lists.url("/a.m3u").toString())))
            graph.data.liveGroups().first { groups -> groups?.any { it.channels.size == 2 } == true }!!.first { it.channels.size == 2 }.channels.map { it.channel }
        }
    }

    @After
    fun stop() {
        graph.inFront(false)
        runUntil("everything is closed") { connections.openNow() == 0 }
        graph.data.close()
        scope.cancel()
        realPace.close()
        connections.close()
        streams.close()
        lists.close()
    }

    @Test
    fun neverTwoStreamsFromOneEngineToTheOtherAndBackThenToAnotherChannel() {
        graph.watch(channels[0], channels)
        runUntil("the first stream") { connections.openedSoFar() > 0 && connections.openNow() == 1 }
        assertEquals("Media3 reads it", 0, byLibVlc)

        choose(EngineChoice.LIBVLC)
        runUntil("libVLC has it") { byLibVlc > 0 && connections.openNow() == 1 }

        choose(EngineChoice.MEDIA3)
        val opened = connections.openedSoFar()
        runUntil("Media3 has it again") { connections.openedSoFar() > opened && connections.openNow() == 1 && hasLibVlcStopped() }

        choose(EngineChoice.LIBVLC)
        val before = byLibVlc
        runUntil("libVLC has it again") { byLibVlc > before && connections.openNow() == 1 }
        val last = byLibVlc
        graph.watch(channels[1], channels)
        val others = connections.openedSoFar()
        runUntil("the other channel") { connections.openedSoFar() > others && connections.openNow() == 1 && hasLibVlcStopped() }
        assertEquals("which nothing was chosen for", last, byLibVlc)

        assertEquals("streams open at once, as the server saw them", 1, connections.most())
    }

    @Test
    fun quickChoicesOneAfterTheOther() {
        graph.watch(channels[0], channels)
        runUntil("the first stream") { connections.openedSoFar() > 0 && connections.openNow() == 1 }
        repeat(5) { choose(if (it % 2 == 0) EngineChoice.LIBVLC else EngineChoice.MEDIA3) }
        runUntil("libVLC has it") { byLibVlc > 0 && !hasLibVlcStopped() && connections.openNow() == 1 }
        assertEquals("streams open at once, as the server saw them", 1, connections.most())
        assertTrue("${connections.openedSoFar()} streams for 5 choices", connections.openedSoFar() <= 6)
    }

    private fun hasLibVlcStopped() = core?.calls?.let { it.lastIndexOf("stop") > it.lastIndexOf("open") } ?: true

    /** As its menu does: what plays changes by itself then. */
    private fun choose(engine: EngineChoice) {
        val end = graph.data.organize(OrganizeGesture.ChooseEngine(listOf(channels[0]), engine))
        runUntil("$engine is kept") { end.isCompleted }
    }

    /** The main thread goes at the pace of the streams: ahead of them, they would seem to stall. */
    private fun runUntil(what: String, done: () -> Boolean) {
        val start = System.nanoTime()
        var last = start
        while (true) {
            ShadowLooper.idleMainLooper()
            if (done()) return
            val now = System.nanoTime()
            if (now - start > TIMEOUT_NANOS) throw AssertionError("never: $what; ${connections.openNow()} open of ${connections.openedSoFar()}, ${core?.calls}, ${graph.live.session?.playback?.value}")
            val passed = (now - last) / NANOS_PER_MS
            last += passed * NANOS_PER_MS
            if (passed > 0) ShadowLooper.idleMainLooper(passed, TimeUnit.MILLISECONDS) else Thread.sleep(1)
        }
    }

    private companion object {
        const val AGENT = "QorveL-Test/1.0"
        const val NANOS_PER_MS = 1_000_000L

        /** A stall is seen 8 seconds on. */
        const val TIMEOUT_NANOS = 40_000 * NANOS_PER_MS
    }
}
