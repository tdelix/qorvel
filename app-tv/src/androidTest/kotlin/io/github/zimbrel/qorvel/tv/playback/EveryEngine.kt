package io.github.zimbrel.qorvel.tv.playback

import android.content.Context
import android.view.Surface
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.StreamGate
import io.github.zimbrel.qorvel.tv.player.SwitchingEngine
import io.github.zimbrel.qorvel.tv.player.libvlc.LibVlcPlaybackEngine
import io.github.zimbrel.qorvel.tv.player.media3.Media3PlaybackEngine
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okio.BufferedSink
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** What a test of playback is run with, once each. */
internal val EVERY_ENGINE = listOf(EngineChoice.MEDIA3, EngineChoice.LIBVLC)

/** Both production engines as the live screen has them: the item says which reads it. */
internal fun everyEngine(context: Context, okHttp: OkHttpClient = OkHttpClient(), gate: StreamGate = StreamGate()): PlaybackEngine<Surface> =
    SwitchingEngine(Media3PlaybackEngine(context, okHttp, USER_AGENT, gate)) { LibVlcPlaybackEngine(context, okHttp, USER_AGENT, gate) }

/** The TS test streams as a live, which does not end: each, then nothing more on a connection that stays open until the server closes. */
internal class EndlessStreams : Dispatcher() {
    private val streams = TestStreams.dispatcher()
    private val over = CountDownLatch(1)

    override fun dispatch(request: RecordedRequest): MockResponse = streams.dispatch(request).run {
        // The playlists and the segments of an HLS one, in a directory of their own, are read whole.
        if (request.url.pathSegments.size == 2) newBuilder().body(Endless(checkNotNull(body))).build() else this
    }

    override fun close() = over.countDown()

    private inner class Endless(private val stream: MockResponseBody) : MockResponseBody {
        override val contentLength = -1L

        override fun writeTo(sink: BufferedSink) {
            stream.writeTo(sink)
            sink.flush()
            over.await(LONGEST_S, TimeUnit.SECONDS)
        }
    }
}

/** Longer than any test. */
private const val LONGEST_S = 80L
private const val USER_AGENT = "QorveL-test/0"
