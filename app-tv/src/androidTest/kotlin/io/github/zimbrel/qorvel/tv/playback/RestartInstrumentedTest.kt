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
import io.github.zimbrel.qorvel.tv.InstrumentedQorvelApplication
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
import java.util.concurrent.atomic.AtomicInteger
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
 * The app is opened anew while a channel plays, with each production engine: what opens it is asked for once the server sees no connection any more, and
 * none is opened after. The end of the process, which is that of the tests, is seen by the reduced app alone (try-restart.sh).
 */
@RunWith(Parameterized::class)
class RestartInstrumentedTest(private val engineChoice: EngineChoice) {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as InstrumentedQorvelApplication
    private val server = MockWebServer()
    private lateinit var connections: WatchedConnections

    @Volatile
    private var engine: PlaybackEngine<Surface>? = null

    @Before
    fun setUp() {
        server.dispatcher = EndlessStreams()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        connections = WatchedConnections(server.port)
    }

    @After
    fun tearDown() {
        app.onReopen = null
        connections.close()
        server.close()
    }

    @Test
    fun theNextProcessIsAskedForOnceNothingIsOpen() {
        val channel = Channel("s", "1")
        val lists = ChannelLists(emptyMap(), mapOf(ChannelRanking.COUNTRY to RankedList(emptyList())), isCurrent = true, showsNumbers = true)
        val asked = AtomicInteger()
        val openThen = AtomicInteger(-1)
        app.onReopen = {
            openThen.set(connections.openNow())
            asked.incrementAndGet()
        }
        val http = OkHttpClient.Builder().readTimeout(0, TimeUnit.MILLISECONDS).build()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val source = LiveSource(
                    itemOf = { PlaybackItem(connections.url(TestStreams.ts.first { it.name == "ts-red" }.path)) },
                    onAir = { _, _ -> flowOf(OnAir.NOTHING) },
                    clock = Clock.System,
                    renderLevel = flowOf(RenderLevel.LIGHT),
                    // Through the gate of the app, which is what is waited for.
                    engine = { context -> everyEngine(context, http, app.graph.streamGate).also { engine = it } },
                    watched = WatchedChannels(emptyFlow()) { _, _ -> },
                    engines = LiveEngines(flowOf(mapOf(channel to engineChoice))) {},
                )
                activity.setContent {
                    QorvelTheme {
                        // Not the signal of the activity: the screens that are gone are to be enough.
                        CompositionLocalProvider(LocalQuitSignal provides QuitSignal()) {
                            LiveScreen(lists, ChannelRanking.COUNTRY, MutableStateFlow(openLive(channel)), source, onList = {}, onLeave = {})
                        }
                    }
                }
            }
            await("a picture playing over one connection") { connections.openNow() == 1 && engine?.state?.value == PlaybackState.Playing }
            val opened = connections.openedSoFar()

            scenario.onActivity { it.restart() }

            await("the next process asked for") { asked.get() > 0 }
            assertEquals("connections open as it is asked for", 0, openThen.get())
            SystemClock.sleep(QUIET_MS)
            assertEquals("connections opened since", opened, connections.openedSoFar())
            assertEquals("asked for once", 1, asked.get())
        }
    }

    private fun await(what: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
        while (true) {
            var met = false
            instrumentation.runOnMainSync { met = condition() }
            if (met) return
            if (SystemClock.elapsedRealtime() > deadline) throw AssertionError("not within $TIMEOUT_MS ms: $what; open ${connections.openNow()}, opened ${connections.openedSoFar()}, ${engine?.state?.value}")
            SystemClock.sleep(100)
        }
    }

    internal companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun engines() = EVERY_ENGINE

        private const val TIMEOUT_MS = 30_000L
        private const val QUIET_MS = 3_000L
    }
}
