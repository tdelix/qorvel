package io.github.zimbrel.qorvel.tv.player

import android.view.Surface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.zimbrel.qorvel.tv.player.libvlc.LibVlcPlaybackEngine
import org.junit.runner.RunWith

/** The production libVLC engine passes the contract suite on API 24, with a real surface, called on the main thread. */
@RunWith(AndroidJUnit4::class)
class LibVlcPlaybackEngineInstrumentedContractTest : PlaybackEngineContract<Surface>() {
    override fun harness(): PlaybackEngineHarness<Surface> = DeviceLibVlcHarness()
}

/** As the Media3 one, with the other engine. */
internal class DeviceLibVlcHarness(private val media3: DeviceMedia3Harness = DeviceMedia3Harness()) : PlaybackEngineHarness<Surface> by media3 {
    val streams: LocalStreamServer get() = media3.streams

    // libVLC does not start an HLS stream at its `:start-time` (it reads the first segment): the test stream is one, and the local server
    // does not serve byte ranges to try a file. What a film from a real server does is for the Shield.
    override val isStartHonored: Boolean = false

    override fun newEngine(): PlaybackEngine<Surface> =
        LibVlcPlaybackEngine(InstrumentationRegistry.getInstrumentation().targetContext, media3.okHttp, DeviceMedia3Harness.DEFAULT_USER_AGENT)
}
