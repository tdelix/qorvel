package io.github.zimbrel.qorvel.tv.player.mpv

import com.sun.jna.NativeLibrary
import io.github.zimbrel.qorvel.tv.player.PictureOutput
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.teststreams.TestStream
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.Assume
import org.junit.BeforeClass

/** What the server of the streams sees of the engine: one connection at a time, within a list and from one stream to the next. */
abstract class MpvConnectionsTest {
    internal abstract val harness: MpvHarness
    private val paths = CopyOnWriteArrayList<String>()

    /**
     * Slow to begin what it is asked, then to give it: a segment has to last longer than the relay spaces its requests, or two asked for at once
     * would come one after the other all the same.
     */
    private val server = MockWebServer().apply {
        val streams = TestStreams.dispatcher()
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                paths += request.url.encodedPath
                return streams.dispatch(request).newBuilder().bodyDelay(100, TimeUnit.MILLISECONDS).throttleBody(8 * 1024, 250, TimeUnit.MILLISECONDS).build()
            }
        }
        start(InetAddress.getByName("127.0.0.1"), 0)
    }
    private val watched = WatchedConnections(server.port)
    private lateinit var engine: PlaybackEngine<PictureOutput>

    @BeforeTest
    fun start() {
        engine = harness.onEngine { harness.newEngine().also { it.setSurface(harness.surface()) } }
    }

    @AfterTest
    fun stop() {
        harness.onEngine(engine::release)
        watched.close()
        server.close()
        harness.close()
    }

    private fun play(stream: TestStream, engine: PlaybackEngine<PictureOutput> = this.engine) = harness.onEngine {
        engine.prepare(PlaybackItem(watched.url(stream.path)))
        engine.play()
    }

    private fun awaitPlaying() = harness.awaitUntil("Playing") { engine.state.value == PlaybackState.Playing }

    @Test
    fun theSegmentsOfAListComeOneAfterTheOther() {
        play(TestStreams.hlsMuxed)
        awaitPlaying()
        harness.awaitUntil("the last segment") { paths.any { it.endsWith("/segment${TestStreams.HLS_SEGMENTS - 1}.ts") } }
        harness.awaitUntil("nothing open") { watched.openNow() == 0 }
        assertEquals(1, watched.most())
    }

    /** FFmpeg reads the list of the picture and that of the sound side by side, the gate counting them as one play: never more than one each. */
    @Test
    fun aListWhoseSoundIsApartTakesOneMoreAtMost() {
        play(TestStreams.hls[0])
        awaitPlaying()
        harness.awaitUntil("nothing open") { watched.openNow() == 0 }
        assertTrue(watched.most() in 1..2, "${watched.most()} at once: $paths")
    }

    @Test
    fun theNextStreamOpensOnceTheOneBeforeIsClosed() {
        val streams = listOf(TestStreams.ts[0], TestStreams.hlsMuxed, TestStreams.ts[1])
        repeat(9) {
            play(streams[it % streams.size])
            // Left as it plays, then at every moment of its opening.
            if (it < 3) awaitPlaying() else Thread.sleep(it * 40L)
        }
        awaitPlaying()
        assertEquals(1, watched.most())
    }

    /** They share the gate: the stream of the one stopped is closed before the other opens its own. */
    @Test
    fun anotherEngineOpensOnceTheFirstIsStopped() {
        play(TestStreams.ts[0])
        awaitPlaying()
        val other = harness.onEngine(harness::newEngine)
        try {
            harness.onEngine(engine::stop)
            play(TestStreams.hlsMuxed, other)
            harness.awaitUntil("the other Playing") { other.state.value == PlaybackState.Playing }
            assertEquals(1, watched.most())
        } finally {
            harness.onEngine(other::release)
        }
    }
}

class FakeMpvConnectionsTest : MpvConnectionsTest() {
    override val harness = MpvHarness { _, listener -> FakeMpvCore(listener) }
}

/** With the libmpv of the system: skipped where there is none. */
class NativeMpvConnectionsTest : MpvConnectionsTest() {
    override val harness = MpvHarness { _, listener -> nativeCore(listener) }

    companion object {
        @BeforeClass
        @JvmStatic
        fun needsLibmpv() = Assume.assumeTrue("no libmpv here", runCatching { MpvLibrary.find() }.isSuccess)

        /** As a user has it who set one for the system: nothing listens there. */
        private const val PROXY = "http://127.0.0.1:9"
    }

    private fun environment(call: String, vararg arguments: Any) = NativeLibrary.getInstance("c").getFunction(call).invokeInt(arguments)

    @Test
    fun theStreamsAreNotAskedOfTheProxyOfTheEnvironment() {
        environment("setenv", "http_proxy", PROXY, 1)
        try {
            theSegmentsOfAListComeOneAfterTheOther()
        } finally {
            environment("unsetenv", "http_proxy")
        }
    }
}
