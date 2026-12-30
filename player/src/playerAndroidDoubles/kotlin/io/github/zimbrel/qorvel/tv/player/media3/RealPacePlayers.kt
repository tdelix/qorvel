package io.github.zimbrel.qorvel.tv.player.media3

import android.content.Context
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.text.TextRenderer
import androidx.media3.test.utils.FakeAudioRenderer
import androidx.media3.test.utils.FakeVideoRenderer
import androidx.media3.test.utils.FakeClock
import androidx.media3.test.utils.TestExoPlayerBuilder
import kotlin.concurrent.thread

/**
 * Media3's test players, with its fake renderers, on a clock that keeps the pace of real time. Their default
 * clock jumps to the next message as soon as the player waits: against a real HTTP server, ten minutes of it
 * pass in some tens of milliseconds, and a load that is merely slow ends as "stuck buffering" (an error)
 * before its bytes arrive. [close] after the players are released.
 */
@OptIn(UnstableApi::class)
internal class RealPacePlayers : AutoCloseable {
    private val clock = FakeClock.Builder().setBootTimeMs(SystemClock.elapsedRealtime()).setIsAutoAdvancing(false).build()

    private val pace = thread(name = "real-pace-clock", isDaemon = true) {
        var last = System.nanoTime()
        try {
            while (true) {
                Thread.sleep(TICK_MS)
                val elapsedMs = (System.nanoTime() - last) / NANOS_PER_MS
                last += elapsedMs * NANOS_PER_MS
                clock.advanceTime(elapsedMs)
            }
        } catch (_: InterruptedException) {
            // Closed.
        }
    }

    fun create(context: Context, vararg renderers: Renderer): ExoPlayer =
        TestExoPlayerBuilder(context).setClock(clock).apply { if (renderers.isNotEmpty()) setRenderers(*renderers) }.build()

    /** The same, that loads as [loadControl] says. */
    fun create(context: Context, loadControl: LoadControl): ExoPlayer = TestExoPlayerBuilder(context).setClock(clock).setLoadControl(loadControl).build()

    /** The same with [factory]'s renderers, which take real ones to a real decoder or to its shadow. */
    fun create(context: Context, factory: RenderersFactory): ExoPlayer =
        TestExoPlayerBuilder(context).setClock(clock).setRenderersFactory(factory).build()

    /** The fake sound and picture of the test player, and the subtitles, which it has no renderer for. */
    fun createWithText(context: Context): ExoPlayer = create(
        context,
        RenderersFactory { handler, video, audio, text, _ ->
            val events = clock.createHandler(handler.looper, null)
            arrayOf(FakeVideoRenderer(events, video), FakeAudioRenderer(events, audio), TextRenderer(text, handler.looper))
        },
    )

    override fun close() {
        pace.interrupt()
        pace.join()
    }

    private companion object {
        const val TICK_MS = 5L
        const val NANOS_PER_MS = 1_000_000L
    }
}
