package io.github.zimbrel.qorvel.tv.player.media3

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.text.TextRenderer
import androidx.media3.test.utils.FakeRenderer
import androidx.media3.test.utils.robolectric.RobolectricUtil
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.teststreams.DvbSubtitle
import io.github.zimbrel.qorvel.teststreams.TestStream
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.tv.player.LocalStreamServer
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.Subtitles
import io.github.zimbrel.qorvel.tv.player.TrackKind
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What Media3's own decoders of text and of DVB images give of real streams, when the track is wanted and no longer than its item. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class Media3SubtitlesTest {
    private val streams = LocalStreamServer()
    private val okHttp = OkHttpClient()
    private val realPace = RealPacePlayers()

    private val engine = Media3PlaybackEngine(
        context = ApplicationProvider.getApplicationContext(),
        okHttp = okHttp,
        defaultUserAgent = "QorveL-test/0",
        playerFactory = { context ->
            realPace.create(
                context,
                RenderersFactory { handler, _, _, text, _ -> arrayOf(FakeRenderer(C.TRACK_TYPE_VIDEO), FakeRenderer(C.TRACK_TYPE_AUDIO), TextRenderer(text, handler.looper)) },
            )
        },
    )

    @After
    fun tearDown() {
        engine.release()
        realPace.close()
        streams.close()
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
    }

    private val Subtitles?.cues: List<Cue> get() = (this as? Media3Subtitles)?.cues.orEmpty()

    private fun play(stream: TestStream, vararg languages: String) = play(stream, languages.toList())

    private fun play(stream: TestStream, languages: List<String>?) {
        engine.setPreferredLanguages(audio = listOf("fr"), subtitles = languages)
        engine.prepare(PlaybackItem(streams.url(stream.path)))
        engine.play()
    }

    private fun awaitCue(): Cue {
        RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { engine.subtitles.value.cues.isNotEmpty() }
        return engine.subtitles.value.cues.single()
    }

    @Test
    fun theImagesOfABroadcastComeWithTheirPlaceThenGo() {
        play(TestStreams.subtitledByImages, "fr")
        val cue = awaitCue()
        val image = checkNotNull(cue.bitmap)
        assertEquals(listOf(DvbSubtitle.WIDTH, DvbSubtitle.HEIGHT), listOf(image.width, image.height))
        assertEquals(DvbSubtitle.X.toFloat() / DvbSubtitle.DISPLAY_WIDTH, cue.position, 0.002f)
        assertEquals(DvbSubtitle.Y.toFloat() / DvbSubtitle.DISPLAY_HEIGHT, cue.line, 0.002f)

        RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { engine.subtitles.value.cues.isEmpty() }
        assertNotNull("the track still plays", engine.subtitles.value)
    }

    @Test
    fun aTextComesAsText() {
        play(TestStreams.subtitledByText, "fr")
        assertEquals(TestStreams.SUBTITLE_TEXT, awaitCue().text.toString())
    }

    @Test
    fun aTrackNobodyAskedForGivesNothing() {
        play(TestStreams.subtitledByImages)
        assertNothingSeen()
    }

    @Test
    fun withoutSubtitlesTheDefaultOneOfTheStreamGivesNothingEither() {
        play(TestStreams.subtitledByDefault)
        assertNothingSeen()
    }

    /** Those of Android are off. */
    @Test
    fun theDefaultOneOfTheStreamGivesNothingWhereTheDeviceShowsNone() {
        play(TestStreams.subtitledByDefault, languages = null)
        assertNothingSeen()
    }

    @Test
    fun theSubtitlesOfWhatPlaysComeAndGoWithTheChoice() {
        play(TestStreams.subtitledByDefault)
        RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { engine.state.value == PlaybackState.Playing }
        assertNull(engine.subtitles.value)
        engine.setPreferredLanguages(audio = listOf("fr"), subtitles = listOf("fr"))
        assertEquals(TestStreams.SUBTITLE_TEXT, awaitCue().text.toString())
        engine.setPreferredLanguages(audio = listOf("fr"), subtitles = emptyList())
        RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { engine.subtitles.value == null }
    }

    private fun assertNothingSeen() {
        val seen = mutableSetOf<Subtitles?>()
        RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) {
            seen += engine.subtitles.value
            engine.positionMs > TestStreams.SUBTITLE_FROM * 1000 + 500
        }
        assertTrue("the track is offered", engine.tracks.value.any { it.language == "fr" && it.kind == TrackKind.SUBTITLE })
        assertEquals(setOf<Subtitles?>(null), seen)
    }

    @Test
    fun noneOutlivesItsItem() {
        play(TestStreams.subtitledByImages, "fr")
        awaitCue()
        engine.prepare(streams.playable)
        assertNull(engine.subtitles.value)
        RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { assertNull(engine.subtitles.value); engine.state.value == PlaybackState.Playing }

        // Its track is chosen too, but nothing is said yet.
        play(TestStreams.subtitledByImages, "fr")
        awaitCue()
        play(TestStreams.subtitledByText, "fr")
        assertNull(engine.subtitles.value)
        RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) {
            assertTrue("an image of the last stream", engine.subtitles.value.cues.all { it.bitmap == null })
            engine.subtitles.value.cues.isNotEmpty()
        }

        play(TestStreams.subtitledByImages, "fr")
        awaitCue()
        engine.stop()
        assertNull(engine.subtitles.value)
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
