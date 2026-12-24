package io.github.zimbrel.qorvel.tv.live

import android.os.Looper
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

    /** The stream starts, fills the [full] bytes the player may keep where the app may take [maxMemory], and plays past them. */
    private fun playsOn(maxMemory: Long, full: Long) {
        val graph = app.start()
        runBlocking {
            RenderLevelStore(DeviceSettingStore(graph.database.await(), graph.clock), Dispatchers.IO).saveSetting(RenderSetting.LIGHT)
            graph.beforePlaying()
        }
        assertEquals(RenderLevel.LIGHT, graph.lastRenderLevel)
        val engine = graph.liveEngine(ApplicationProvider.getApplicationContext(), maxMemory = maxMemory) { context, _, loadControl ->
            players.create(context, loadControl).also { player = it }
        }
        try {
            engine.prepare(PlaybackItem(connections.url(HeavyStream.PATH)))
            engine.play()
            runUntil("it starts") { engine.positionMs > 0 }
            runUntil("what is kept is full") { kept() >= full - LEEWAY_BYTES }

            // Past all that was kept then, only what was loaded since can play.
            val loadedTo = engine.positionMs + player.totalBufferedDuration
            runUntil("it plays on") { engine.positionMs > loadedTo + 1_000 }

            assertEquals(PlaybackState.Playing, engine.state.value)
            assertTrue("kept ${most / MIB} MiB", most <= full + LEEWAY_BYTES)
            assertTrue("${engine.delivered().bytes / MIB} MiB came", engine.delivered().bytes > full)
            assertEquals("connections opened", 1, connections.openedSoFar())
            assertEquals("streams open at once, as the server saw them", 1, connections.most())
        } finally {
            engine.release()
        }
    }

    private fun kept(): Long = player.totalBufferedDuration * HeavyStream.BYTES_PER_SECOND / 1_000

    /** Runs the main looper at the pace of real time until [done]. */
    private fun runUntil(what: String, done: () -> Boolean) {
        val until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MS)
        while (true) {
            shadowOf(Looper.getMainLooper()).idleFor(TICK_MS, TimeUnit.MILLISECONDS)
            most = maxOf(most, kept())
            if (done()) return
            check(System.nanoTime() < until) { "$what: not in $TIMEOUT_MS ms, at ${player.currentPosition} ms, ${kept() / MIB} MiB kept, ${player.playerError?.errorCodeName}" }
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
