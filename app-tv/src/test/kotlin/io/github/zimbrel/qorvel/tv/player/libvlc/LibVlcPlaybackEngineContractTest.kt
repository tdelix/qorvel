package io.github.zimbrel.qorvel.tv.player.libvlc

import android.graphics.SurfaceTexture
import android.view.Surface
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.tv.player.LocalStreamServer
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackEngineContract
import io.github.zimbrel.qorvel.tv.player.PlaybackEngineHarness
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import okhttp3.OkHttpClient
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The libVLC engine passes the contract suite on the local streams, its native code replaced: this proves the engine's states, choices of
 * tracks, network and errors. LibVlcPlaybackEngineInstrumentedContractTest proves libVLC itself on API 24.
 */
@RunWith(RobolectricTestRunner::class)
class LibVlcPlaybackEngineContractTest : PlaybackEngineContract<Surface>() {
    override fun harness(): PlaybackEngineHarness<Surface> = Harness()

    private class Harness : PlaybackEngineHarness<Surface> {
        private val streams = LocalStreamServer()
        private val okHttp = OkHttpClient()
        private val texture = SurfaceTexture(0)
        private val surface = Surface(texture)

        override val playable: PlaybackItem get() = streams.playable
        override val otherPlayable: PlaybackItem get() = streams.otherPlayable
        override val subtitled: PlaybackItem get() = streams.subtitled
        override val unreachable: PlaybackItem get() = streams.unreachable

        override fun newEngine(): PlaybackEngine<Surface> =
            LibVlcPlaybackEngine(ApplicationProvider.getApplicationContext(), okHttp, "QorveL-test/0") { listener ->
                FakeVlcCore(listener).apply { subtitled = { streams.lastRequested() == streams.subtitled } }
            }

        override fun surface(): Surface = surface

        override fun <T> onEngine(action: () -> T): T = action()

        override fun awaitUntil(what: String, condition: () -> Boolean) = awaitOnMain(what, condition)

        override fun lastRequested(): PlaybackItem? = streams.lastRequested()

        override fun close() {
            streams.close()
            okHttp.dispatcher.executorService.shutdown()
            surface.release()
            texture.release()
        }
    }
}
