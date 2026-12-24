package io.github.zimbrel.qorvel.tv.player.media3

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.test.utils.robolectric.RobolectricUtil
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.teststreams.CountedAnswers
import io.github.zimbrel.qorvel.teststreams.CountedAnswers.Beside
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.StreamGate
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetAddress

/**
 * What the provider of an HLS stream sees when its sound comes in a playlist of its own. It tells what the engine does today, not what it
 * should: the connections of one play are let go together, and whether they may is not settled. To be changed with the answer.
 */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class SplitAudioConnectionsTest {
    private val okHttp = OkHttpClient()
    private val realPace = RealPacePlayers()
    private val server = MockWebServer()
    private lateinit var connections: WatchedConnections
    private val engine = Media3PlaybackEngine(
        ApplicationProvider.getApplicationContext<Context>(), okHttp, "QorveL-test/0", gate = StreamGate(), playerFactory = { realPace.create(it) },
    )

    @After
    fun tearDown() {
        engine.release()
        realPace.close()
        connections.close()
        server.close()
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
    }

    private fun play(answers: CountedAnswers) {
        server.dispatcher = answers
        server.start(InetAddress.getLoopbackAddress(), 0)
        connections = WatchedConnections(server.port)
        engine.prepare(PlaybackItem(connections.url(TestStreams.hls.first().path)))
        engine.play()
    }

    @Test
    fun aSegmentOfThePictureAndOneOfTheSoundComeAtTheSameTime() {
        val answers = CountedAnswers(SEGMENT_MS)
        play(answers)
        RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { answers.asked.count { it.endsWith(".ts") } == 2 * TestStreams.HLS_SEGMENTS }
        println("asked: ${answers.asked.names()}; at once: ${answers.atOnce.map { it.names() }}")
        assertTrue("${answers.atOnce}", answers.atOnce.any { both -> both.all { it.endsWith(".ts") } && both.any { PICTURE in it } && both.any { SOUND in it } })
        assertEquals("connections open at once, as the provider saw them", 2, connections.most())
        assertTrue("the language not listened to", answers.asked.none { "audio-eng" in it })
    }

    /** Said once, as a limit reached; nothing more is asked until the viewer does. */
    @Test
    fun aProviderThatRefusesTheSecondConnectionEndsThePlay() {
        val answers = CountedAnswers(LONG_SEGMENT_MS, Beside.REFUSED)
        play(answers)
        RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { engine.state.value is PlaybackState.Failed }
        println("asked: ${answers.asked.names()}; refused: ${answers.refused.names()}")
        assertEquals(PlaybackState.Failed(PlaybackError.LIMIT_REACHED, 403), engine.state.value)
        val asked = answers.asked
        waitFor(LONGER_THAN_A_RETRY_MS)
        assertEquals("asked after the refusal", asked, answers.asked)
        assertEquals("${answers.refused}", 1, answers.refused.size)
        assertTrue("${answers.refused}", SOUND in answers.refused.single())
    }

    /** Taken for a cut of the network: asked again twice, beside the same picture, then the play ends. */
    @Test
    fun aProviderThatCutsTheSecondConnectionIsAskedThriceThenThePlayEnds() {
        val answers = CountedAnswers(LONG_SEGMENT_MS, Beside.CUT)
        play(answers)
        RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { engine.state.value is PlaybackState.Failed }
        println("asked: ${answers.asked.names()}; cut: ${answers.refused.names()}")
        assertEquals(PlaybackState.Failed(PlaybackError.NETWORK), engine.state.value)
        assertEquals("${answers.refused}", 3, answers.refused.size)
        assertEquals("the same one each time", 1, answers.refused.toSet().size)
        assertTrue("${answers.refused}", SOUND in answers.refused.first())
    }

    private fun List<String>.names() = map { it.substringAfter("/hls-blue/") }

    private fun waitFor(ms: Long) {
        val until = System.nanoTime() + ms * 1_000_000
        RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { System.nanoTime() >= until }
    }

    private companion object {
        const val PICTURE = "/video/"
        const val SOUND = "/audio-fra/"
        const val TIMEOUT_MS = 20_000L

        /** Well over what separates two requests to a server. */
        const val SEGMENT_MS = 800L

        /** Longer than a request takes to be tried three times. */
        const val LONG_SEGMENT_MS = 8_000L
        const val LONGER_THAN_A_RETRY_MS = 2_500L
    }
}
