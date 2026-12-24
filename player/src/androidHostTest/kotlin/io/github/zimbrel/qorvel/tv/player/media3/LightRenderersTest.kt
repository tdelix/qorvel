package io.github.zimbrel.qorvel.tv.player.media3

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaCodecInfo.CodecCapabilities
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCrypto
import android.media.MediaFormat
import android.os.Handler
import android.os.Looper
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.exoplayer.video.VideoRendererEventListener
import androidx.media3.test.utils.FakeTimeline
import androidx.media3.test.utils.robolectric.RobolectricUtil
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.tv.player.LocalStreamServer
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.MediaCodecInfoBuilder
import org.robolectric.shadows.ShadowMediaCodec.CodecConfig
import java.nio.ByteBuffer

/** What a light device decodes by software, and what it refuses: first for a picture of some size, then through a player. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class LightRenderersTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @get:Rule
    val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    private var light = true

    private val software = decoder("software", softwareOnly = true)
    private val hardware = decoder("hardware", softwareOnly = false)

    /** One that says it decodes every size asked for here: an old device has no more than that to go by. */
    private fun decoder(name: String, softwareOnly: Boolean): MediaCodecInfo {
        val capabilities = MediaCodecInfoBuilder.CodecCapabilitiesBuilder.newBuilder()
            .setMediaFormat(MediaFormat.createVideoFormat(MimeTypes.VIDEO_H264, 3840, 2160))
            .setProfileLevels(arrayOf(CodecProfileLevel().apply { profile = CodecProfileLevel.AVCProfileHigh; level = CodecProfileLevel.AVCLevel52 }))
            .setColorFormats(intArrayOf(CodecCapabilities.COLOR_FormatYUV420Flexible))
            .build()
        return MediaCodecInfo.newInstance(name, MimeTypes.VIDEO_H264, MimeTypes.VIDEO_H264, capabilities, !softwareOnly, softwareOnly, !softwareOnly, false, false)
    }

    /** The video renderer of a device that has [decoders], in that order. */
    private fun videoRenderer(vararg decoders: MediaCodecInfo): LightVideoRenderer =
        LightRenderersFactory(context) { light }
            .setMediaCodecSelector { _, _, _ -> decoders.toList() }
            .createRenderers(Handler(Looper.getMainLooper()), object : VideoRendererEventListener {}, object : AudioRendererEventListener {}, {}, {})
            .filterIsInstance<LightVideoRenderer>().single()

    private fun picture(width: Int, height: Int) =
        Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264).setWidth(width).setHeight(height).build()

    /** The decoders a stream in [format] may open, the first one first. */
    private fun opened(format: Format, vararg decoders: MediaCodecInfo): List<String> =
        videoRenderer(*decoders).decodersFor(format).map { it.name }

    private fun supportOf(format: Format, vararg decoders: MediaCodecInfo) =
        RendererCapabilities.getFormatSupport(videoRenderer(*decoders).supportsFormat(format))

    @Test
    fun aLightDeviceDecodesNoPictureLargerThan1080pBySoftware() {
        for (format in listOf(picture(3840, 2160), picture(2560, 1440))) {
            assertEquals(emptyList<String>(), opened(format, software))
            assertEquals(listOf("hardware"), opened(format, software, hardware))
            assertEquals(C.FORMAT_EXCEEDS_CAPABILITIES, supportOf(format, software))
            assertEquals(C.FORMAT_HANDLED, supportOf(format, software, hardware))
        }
    }

    /** Its sound alone would play, over a black screen. */
    @Test
    fun aLargePictureNoDecoderKnowsFailsToo() {
        assertEquals(C.FORMAT_EXCEEDS_CAPABILITIES, supportOf(picture(3840, 2160)))
        assertEquals(C.FORMAT_UNSUPPORTED_SUBTYPE, supportOf(picture(1280, 720)))
    }

    @Test
    fun upTo1080pSoftwareComesAfterHardware() {
        for (format in listOf(picture(1920, 1088), picture(1080, 1920), picture(Format.NO_VALUE, Format.NO_VALUE))) {
            assertEquals(listOf("hardware", "software"), opened(format, software, hardware))
            assertEquals(listOf("software"), opened(format, software))
            assertEquals(C.FORMAT_HANDLED, supportOf(format, software))
        }
    }

    @Test
    fun anotherDeviceDecodesAsMedia3Does() {
        light = false
        assertEquals(listOf("software", "hardware"), opened(picture(3840, 2160), software, hardware))
        assertEquals(C.FORMAT_HANDLED, supportOf(picture(3840, 2160), software))
    }

    /** A channel with several sizes plays at the largest one left to it. */
    @Test
    fun theSizeRefusedDoesNotTakeTheOthersWithIt() {
        val sizes = TrackGroup(picture(3840, 2160), picture(1920, 1080), picture(1280, 720))
        val selector = DefaultTrackSelector(context)
        // That of the test is a small phone.
        selector.parameters = selector.buildUponParameters().clearViewportSizeConstraints().build()
        selector.init({}, DefaultBandwidthMeter.Builder(context).build())
        val timeline = FakeTimeline()

        val selected = selector.selectTracks(
            arrayOf(videoRenderer(software)), TrackGroupArray(sizes),
            MediaSource.MediaPeriodId(timeline.getUidOfPeriod(0)), timeline,
        ).selections.single()!!

        assertEquals(1080, selected.selectedFormat.height)
    }

    @Test
    fun theLevelIsAskedForEachDecoder() {
        val renderer = videoRenderer(software)
        assertEquals(emptyList<MediaCodecInfo>(), renderer.decodersFor(picture(3840, 2160)))
        light = false
        assertEquals(listOf(software), renderer.decodersFor(picture(3840, 2160)))
    }

    /** Plays a local stream whose only video decoder is software, until it plays or fails; [softwarePixels] makes its 64x64 large. */
    private fun play(softwarePixels: Int): PlaybackState {
        val streams = LocalStreamServer()
        val realPace = RealPacePlayers()
        val surface = Surface(SurfaceTexture(0))
        lateinit var player: ExoPlayer
        val engine = Media3PlaybackEngine(context, OkHttpClient(), "QorveL-test/0", playerFactory = { context ->
            val renderers = LightRenderersFactory(context, softwarePixels) { light }.setMediaCodecSelector(::bySoftware)
            realPace.create(context, renderers).also { player = it }
        })
        var drawn = false
        player.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() {
                drawn = true
            }

            override fun onPlayerError(error: PlaybackException) {
                failure = error.errorCode
            }
        })
        engine.setSurface(surface)
        engine.prepare(streams.playable)
        engine.play()
        try {
            RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { drawn && engine.state.value == PlaybackState.Playing || engine.state.value is PlaybackState.Failed }
            return engine.state.value
        } finally {
            decoderOpened = player.videoDecoderCounters?.decoderInitCount ?: 0
            engine.release()
            realPace.close()
            streams.close()
        }
    }

    private var failure: Int? = null
    private var decoderOpened = 0

    /** The decoders of the shadow, the video ones said to be software. */
    private fun bySoftware(mime: String, secure: Boolean, tunneling: Boolean): List<MediaCodecInfo> =
        MediaCodecUtil.getDecoderInfos(mime, secure, tunneling).map {
            if (!MimeTypes.isVideo(mime)) it
            else MediaCodecInfo.newInstance(it.name, it.mimeType, it.codecMimeType, it.capabilities, false, true, false, false, false)
        }

    @Test
    fun theStreamTooLargeFailsForWantOfADecoderWithoutOpeningOne() {
        assertEquals(PlaybackState.Failed(PlaybackError.DECODER), play(softwarePixels = 64 * 64 - 1))
        assertEquals(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, failure)
        assertEquals(0, decoderOpened)
    }

    @Test
    fun theSameStreamPlaysBySoftwareOnAnotherDevice() {
        light = false
        assertEquals(PlaybackState.Playing, play(softwarePixels = 64 * 64 - 1))
        assertNull(failure)
        assertEquals(1, decoderOpened)
    }

    /** A stream may grow once its decoder is open, and only the decoder tells: here, the level changes at that moment. */
    @Test
    fun thePictureThatGetsTooLargeOnceItPlaysFailsToo() {
        light = false
        val opens = object : CodecConfig.Codec {
            override fun process(input: ByteBuffer, output: ByteBuffer) {
                output.put(input)
            }

            override fun onConfigured(format: MediaFormat, surface: Surface?, crypto: MediaCrypto?, flags: Int) {
                light = true
            }
        }
        codecs.addCodec(ShadowMediaCodecConfig.CODEC_INFO_AVC, false, CodecConfig(100_000, 100_000, opens))

        assertEquals(PlaybackState.Failed(PlaybackError.DECODER), play(softwarePixels = 64 * 64 - 1))
        assertEquals(PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES, failure)
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
