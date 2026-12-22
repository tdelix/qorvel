package io.github.zimbrel.qorvel.tv.playback

import android.graphics.SurfaceTexture
import android.view.Surface
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.zimbrel.qorvel.teststreams.TestStream
import io.github.zimbrel.qorvel.teststreams.TestStreams
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Plays the generated test streams end to end on the API 24 emulator: served over plain
 * HTTP from this process, decoded by the device's own codecs, first frame rendered to a surface.
 */
@RunWith(AndroidJUnit4::class)
class LocalStreamPlaybackInstrumentedTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val server = MockWebServer()
    private val surfaceTexture = SurfaceTexture(0)
    private val surface = Surface(surfaceTexture)

    @Before
    fun setUp() {
        server.dispatcher = TestStreams.dispatcher()
        server.start(InetAddress.getByName(LOOPBACK), 0)
    }

    @After
    fun tearDown() {
        server.close()
        surface.release()
        surfaceTexture.release()
    }

    @Test
    fun everyLocalStreamRendersItsFirstFrame() {
        val streams = TestStreams.all
        assertTrue("no test stream", streams.size >= 4)
        streams.forEach { stream ->
            val result = play(stream)
            assertNull("${stream.name}: ${result.error}", result.error)
            assertTrue("${stream.name}: no first frame within $TIMEOUT_SECONDS s", result.firstFrame)
        }
    }

    @Test
    fun tsAndHlsStreamsExposeFrenchAndEnglishAudio() {
        listOf(TestStreams.ts.first(), TestStreams.hls.first()).forEach { stream ->
            val result = play(stream)
            assertNull("${stream.name}: ${result.error}", result.error)
            val tracks = checkNotNull(result.tracks) { "${stream.name}: no tracks within $TIMEOUT_SECONDS s" }
            val languages = tracks.groups
                .filter { it.type == C.TRACK_TYPE_AUDIO }
                .map { it.getTrackFormat(0).language }
            assertEquals("${stream.name}: audio groups $languages", 2, languages.size)
            assertEquals("${stream.name}: audio groups $languages", setOf("fr", "en"), languages.toSet())
        }
    }

    private class Result(val firstFrame: Boolean, val error: String?, val tracks: Tracks?)

    /** Plays [stream] until its first rendered frame (or an error, or the timeout), then releases the player. */
    private fun play(stream: TestStream): Result {
        val firstFrame = CountDownLatch(1)
        val error = AtomicReference<String?>()
        val tracks = AtomicReference<Tracks?>()
        // Built here, off the main thread, from the literal address: MockWebServer.url() resolves the
        // host name in reverse, which StrictMode rejects on the main thread (NetworkOnMainThreadException).
        val uri = "http://$LOOPBACK:${server.port}${stream.path}"
        lateinit var player: ExoPlayer
        instrumentation.runOnMainSync {
            player = ExoPlayer.Builder(instrumentation.targetContext).build()
            player.addListener(object : Player.Listener {
                override fun onRenderedFirstFrame() = firstFrame.countDown()
                override fun onTracksChanged(changed: Tracks) {
                    if (!changed.isEmpty) tracks.set(changed)
                }
                override fun onPlayerError(e: PlaybackException) {
                    error.set(e.errorCodeName)
                    firstFrame.countDown()
                }
            })
            player.setVideoSurface(surface)
            player.volume = 0f
            player.setMediaItem(MediaItem.fromUri(uri))
            player.playWhenReady = true
            player.prepare()
        }
        val rendered = firstFrame.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        instrumentation.runOnMainSync { player.release() }
        return Result(rendered && error.get() == null, error.get(), tracks.get())
    }

    private companion object {
        const val TIMEOUT_SECONDS = 20L
        const val LOOPBACK = "127.0.0.1"
    }
}
