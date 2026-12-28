package io.github.zimbrel.qorvel.tv.player.media3

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.test.utils.robolectric.RobolectricUtil
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.teststreams.TestStream
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.tv.player.LocalStreamServer
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.TrackKind
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What a track selected on a stream that never ends costs its provider, which counts one connection for each time it is opened. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class TrackConnectionsTest {
    private val streams = LocalStreamServer()
    private val okHttp = OkHttpClient()
    private val realPace = RealPacePlayers()
    private val engine = Media3PlaybackEngine(ApplicationProvider.getApplicationContext(), okHttp, "QorveL-test/0", playerFactory = { realPace.createWithText(it) })

    @After
    fun tearDown() {
        engine.release()
        realPace.close()
        streams.close()
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
    }

    private fun bytesOf(stream: TestStream) = okHttp.newCall(Request.Builder().url(streams.url(stream.path)).build()).execute().use { it.body.bytes() }

    private fun live(stream: TestStream, test: (CountingPanel) -> Unit) = live(bytesOf(stream), test)

    private fun live(bytes: ByteArray, test: (CountingPanel) -> Unit) {
        CountingPanel(bytes, CountingPanel.STEADY_PACKETS).use { panel ->
            engine.setPreferredLanguages(audio = listOf("fr"), subtitles = emptyList())
            engine.prepare(PlaybackItem(panel.url("/live.ts")))
            engine.play()
            until { engine.state.value == PlaybackState.Playing }
            waitFor(SETTLING_MS)
            assertEquals("opened once", 1, panel.asked.size)
            test(panel)
        }
    }

    @Test
    fun anotherSoundIsHeardOnTheSameConnection() = live(TestStreams.ts.first()) { panel ->
        for (language in listOf("en", "fr")) {
            engine.selectTrack(engine.tracks.value.first { it.kind == TrackKind.AUDIO && it.language == language })
            until { engine.playing.value[TrackKind.AUDIO]?.language == language }
            waitFor(SETTLING_MS)
        }
        assertEquals(1, panel.asked.size)
    }

    @Test
    fun theSubtitlesAreTurnedOnAndOffOnTheSameConnection() = live(TestStreams.subtitledByImages) { panel ->
        repeat(2) {
            engine.selectTrack(engine.tracks.value.single { it.kind == TrackKind.SUBTITLE })
            until { TrackKind.SUBTITLE in engine.playing.value }
            waitFor(SETTLING_MS)
            engine.turnSubtitlesOff()
            until { TrackKind.SUBTITLE !in engine.playing.value }
            waitFor(SETTLING_MS)
        }
        assertEquals(1, panel.asked.size)
    }

    /** Seen once, then none for long: nothing of them is kept when they are turned on again. */
    @Test
    fun rareSubtitlesTurnedOnAgainStayOnTheSameConnection() {
        val without = bytesOf(TestStreams.ts.first())
        live(List(RARE) { without }.fold(bytesOf(TestStreams.subtitledByImages)) { all, more -> all + more }) { panel ->
            val subtitles = engine.tracks.value.single { it.kind == TrackKind.SUBTITLE }
            repeat(2) {
                engine.selectTrack(subtitles)
                until { TrackKind.SUBTITLE in engine.playing.value }
                waitFor(LONG_MS)
                engine.turnSubtitlesOff()
                until { TrackKind.SUBTITLE !in engine.playing.value }
                waitFor(LONG_MS)
            }
            assertEquals(1, panel.asked.size)
        }
    }

    private fun until(done: () -> Boolean) = RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { done() }

    private fun waitFor(ms: Long) {
        val end = System.nanoTime() + ms * 1_000_000
        until { System.nanoTime() >= end }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val SETTLING_MS = 1_500L
        const val LONG_MS = 3_500L
        const val RARE = 20
    }
}
