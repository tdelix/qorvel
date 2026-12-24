package io.github.zimbrel.qorvel.tv.live

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.OptIn
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.media3.common.util.UnstableApi
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.channels.withQualities
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.StreamGate
import io.github.zimbrel.qorvel.tv.player.SwitchingEngine
import io.github.zimbrel.qorvel.tv.player.libvlc.FakeVlcCore
import io.github.zimbrel.qorvel.tv.player.libvlc.LibVlcPlaybackEngine
import io.github.zimbrel.qorvel.tv.player.media3.Media3PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.media3.RealPacePlayers
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import kotlin.time.Clock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runInterruptible
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * From one engine to the other on the same channel, both real but for the native code of libVLC, over a server whose streams never end:
 * its panel never sees two connections. Fictive values only.
 */
@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class EngineSwitchConnectionsTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val okHttp = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()
    private val realPace = RealPacePlayers()
    private val gate = StreamGate()
    private val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    private val server = MockWebServer()
    private lateinit var connections: WatchedConnections

    private val line = ListedSample(1, "Un", "FR", null)
    private val wanted = MutableStateFlow(openLive(line.channel))
    private val choices = MutableStateFlow(emptyMap<Channel, EngineChoice>())
    private var isFromElsewhere = false
    private var core: FakeVlcCore? = null

    @Before
    fun serve() {
        val stream = TestStreams.ts.first()
        // Each answer falls silent, its connection left open.
        server.dispatcher = TestStreams.stallingDispatcher(stream, TestStreams.Stall.SILENT, everyTime = true)
        server.start(InetAddress.getLoopbackAddress(), 0)
        connections = WatchedConnections(server.port)
        val source = LiveSource(
            itemOf = {
                runInterruptible(Dispatchers.IO) { gate.awaitClosed() }
                PlaybackItem(connections.url(stream.path))
            },
            onAir = { _, _ -> flowOf(OnAir.NOTHING) },
            clock = Clock.System,
            renderLevel = flowOf(RenderLevel.STANDARD),
            engine = { context ->
                SwitchingEngine(Media3PlaybackEngine(context, okHttp, "QorveL-Test/1.0", gate = gate, playerFactory = { realPace.create(it) })) {
                    LibVlcPlaybackEngine(context, okHttp, "QorveL-Test/1.0", gate) { listener -> FakeVlcCore(listener).also { core = it } }
                }
            },
            watched = NOTHING_WATCHED,
            engines = LiveEngines(choices, waits = { isFromElsewhere }) { error("nothing accepted here") },
        )
        activity.get().setContent {
            InterfaceLanguage("fr") {
                QorvelTheme { LiveScreen(listsOf(listOf(line), channels = { withQualities(it, 1) }), ChannelRanking.COUNTRY, wanted, source, onList = {}, onLeave = {}) }
            }
        }
        compose.waitForIdle()
    }

    @After
    fun tearDown() {
        activity.get().setContent {}
        compose.waitForIdle()
        runUntil { connections.openNow() == 0 }
        activity.pause().stop().destroy()
        realPace.close()
        connections.close()
        server.close()
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
    }

    @Test
    fun fromOneEngineToTheOtherAndBack() {
        awaitStreams(1)
        choose(EngineChoice.LIBVLC)
        awaitStreams(2)
        assertEquals(1, core?.opened?.size)
        choose(EngineChoice.MEDIA3)
        awaitStreams(3)
        assertOneAtATime()
    }

    /** It waits for the channel to be opened again, as another choice made here has it. */
    @Test
    fun aChoiceMadeOnAnotherDeviceOpensNothing() {
        awaitStreams(1)
        isFromElsewhere = true
        choose(EngineChoice.LIBVLC)
        pass(1_000)
        assertNull(core)
        assertEquals(1, connections.openedSoFar())
        assertEquals(1, connections.openNow())
        isFromElsewhere = false
        choose(EngineChoice.MEDIA3)
        awaitStreams(2)
        assertNull(core)
        assertOneAtATime()
    }

    /** libVLC would ask the proxy for the address of this device. */
    @Test
    fun behindAProxyMedia3ReadsWhatLibVlcWasChosenFor() {
        awaitStreams(1)
        System.setProperty("http.proxyHost", "proxy.invalid")
        try {
            choose(EngineChoice.LIBVLC)
            awaitStreams(2)
            assertNull(core)
        } finally {
            System.clearProperty("http.proxyHost")
        }
        assertOneAtATime()
    }

    @Test
    fun quickChoicesOneAfterTheOther() {
        awaitStreams(1)
        repeat(5) {
            choose(if (it % 2 == 0) EngineChoice.LIBVLC else EngineChoice.MEDIA3)
            pass(120)
        }
        runUntil { connections.openNow() == 1 && gateIsWithLast() }
        pass(1_000)
        assertOneAtATime()
        assertTrue("${connections.openedSoFar()} streams for 5 choices", connections.openedSoFar() <= 6)
    }

    @Test
    fun aChoiceWhileTheChannelIsOpenedAgain() {
        // Silent from its middle on: closed and opened again after a while.
        runUntil { isShown("Reconnexion…") || connections.openedSoFar() > 1 }
        choose(EngineChoice.LIBVLC)
        runUntil { (core?.opened?.size ?: 0) == 1 && connections.openNow() == 1 }
        pass(1_000)
        assertOneAtATime()
    }

    @Test
    fun aChoiceWithAnotherQuality() {
        awaitStreams(1)
        choose(EngineChoice.LIBVLC)
        wanted.value = wanted.value.withQuality(Channel(line.channel.sourceId, "${line.channel.key}-HD"))
        runUntil { (core?.opened?.size ?: 0) >= 1 && connections.openNow() == 1 }
        choose(EngineChoice.AUTOMATIC)
        wanted.value = wanted.value.withQuality(null)
        val opened = connections.openedSoFar()
        runUntil { connections.openedSoFar() > opened && connections.openNow() == 1 }
        pass(1_000)
        assertOneAtATime()
        assertTrue("${connections.openedSoFar()} streams for 4 changes", connections.openedSoFar() <= 5)
    }

    private fun choose(engine: EngineChoice) {
        choices.value = if (engine == EngineChoice.AUTOMATIC) emptyMap() else mapOf(line.channel to engine)
    }

    private fun gateIsWithLast() = core?.calls?.lastOrNull() == "open"

    private fun awaitStreams(count: Int) = runUntil { connections.openedSoFar() == count && connections.openNow() == 1 }

    private fun assertOneAtATime() = assertEquals("streams open at once, as the server saw them", 1, connections.most())

    private fun isShown(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun pass(ms: Long) {
        val start = System.nanoTime()
        runUntil { System.nanoTime() - start > ms * 1_000_000 }
    }

    private fun runUntil(done: () -> Boolean) = runInRealTime(compose, TIMEOUT_MS, done)

    private companion object {
        /** A stall is seen 8 seconds on. */
        const val TIMEOUT_MS = 30_000L
    }
}
