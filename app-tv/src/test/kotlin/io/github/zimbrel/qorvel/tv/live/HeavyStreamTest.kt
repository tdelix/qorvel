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
import mockwebserver3.MockWebServer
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

    @Before
    fun serve() {
        server.dispatcher = HeavyStream.dispatcher()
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
        val graph = app.start()
        runBlocking {
            RenderLevelStore(DeviceSettingStore(graph.database.await(), graph.clock), Dispatchers.IO).saveSetting(RenderSetting.LIGHT)
            graph.beforePlaying()
        }
        assertEquals(RenderLevel.LIGHT, graph.lastRenderLevel)
        engine = graph.liveEngine(ApplicationProvider.getApplicationContext(), maxMemory = maxMemory) { context, _, loadControl ->
            players.create(context, loadControl).also { player = it }
        }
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
