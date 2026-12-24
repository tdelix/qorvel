package io.github.zimbrel.qorvel.tv.player

import android.graphics.SurfaceTexture
import android.os.SystemClock
import android.view.Surface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.zimbrel.qorvel.tv.player.media3.Media3PlaybackEngine
import okhttp3.OkHttpClient
import org.junit.runner.RunWith

/**
 * The production Media3 engine passes the contract suite on API 24, with the emulator's own decoders and
 * a real surface. The engine is called on the main thread, as the screen calls it.
 */
@RunWith(AndroidJUnit4::class)
class Media3PlaybackEngineInstrumentedContractTest : PlaybackEngineContract<Surface>() {
    override fun harness(): PlaybackEngineHarness<Surface> = DeviceMedia3Harness()
}

/** Media3 on the device: the local streams, the main thread, real time. Shared with PlaybackHeadersInstrumentedTest and the libVLC engine. */
internal class DeviceMedia3Harness : PlaybackEngineHarness<Surface> {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    val streams = LocalStreamServer()
    val okHttp = OkHttpClient()
    private val texture = SurfaceTexture(0)
    private val surface = Surface(texture)

    override val playable: PlaybackItem get() = streams.playable
    override val otherPlayable: PlaybackItem get() = streams.otherPlayable
    override val subtitled: PlaybackItem get() = streams.subtitled
    override val lostMidway: PlaybackItem get() = streams.lostMidway
    override val movie: PlaybackItem get() = streams.movie
    override val wholeMovie: PlaybackItem get() = streams.wholeMovie
    override val unreachable: PlaybackItem get() = streams.unreachable

    override fun newEngine(): PlaybackEngine<Surface> =
        Media3PlaybackEngine(instrumentation.targetContext, okHttp, DEFAULT_USER_AGENT)

    override fun surface(): Surface = surface

    override fun <T> onEngine(action: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(action) }
        return checkNotNull(result).getOrThrow()
    }

    override fun awaitUntil(what: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
        while (!onEngine(condition)) {
            if (SystemClock.elapsedRealtime() > deadline) throw AssertionError("not reached within $TIMEOUT_MS ms: $what\n${threadsOfVlc()}\n${NativeDump.once(what)}")
            SystemClock.sleep(POLL_MS)
        }
    }

    override fun lastRequested(): PlaybackItem? = streams.lastRequested()

    override fun timesRequested(item: PlaybackItem): Int = streams.timesRequested(item)

    override fun requestedPaths(): List<String> = streams.paths()

    override fun close() {
        streams.close()
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
        surface.release()
        texture.release()
    }

    companion object {
        /** The threads of libVLC that are still there, each with the top of its stack: what a test that waits for the engine to let go finds. */
        fun threadsOfVlc(): String = Thread.getAllStackTraces().filter { it.key.name.startsWith("vlc-") }.entries
            .joinToString("\n") { (thread, stack) -> "${thread.name} ${thread.state}: ${stack.take(8).joinToString(" < ")}" }.ifEmpty { "no vlc thread" }

        const val DEFAULT_USER_AGENT = "QorveL-test/0"
        const val TIMEOUT_MS = 20_000L
        const val POLL_MS = 50L
    }
}
