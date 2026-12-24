package io.github.zimbrel.qorvel.tv.player

import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.zimbrel.qorvel.tv.player.libvlc.LibVlcDiagnosis
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * For a measure alone, never merged: which part of libVLC keeps its stop from returning on Android 14. The variant expected not to hang goes
 * first, as an engine that hangs keeps its threads and its decoder. Each round has its own engine and its own surface.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class LibVlcStopDiagnosisInstrumentedTest {
    private val harness = DeviceLibVlcHarness()

    @After
    fun tearDown() {
        LibVlcDiagnosis.options = emptyList()
        harness.close()
    }

    /** Without libVLC: a wait for an output that a flush is to end, then one that begins just after the flush. */
    @Test
    fun aFlushEndsTheWaitForAnOutput() {
        val held = (1..FLUSHES).count { !isWaitEnded(waitsFirst = true) }
        val heldAfter = !isWaitEnded(waitsFirst = false)
        Log.i("QorvelBench", "diagnosis, bare decoder: $held of $FLUSHES waits not ended by the flush; one begun after it held: $heldAfter")
        assertEquals("waits not ended by the flush", 0, held)
    }

    private fun isWaitEnded(waitsFirst: Boolean): Boolean {
        val codec = MediaCodec.createDecoderByType("video/avc")
        codec.configure(MediaFormat.createVideoFormat("video/avc", 320, 240), null, null, 0)
        codec.start()
        val ended = CountDownLatch(1)
        val wait = {
            thread(isDaemon = true) {
                try {
                    codec.dequeueOutputBuffer(MediaCodec.BufferInfo(), -1)
                } catch (_: IllegalStateException) {
                    // As it ends when the decoder is flushed or released.
                }
                ended.countDown()
            }
        }
        if (waitsFirst) wait()
        SystemClock.sleep(20)
        codec.flush()
        // As libVLC has it: the decoder is started by its next input alone, a wait may begin before.
        if (!waitsFirst) wait()
        val isEnded = ended.await(HELD_MS, TimeUnit.MILLISECONDS)
        codec.release()
        return isEnded
    }

    /** The decoders of libVLC itself, MediaCodec left out. */
    @Test
    fun bWithTheDecodersOfLibVlc() = assertStops("its own decoders", listOf(":codec=all"))

    @Test
    fun cAsTheAppPlays() = assertStops("as the app", emptyList())

    private fun assertStops(what: String, options: List<String>) {
        LibVlcDiagnosis.options = options
        var held = 0
        var unseen = 0
        repeat(ROUNDS) { round ->
            when (stops(round)) {
                null -> unseen++
                false -> held++
                true -> Unit
            }
        }
        Log.i("QorvelBench", "diagnosis, $what: $held of $ROUNDS stops never returned, $unseen without a picture")
        assertEquals("stops that never returned, $unseen without a picture", 0, held)
    }

    /** Whether the stop returned; null when nothing played. */
    private fun stops(round: Int): Boolean? {
        val texture = SurfaceTexture(0)
        val surface = Surface(texture)
        val engine = harness.onEngine { harness.newEngine() }
        harness.onEngine {
            engine.setSurface(surface)
            engine.prepare(harness.playable)
            engine.play()
        }
        val played = runCatching {
            harness.awaitUntil("a picture") { engine.state.value == PlaybackState.Playing && engine.videoSize.value != null }
        }.isSuccess
        // Stopped at another moment each time.
        SystemClock.sleep(round % 10 * 20L)
        val closed = CountDownLatch(1)
        harness.onEngine {
            engine.stop()
            (engine as FreesSurfaceLater).whenSurfaceFree(closed::countDown)
        }
        val isClosed = closed.await(HELD_MS, TimeUnit.MILLISECONDS)
        harness.onEngine { engine.release() }
        // What still holds the surface keeps it.
        if (isClosed) {
            surface.release()
            texture.release()
        }
        return if (played) isClosed else null
    }

    private companion object {
        const val FLUSHES = 50
        const val ROUNDS = 60

        /** Longer than any stop that returns. */
        const val HELD_MS = 5_000L
    }
}
