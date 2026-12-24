package io.github.zimbrel.qorvel.tv.playback

import android.os.SystemClock
import android.view.Surface
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import io.github.zimbrel.qorvel.tv.LocalQuitSignal
import io.github.zimbrel.qorvel.tv.MainActivity
import io.github.zimbrel.qorvel.tv.QuitSignal
import io.github.zimbrel.qorvel.tv.channels.ChannelLists
import io.github.zimbrel.qorvel.tv.channels.RankedList
import io.github.zimbrel.qorvel.tv.live.LiveEngines
import io.github.zimbrel.qorvel.tv.live.LiveScreen
import io.github.zimbrel.qorvel.tv.live.LiveSource
import io.github.zimbrel.qorvel.tv.live.WatchedChannels
import io.github.zimbrel.qorvel.tv.live.openLive
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import kotlin.time.Clock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/**
 * The viewer chooses "Quit" while a live plays, with each production engine: the real live screen is mounted in the activity and told
 * to quit as the quit choice tells it, the activity still in front. Every connection to the stream must end, and none must be opened again.
 * The dialog itself and the end of the process are not part of it.
 */
@RunWith(Parameterized::class)
class QuitInstrumentedTest(private val engineChoice: EngineChoice) {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val server = MockWebServer()
    private lateinit var connections: WatchedConnections

    @Volatile
    private var engine: PlaybackEngine<Surface>? = null

    @Before
    fun setUp() {
        server.dispatcher = EndlessStreams()
        server.start(InetAddress.getByName(LOOPBACK), 0)
        connections = WatchedConnections(server.port)
    }

    @After
    fun tearDown() {
        connections.close()
        server.close()
    }

    @Test
    fun noConnectionStaysOpenOrIsOpenedAgainAfterQuit() {
        val red = TestStreams.ts.first { it.name == "ts-red" }
        val channel = Channel("s", "1")
        val lists = ChannelLists(emptyMap(), mapOf(ChannelRanking.COUNTRY to RankedList(emptyList())), isCurrent = true, showsNumbers = true)
        val quit = QuitSignal()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val source = LiveSource(
                    itemOf = { PlaybackItem(connections.url(red.path)) },
                    onAir = { _, _ -> flowOf(OnAir.NOTHING) },
                    clock = Clock.System,
                    renderLevel = flowOf(RenderLevel.LIGHT),
                    engine = { context -> everyEngine(context, OkHttpClient.Builder().readTimeout(0, TimeUnit.MILLISECONDS).build()).also { engine = it } },
                    watched = WatchedChannels(emptyFlow()) { _, _ -> },
                    engines = LiveEngines(flowOf(mapOf(channel to engineChoice))) {},
                )
                activity.setContent {
                    QorvelTheme {
                        CompositionLocalProvider(LocalQuitSignal provides quit) {
                            LiveScreen(lists, ChannelRanking.COUNTRY, MutableStateFlow(openLive(channel)), source, onList = {}, onLeave = {})
                        }
                    }
                }
            }
            await("a picture playing over one connection") { connections.openNow() == 1 && engine?.state?.value == PlaybackState.Playing }

            // As the quit choice does, before the activity finishes.
            val opened = connections.openedSoFar()
            val requests = server.requestCount
            scenario.onActivity { quit.ask() }
            await("every connection closed") { connections.openNow() == 0 }
            SystemClock.sleep(QUIET_MS)
            assertEquals("connections open after the quiet time", 0, connections.openNow())
            assertEquals("connections opened since quit", opened, connections.openedSoFar())
            assertEquals("requests to the stream since quit", requests, server.requestCount)
            scenario.onActivity { activity -> activity.setContent {} }
        }
    }

    private fun await(what: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
        while (true) {
            var met = false
            instrumentation.runOnMainSync { met = condition() }
            if (met) return
            if (SystemClock.elapsedRealtime() > deadline) throw AssertionError("not within $TIMEOUT_MS ms: $what; open ${connections.openNow()}, opened ${connections.openedSoFar()}, ${engine?.state?.value}")
            SystemClock.sleep(POLL_MS)
        }
    }

    internal companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun engines() = EVERY_ENGINE

        private const val LOOPBACK = "127.0.0.1"
        private const val TIMEOUT_MS = 30_000L
        private const val QUIET_MS = 4_000L
        private const val POLL_MS = 100L
    }
}
