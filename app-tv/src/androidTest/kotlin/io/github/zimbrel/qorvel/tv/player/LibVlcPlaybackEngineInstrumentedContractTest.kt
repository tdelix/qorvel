package io.github.zimbrel.qorvel.tv.player

import android.util.Log
import android.view.Surface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.zimbrel.qorvel.tv.player.libvlc.LibVlcPlaybackEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The production libVLC engine passes the contract suite on API 24, with a real surface, called on the main thread. */
@RunWith(AndroidJUnit4::class)
class LibVlcPlaybackEngineInstrumentedContractTest : PlaybackEngineContract<Surface>() {
    override fun harness(): PlaybackEngineHarness<Surface> = DeviceLibVlcHarness()

    /**
     * Over HTTP, libVLC says that it can move in a TS file and not how long it is: there is no place in it to go to, whatever its server
     * gives. It plays on.
     */
    @Test
    fun aTsMovieHasNoLengthAndCannotBeMovedIn() {
        prepareAndPlay((harness as DeviceLibVlcHarness).streams.broadcastMovie)
        val from = harness.onEngine { engine.positionMs }
        harness.awaitUntil("further on") { engine.positionMs >= from + PLAYED_MS }
        harness.onEngine {
            assertNull(engine.durationMs)
            assertEquals(false, engine.isSeekable)
            engine.seekTo(0)
            assertTrue("at ${engine.positionMs}", engine.positionMs >= from + PLAYED_MS)
            assertEquals(PlaybackState.Playing, engine.state.value)
        }
    }

    private companion object {
        /** Long enough for a length to be told: that of a file which has one comes before its first picture. */
        const val PLAYED_MS = 1_500L
    }
}

/** As the Media3 one, with the other engine. */
internal class DeviceLibVlcHarness(private val media3: DeviceMedia3Harness = DeviceMedia3Harness()) : PlaybackEngineHarness<Surface> by media3 {
    val streams: LocalStreamServer get() = media3.streams

    // libVLC does not start an HLS stream at its `:start-time` (it reads the first segment), and the test stream is one.
    override val isStartHonored: Boolean = false

    override fun newEngine(): PlaybackEngine<Surface> {
        Log.i("QorvelContract", "a libVLC engine begins with ${Thread.getAllStackTraces().keys.count { it.name == "vlc-engine" }} vlc-engine threads alive")
        return LibVlcPlaybackEngine(InstrumentationRegistry.getInstrumentation().targetContext, media3.okHttp, DeviceMedia3Harness.DEFAULT_USER_AGENT)
    }
}
