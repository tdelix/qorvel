package io.github.zimbrel.qorvel.tv.playback

import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.tv.MainActivity
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus
import io.github.zimbrel.qorvel.tv.channels.ChannelListScreen
import io.github.zimbrel.qorvel.tv.channels.ChannelListSource
import io.github.zimbrel.qorvel.tv.channels.ChannelListState
import io.github.zimbrel.qorvel.tv.channels.ChannelLists
import io.github.zimbrel.qorvel.tv.channels.LIST_INSET
import io.github.zimbrel.qorvel.tv.channels.RankedList
import io.github.zimbrel.qorvel.tv.live.LiveInset
import io.github.zimbrel.qorvel.tv.live.LiveScreen
import io.github.zimbrel.qorvel.tv.live.LiveSource
import io.github.zimbrel.qorvel.tv.live.WatchedChannels
import io.github.zimbrel.qorvel.tv.live.openLive
import io.github.zimbrel.qorvel.tv.organize.ListOrganizer
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.media3.Media3PlaybackEngine
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Clock
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okio.BufferedSink
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The picture goes from the whole screen to a corner and back with the production engine, on one request. Read from screenshots. */
@RunWith(AndroidJUnit4::class)
class InsetPictureInstrumentedTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val server = MockWebServer()
    private val over = CountDownLatch(1)

    @Before
    fun setUp() {
        val streams = TestStreams.dispatcher()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = streams.dispatch(request).run { newBuilder().body(Endless(checkNotNull(body))).build() }
        }
        server.start(InetAddress.getByName(LOOPBACK), 0)
    }

    @After
    fun tearDown() {
        over.countDown()
        server.close()
    }

    /** A live does not end: [stream], then nothing more on a connection that stays open. */
    private inner class Endless(private val stream: MockResponseBody) : MockResponseBody {
        override val contentLength = -1L

        override fun writeTo(sink: BufferedSink) {
            stream.writeTo(sink)
            sink.flush()
            over.await(TIMEOUT_MS * 4, TimeUnit.MILLISECONDS)
        }
    }

    @Test
    fun theStreamIsNotAskedForAgain() {
        val red = TestStreams.ts.first { it.name == "ts-red" }
        val channel = Channel("s", "1")
        val lists = ChannelLists(emptyMap(), mapOf(ChannelRanking.COUNTRY to RankedList(emptyList())), isCurrent = true, showsNumbers = true)
        val wanted = MutableStateFlow(openLive(channel))
        var inset by mutableStateOf<LiveInset?>(null)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val source = LiveSource(
                    itemOf = { PlaybackItem("http://$LOOPBACK:${server.port}${red.path}") },
                    onAir = { _, _ -> flowOf(OnAir.NOTHING) },
                    clock = Clock.System,
                    renderLevel = flowOf(RenderLevel.LIGHT),
                    engine = { context -> Media3PlaybackEngine(context, OkHttpClient.Builder().readTimeout(0, TimeUnit.MILLISECONDS).build(), "QorveL-test/0") },
                    watched = WatchedChannels(emptyFlow()) { _, _ -> },
                )
                activity.setContent {
                    QorvelTheme {
                        LiveScreen(lists, ChannelRanking.COUNTRY, wanted, source, onList = {}, onLeave = {}, inset = inset)
                        if (inset != null) ChannelListScreen(lists, ChannelListState(ChannelRanking.COUNTRY, ChannelListFocus.CHANNELS, null), listSource, onPlay = { _, _ -> }, onClose = {}, inset = inset)
                    }
                }
            }
            await("the whole screen") { centre, _ -> centre }
            scenario.onActivity { inset = LIST_INSET }
            await("the corner") { centre, corner -> !centre && corner }
            scenario.onActivity { inset = null }
            await("the whole screen again") { centre, _ -> centre }
            assertEquals("requests for the stream", 1, server.requestCount)
            scenario.onActivity { activity -> activity.setContent {} }
        }
    }

    /** Empty: only where it paints counts. */
    private val listSource = ChannelListSource(
        onAir = { _, _ -> flowOf(OnAir.NOTHING) }, programmes = { _, _ -> flowOf(emptyList()) }, logoUrl = { null }, logos = { awaitCancellation() },
        Clock.System, renderLevel = flowOf(RenderLevel.LIGHT), ListOrganizer(emptySet(), flowOf(emptyList())) { error("nothing is offered") },
    )

    private class Point(val x: Float, val y: Float)

    private val metrics get() = instrumentation.targetContext.resources.displayMetrics

    /** Off the inset on any screen: the picture is square. */
    private val centre get() = Point(metrics.widthPixels / 2f - metrics.density * 100, metrics.heightPixels / 2f)

    /** The middle of the inset, from the end of the window. */
    private val corner
        get() = Point(metrics.widthPixels - metrics.density * (LIST_INSET.end + LIST_INSET.width / 2).value, metrics.density * (LIST_INSET.top + LIST_INSET.height / 2).value)

    private fun Bitmap.isRed(at: Point): Boolean {
        val pixel = getPixel(at.x.toInt().coerceIn(0, width - 1), at.y.toInt().coerceIn(0, height - 1))
        return Color.red(pixel) >= BRIGHT && Color.green(pixel) <= DARK && Color.blue(pixel) <= DARK
    }

    /** Waits for one screenshot on which [centre] and [corner], red or not, are as [seen] wants. */
    private fun await(place: String, seen: (Boolean, Boolean) -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
        // Null when the system could not take it, which a busy emulator may do.
        while (instrumentation.uiAutomation.takeScreenshot()?.let { shot -> seen(shot.isRed(centre), shot.isRed(corner)).also { shot.recycle() } } != true) {
            if (SystemClock.elapsedRealtime() > deadline) throw AssertionError("picture never in $place")
            SystemClock.sleep(SAMPLE_MS)
        }
    }

    private companion object {
        const val LOOPBACK = "127.0.0.1"
        const val TIMEOUT_MS = 20_000L
        const val SAMPLE_MS = 100L
        const val BRIGHT = 180
        const val DARK = 90
    }
}
