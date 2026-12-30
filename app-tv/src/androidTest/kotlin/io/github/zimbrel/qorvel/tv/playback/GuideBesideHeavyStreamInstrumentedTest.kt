package io.github.zimbrel.qorvel.tv.playback

import android.content.Context
import android.content.ContextWrapper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.Surface
import androidx.activity.compose.setContent
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.device.RenderLevelStore
import io.github.zimbrel.qorvel.core.device.RenderSetting
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.DeviceKey
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.teststreams.HeavyStream
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import io.github.zimbrel.qorvel.tv.AppGraph
import io.github.zimbrel.qorvel.tv.MainActivity
import io.github.zimbrel.qorvel.tv.QorvelApp
import io.github.zimbrel.qorvel.tv.live.liveEngine
import io.github.zimbrel.qorvel.tv.live.mostKeptOfAStream
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import io.github.zimbrel.qorvel.tv.work.RefreshTask
import io.github.zimbrel.qorvel.tv.work.RefreshTasks
import java.io.File
import java.net.InetAddress
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPOutputStream
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okio.BufferedSink
import okio.source
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What the app takes for itself while it stores a guide beside a stream that fills all a light device keeps of one, where Android gives
 * the app little memory. The screens, the player and the database are those of the app; the server, in the same memory, holds nothing whole.
 * Fictive values only.
 */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class GuideBesideHeavyStreamInstrumentedTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val apart = Apart(instrumentation.targetContext)
    private val server = MockWebServer()
    private val firstFile = File(apart.cacheDir, "first.xml.gz")
    private val guideFile = File(apart.cacheDir, "guide.xml.gz")

    /** The times the guide was asked for: a short one first, then the whole of it. */
    private val downloads = AtomicInteger()

    /** The times the stream was asked for. */
    private val streams = AtomicInteger()
    private lateinit var connections: WatchedConnections
    private lateinit var graph: AppGraph
    private lateinit var scenario: ActivityScenario<MainActivity>

    // On the main thread.
    private var engine: PlaybackEngine<Surface>? = null
    private var player: ExoPlayer? = null

    @Before
    fun openTheApp() {
        val heavy = HeavyStream.dispatcher()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                LIST -> MockResponse(body = list())
                GUIDE -> MockResponse.Builder().body(Contents(if (downloads.incrementAndGet() == 1) firstFile else guideFile)).onResponseEnd(SocketEffect.CloseSocket()).build()
                HeavyStream.WIDE_PATH -> heavy.dispatch(request).also { streams.incrementAndGet() }
                else -> MockResponse(code = 404)
            }
        }
        server.start(InetAddress.getByName(LOOPBACK), 0)
        connections = WatchedConnections(server.port)
        writeGuide(firstFile, WHOLE_DAY)
        writeGuide(guideFile, MINUTES)
        apart.deleteDatabase(DATABASE)
        val key = AesGcmCipher.sessionKey()
        graph = AppGraph(
            apart, Dispatchers.IO, Clock.System, Instant.fromEpochSeconds(1_700_000_000L), DATABASE,
            deviceKey = object : DeviceKey {
                override fun existing() = key
                override fun create() = key
            },
            // Never GitHub: nothing answers on this port.
            updateApiUrl = { "http://$LOOPBACK:1" },
            refreshTasks = { _, _ -> NoTasks },
        )
        graph.engineIn = { context ->
            graph.liveEngine(context, maxMemory = MAX_MEMORY) { forPlayer, renderers, loadControl ->
                ExoPlayer.Builder(forPlayer, renderers).setLoadControl(loadControl).build().also { player = it }
            }.also { engine = it }
        }
        instrumentation.setInTouchMode(false)
    }

    @After
    fun closeTheApp() {
        if (::scenario.isInitialized) {
            scenario.onActivity { it.setContent {} }
            scenario.close()
        }
        graph.close()
        connections.close()
        server.close()
        apart.deleteDatabase(DATABASE)
        apart.cacheDir.deleteRecursively()
    }

    @Test(timeout = TEST_MS)
    fun aGuideIsStoredInWhatTheStreamLeavesAndThePictureGoesOn() {
        val guide = addSourceAndGuide()
        show()
        assertEquals("no guide is downloaded as the app opens", null to 1, runBlocking { graph.guideImporter.await().downloadingNow.value } to downloads.get())
        play()
        await("the player keeps all it may") { kept() >= FULL - LEEWAY }
        measure("the stream alone")

        val before = refreshedAt(guide)
        assertEquals(SettingEnd.DONE, runBlocking { graph.sourceManager.refreshGuide(guide, null).await() })
        await("the channel plays again after the download") { streams.get() == 2 && isPlaying() }

        val began = SystemClock.elapsedRealtime()
        val most = watchUntilStored()
        val lasted = SystemClock.elapsedRealtime() - began
        val stored = refreshedAt(guide) > before
        measure("the guide stored")
        Log.i(
            TAG, "guide beside a heavy stream: stored in ${lasted / 1000} s, at most ${most.live / 1024} KB in use, ${most.own / 1024} KB of them out of the stream, " +
                "${most.kept / 1024} KB of stream kept, the picture still for ${most.stillMs} ms at most, ${Runtime.getRuntime().maxMemory() / 1024} KB given by Android",
        )

        assertTrue("the guide is in place", stored)
        assertTrue("beside the stream for $lasted ms", lasted > LEAST_BESIDE_MS)
        assertTrue("the player kept ${most.kept} bytes", most.kept >= FULL - LEEWAY)
        assertTrue("${most.live} bytes in use", most.live < MAX_MEMORY)
        assertTrue("${most.own} bytes out of the stream", most.own < MAX_MEMORY - FULL)
        assertTrue("the picture still for ${most.stillMs} ms", most.stillMs < STILL_MS)
        assertEquals("asked for once more, after the download", 2, streams.get())
        assertEquals("the guide asked for once more", 2, downloads.get())
        assertEquals("connections at once", 1, connections.most())
    }

    /** The most of each at any time, in bytes: what the app uses, what of it is not the stream, and the stream; then the longest without a new picture. */
    private class Most(var live: Long = 0, var own: Long = 0, var kept: Long = 0, var stillMs: Long = 0)

    private fun watchUntilStored(): Most {
        val most = Most()
        var frames = -1L
        var newAt = SystemClock.elapsedRealtime()
        var measuredAt = 0L
        val deadline = newAt + STORED_MS
        while (runBlocking { graph.sourceManager.refreshing.first() }.isNotEmpty()) {
            val now = SystemClock.elapsedRealtime()
            assertTrue("never stored", now < deadline)
            val (state, shown) = onMain { checkNotNull(engine).run { state.value to delivered().frames } }
            assertEquals("the channel plays on", PlaybackState.Playing, state)
            if (shown != frames) newAt = SystemClock.elapsedRealtime()
            frames = shown
            most.stillMs = maxOf(most.stillMs, SystemClock.elapsedRealtime() - newAt)
            if (now - measuredAt >= MEASURE_EVERY_MS) {
                measuredAt = now
                val (live, kept) = measure("storing")
                most.live = maxOf(most.live, live)
                most.kept = maxOf(most.kept, kept)
                most.own = maxOf(most.own, live - kept)
            }
            SystemClock.sleep(POLL_MS)
        }
        return most
    }

    /** What the app uses once what nothing holds is gone, and what of it the player keeps of the stream. */
    private fun measure(what: String): Pair<Long, Long> {
        val runtime = Runtime.getRuntime()
        runtime.gc()
        val live = runtime.totalMemory() - runtime.freeMemory()
        val kept = kept()
        Log.i(TAG, "guide beside a heavy stream, $what: Java ${live / 1024} KB, ${kept / 1024} KB of stream, the rest ${(live - kept) / 1024} KB")
        return live to kept
    }

    private fun kept(): Long = onMain { player?.totalBufferedDuration ?: 0L } * HeavyStream.WIDE_BYTES_PER_SECOND / 1_000

    private fun isPlaying() = onMain { engine?.let { it.state.value == PlaybackState.Playing && it.delivered().frames > 0 } == true }

    private fun refreshedAt(guide: String): Long = runBlocking { checkNotNull(graph.guides.await().get(guide)?.lastRefreshedAt) }

    /** The guide is in place already, a short one: the app downloads by itself, as it opens, one that never was, and no channel waits for it. */
    private fun addSourceAndGuide(): String = runBlocking {
        RenderLevelStore(DeviceSettingStore(graph.database.await(), Clock.System), Dispatchers.IO).saveSetting(RenderSetting.LIGHT)
        assertEquals(RenderLevel.LIGHT, graph.renderLevel())
        assertEquals(FULL, mostKeptOfAStream(MAX_MEMORY, isLight = true))
        val entry = SourceEntry.M3u(connections.url(LIST)).resolve()
        val source = graph.sources.await().add("Fictive", entry.addresses.single(), entry.secrets)
        graph.importer.await().import(source)
        val guides = graph.guides.await()
        guides.add(connections.url(GUIDE)).also {
            guides.link(source, it, GuideOrigin.MANUAL)
            graph.guideImporter.await().import(it)
            assertTrue("a guide in place", guides.hasProgrammes(it))
        }
    }

    private fun show() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario.onActivity { activity -> activity.setContent { InterfaceLanguage("fr") { QorvelTheme { QorvelApp(graph, "") } } } }
        var hasKeys = false
        await("the window with the keys") {
            scenario.onActivity { hasKeys = it.hasWindowFocus() }
            hasKeys
        }
    }

    /** The first channel of the list, pressed again only when nothing came of it: the list may not have the remote yet. */
    private fun play() {
        val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
        while (streams.get() == 0) {
            if (SystemClock.elapsedRealtime() > deadline) throw AssertionError("the channel is never asked for")
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
            val until = SystemClock.elapsedRealtime() + PRESSED_AGAIN_MS
            while (SystemClock.elapsedRealtime() < until && streams.get() == 0) SystemClock.sleep(POLL_MS)
        }
        await("the picture of the channel", ::isPlaying)
    }

    private fun await(what: String, isSo: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
        while (!isSo()) {
            if (SystemClock.elapsedRealtime() > deadline) {
                throw AssertionError("never $what: ${onMain { engine?.run { "${state.value}, ${delivered().frames} pictures" } }}, asked for ${streams.get()} times, the guide ${downloads.get()} times, ${kept()} bytes kept")
            }
            SystemClock.sleep(POLL_MS)
        }
    }

    private fun <T> onMain(read: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(read) }
        return checkNotNull(result).getOrThrow()
    }

    /** [CHANNELS], all of one stream, the first [GUIDED] of them known by the guide. */
    private fun list() = buildString {
        append("#EXTM3U\n")
        for (number in 1..CHANNELS) {
            val id = if (number <= GUIDED) "guided.$number" else "alone.$number"
            append("#EXTINF:-1 tvg-id=\"$id\" group-title=\"Fictive ${(number - 1) / 100 + 1}\",Fictive $number\n${connections.url(HeavyStream.WIDE_PATH)}\n")
        }
    }

    /** A guide of [GUIDE_CHANNELS] over [DAYS], its programmes as long as [minutes] in turn, gzipped as providers serve it, written a line at a time. */
    private fun writeGuide(file: File, minutes: IntArray) {
        file.parentFile?.mkdirs()
        val first = System.currentTimeMillis() / DAY_MS * DAY_MS - DAYS_BEFORE * DAY_MS
        val end = first + DAYS * DAY_MS
        val clock = SimpleDateFormat("yyyyMMddHHmmss", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val ids = (1..GUIDE_CHANNELS).map { if (it <= GUIDED) "guided.$it" else "elsewhere.$it" }
        GZIPOutputStream(file.outputStream()).bufferedWriter().use { out ->
            out.append("<tv>\n")
            ids.forEach { out.append("<channel id=\"$it\"><display-name>Name of $it</display-name></channel>\n") }
            ids.forEachIndexed { channel, id ->
                var at = first
                var index = channel
                while (at < end) {
                    val stop = minOf(at + minutes[index % minutes.size] * 60_000L, end)
                    out.append("<programme start=\"${clock.format(at)} +0000\" stop=\"${clock.format(stop)} +0000\" channel=\"$id\"><title lang=\"fr\">Programme $index</title>")
                    out.append("<desc lang=\"fr\">A fictive programme, number $index of $id: what it is about, told in a few words that run as long as those of a provider.</desc>")
                    out.append("<category lang=\"fr\">Fictive</category></programme>\n")
                    at = stop
                    index++
                }
            }
            out.append("</tv>\n")
        }
    }

    private class Contents(private val file: File) : MockResponseBody {
        override val contentLength = file.length()

        override fun writeTo(sink: BufferedSink) {
            file.source().use { sink.writeAll(it) }
        }
    }

    /** Beside the app that runs already, which keeps its files. */
    private class Apart(app: Context) : ContextWrapper(app) {
        override fun getApplicationContext(): Context = this
        override fun getCacheDir(): File = File(super.getCacheDir(), "guide-beside-stream").apply { mkdirs() }
    }

    private object NoTasks : RefreshTasks {
        override suspend fun all(): Map<String, RefreshTask> = emptyMap()
        override suspend fun plan(sourceId: String, interval: Duration, at: Instant) = Unit
        override suspend fun cancel(sourceId: String) = Unit
    }

    private companion object {
        const val TAG = "QorvelBench"
        const val LOOPBACK = "127.0.0.1"
        const val DATABASE = "guide-beside-stream.db"
        const val LIST = "/list.m3u"
        const val GUIDE = "/guide.xml.gz"

        const val MIB = 1024L * 1024

        /** What the app may take on the smallest devices, and what the player then keeps of a stream. */
        const val MAX_MEMORY = 128 * MIB
        const val FULL = 48 * MIB

        /** The player stops a little before what it may keep, and asks for more a little after. */
        const val LEEWAY = 4 * MIB

        const val CHANNELS = 1_000
        const val GUIDED = 160
        const val GUIDE_CHANNELS = 1_000
        const val DAYS = 7
        const val DAYS_BEFORE = 3
        const val DAY_MS = 86_400_000L

        /** How long the programmes last, in turn: some 26 a day. */
        val MINUTES = intArrayOf(30, 60, 60, 90, 45, 30, 120, 60)

        val WHOLE_DAY = intArrayOf(24 * 60)

        /** Longer than the player takes to be full again: nothing would be measured otherwise. */
        const val LEAST_BESIDE_MS = 30_000L
        const val MEASURE_EVERY_MS = 3_000L

        /** A picture that stops this long is seen to. */
        const val STILL_MS = 2_000L
        const val POLL_MS = 100L
        const val PRESSED_AGAIN_MS = 5_000L
        const val TIMEOUT_MS = 60_000L
        const val STORED_MS = 300_000L
        const val TEST_MS = 480_000L
    }
}
