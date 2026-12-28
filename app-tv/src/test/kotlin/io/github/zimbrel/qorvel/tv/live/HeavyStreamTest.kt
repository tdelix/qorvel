package io.github.zimbrel.qorvel.tv.live

import android.os.Looper
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.device.RenderLevelStore
import io.github.zimbrel.qorvel.core.device.RenderSetting
import io.github.zimbrel.qorvel.teststreams.HeavyStream
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.media3.RealPacePlayers
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * A stream that fills what a light device keeps long before 50 s of it are there, read by the player of the app at the pace of real time:
 * its network, its extractor and its memory are real, only the decoders are not.
 */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class HeavyStreamTest {

    @get:Rule
    val app = SourceTestApp()

    private val server = MockWebServer()
    private val players = RealPacePlayers()
    private lateinit var connections: WatchedConnections
    private lateinit var player: ExoPlayer
    private lateinit var engine: PlaybackEngine<Surface>

    /** The most the player kept ahead at any time, in bytes. */
    private var most = 0L

    /** The segments asked for of a picture that comes without its sound. */
    private val pictures = AtomicInteger()

    @Before
    fun serve() {
        val streams = HeavyStream.dispatcher()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                if (path.startsWith(HeavyStream.PICTURE_SEGMENTS) && path.endsWith(".ts")) pictures.incrementAndGet()
                return streams.dispatch(request)
            }
        }
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        connections = WatchedConnections(server.port)
    }

    @After
    fun tearDown() {
        players.close()
        connections.close()
        server.close()
    }

    @Test
    fun aLightDevicePlaysOnThroughAStreamThatFillsItsMemory() = playsOn(maxMemory = 256 * MIB, full = 64 * MIB)

    @Test
    fun aDeviceThatGivesTheAppLittleMemoryKeepsLessAndPlaysOn() = playsOn(maxMemory = 128 * MIB, full = 48 * MIB)

    /** A segment is loaded whole: one more on top of what the player may keep would take the memory the app needs for itself. */
    @Test
    fun aStreamInSegmentsLeavesRoomForTheOneThatComes() {
        assertEquals("a segment, in MiB", 16, HeavyStream.SEGMENT_SECONDS * HeavyStream.BYTES_PER_SECOND / MIB)
        // Three of them, and not a fourth.
        playsOn(maxMemory = 132 * MIB, full = 48 * MIB, allowed = 52 * MIB, HeavyStream.PLAYLIST_PATH)
    }

    /**
     * The stream fills [full] bytes where the app may take [maxMemory], then starts, and plays past them, the player never keeping more
     * than the [allowed] ones.
     */
    private fun playsOn(maxMemory: Long, full: Long, allowed: Long = full, path: String = HeavyStream.PATH) {
        makeEngine(maxMemory)
        try {
            engine.prepare(PlaybackItem(connections.url(path)))
            // Full before it plays: nothing more comes then to let it start.
            runUntil("what is kept is full") { kept() >= full - LEEWAY_BYTES }

            // Past all that was kept then, only what was loaded since can play.
            val loadedTo = engine.positionMs + player.totalBufferedDuration
            engine.play()
            runUntil("it starts") { engine.positionMs > 0 && engine.state.value == PlaybackState.Playing }
            runUntil("it plays on") { engine.positionMs > loadedTo + 1_000 && engine.state.value == PlaybackState.Playing }

            assertTrue("kept ${most / MIB} MiB", most <= allowed + LEEWAY_BYTES)
            assertTrue("${engine.delivered().bytes / MIB} MiB came", engine.delivered().bytes > full)
            if (path == HeavyStream.PATH) assertEquals("connections opened", 1, connections.openedSoFar())
            assertEquals("streams open at once, as the server saw them", 1, connections.most())
        } finally {
            engine.release()
        }
    }

    /**
     * The first segment of the picture alone is three times what the player may keep, and there before the sound of its first seconds: were
     * none of it asked for because the memory is full, neither would ever play. The next one still waits.
     */
    @Test
    fun aSoundOfItsOwnStillComesWhenThePictureTookAllTheRoom() {
        makeEngine(maxMemory = 96 * MIB)
        val segment = HeavyStream.PICTURE_SEGMENT_SECONDS * HeavyStream.BYTES_PER_SECOND.toLong()
        assertEquals("a segment of the picture, in MiB", 48, segment / MIB)
        try {
            engine.prepare(PlaybackItem(connections.url(HeavyStream.SPLIT_PATH)))
            runUntil("the picture is there") { engine.delivered().bytes >= segment }
            engine.play()
            runUntil("it starts") { engine.positionMs > 0 && engine.state.value == PlaybackState.Playing }

            var stopped = 0
            var ahead = 0L
            runUntil("it plays past the first segment of the picture") {
                if (engine.state.value != PlaybackState.Playing) stopped++
                ahead = maxOf(ahead, pictures.get() * segment - engine.positionMs * HeavyStream.BYTES_PER_SECOND / 1_000)
                engine.positionMs > (HeavyStream.PICTURE_SEGMENT_SECONDS + 1) * 1_000
            }
            assertEquals("the times it was seen waiting for more", 0, stopped)
            // The seconds ahead below which the next one is asked for, and one of sound under way.
            assertTrue("${ahead / MIB} MiB of picture", ahead <= segment + 4 * HeavyStream.BYTES_PER_SECOND + LEEWAY_BYTES)
        } finally {
            engine.release()
        }
    }

    /** The engine of the app on a light device, where it may take [maxMemory]. */
    private fun makeEngine(maxMemory: Long) {
        val graph = app.start()
        // No screen is there to ask who watches, and nothing plays until it is known.
        graph.who.answered()
        runBlocking {
            RenderLevelStore(DeviceSettingStore(graph.database.await(), graph.clock), Dispatchers.IO).saveSetting(RenderSetting.LIGHT)
            graph.beforePlaying()
        }
        assertEquals(RenderLevel.LIGHT, graph.lastRenderLevel)
        engine = graph.liveEngine(ApplicationProvider.getApplicationContext(), maxMemory = maxMemory) { context, _, loadControl ->
            players.create(context, loadControl).also { player = it }
        }
    }

    private fun kept(): Long = player.totalBufferedDuration * HeavyStream.BYTES_PER_SECOND / 1_000

    /** Runs the main looper at the pace of real time until [done], no longer once the stream failed. */
    private fun runUntil(what: String, done: () -> Boolean) {
        val until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MS)
        while (true) {
            shadowOf(Looper.getMainLooper()).idleFor(TICK_MS, TimeUnit.MILLISECONDS)
            most = maxOf(most, kept())
            if (done()) return
            val state = engine.state.value
            check(state !is PlaybackState.Failed) { "$what: $state, ${player.playerError?.errorCodeName}" }
            check(System.nanoTime() < until) { "$what: not in $TIMEOUT_MS ms, $state at ${player.currentPosition} ms, ${kept() / MIB} MiB kept" }
            Thread.sleep(TICK_MS)
        }
    }

    private companion object {
        const val MIB = 1024 * 1024L

        /** Half a second of the stream either way: the player looks at what it keeps once a mebibyte, and tells it by the time it lasts. */
        const val LEEWAY_BYTES = 4 * MIB
        const val TICK_MS = 5L

        /** For each step; the whole takes some ten seconds. */
        const val TIMEOUT_MS = 30_000L
    }
}
