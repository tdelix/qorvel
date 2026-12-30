package io.github.zimbrel.qorvel.tv.player.media3

import android.graphics.SurfaceTexture
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.test.utils.robolectric.RobolectricUtil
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
 * The Media3 engine passes the contract suite on the local streams, under Robolectric. Media3's
 * test player brings fake renderers: this proves the engine's states, tracks and errors, not the device's
 * decoders, which Media3PlaybackEngineInstrumentedContractTest proves on API 24.
 */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class Media3PlaybackEngineContractTest : PlaybackEngineContract<Surface>() {
    override fun harness(): PlaybackEngineHarness<Surface> = RobolectricMedia3Harness()

    private class RobolectricMedia3Harness : PlaybackEngineHarness<Surface> {
        private val streams = LocalStreamServer()
        private val players = RealPacePlayers()
        private val okHttp = OkHttpClient()
        private val texture = SurfaceTexture(0)
        private val surface = Surface(texture)

        override val playable: PlaybackItem get() = streams.playable
        override val otherPlayable: PlaybackItem get() = streams.otherPlayable
        override val subtitled: PlaybackItem get() = streams.subtitled
        override val lostMidway: PlaybackItem get() = streams.lostMidway
        override val movie: PlaybackItem get() = streams.movie
        override val wholeMovie: PlaybackItem get() = streams.wholeMovie
        override val unreachable: PlaybackItem get() = streams.unreachable

        override fun newEngine(): PlaybackEngine<Surface> = Media3PlaybackEngine(
            context = ApplicationProvider.getApplicationContext(),
            okHttp = okHttp,
            defaultUserAgent = "QorveL-test",
            playerFactory = { players.createWithText(it) },
        )

        override fun surface(): Surface = surface

        override fun <T> onEngine(action: () -> T): T = action()

        override fun awaitUntil(what: String, condition: () -> Boolean) {
            try {
                RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { condition() }
            } catch (e: java.util.concurrent.TimeoutException) {
                throw AssertionError("not reached within $TIMEOUT_MS ms: $what", e)
            }
        }

        override fun lastRequested(): PlaybackItem? = streams.lastRequested()

        override fun timesRequested(item: PlaybackItem): Int = streams.timesRequested(item)

        override fun requestedPaths(): List<String> = streams.paths()

        override fun close() {
            players.close()
            streams.close()
            okHttp.dispatcher.executorService.shutdown()
            okHttp.connectionPool.evictAll()
            surface.release()
            texture.release()
        }
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
