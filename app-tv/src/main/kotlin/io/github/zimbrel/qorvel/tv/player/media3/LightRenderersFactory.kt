package io.github.zimbrel.qorvel.tv.player.media3

import android.content.Context
import android.media.MediaFormat
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener

/**
 * Media3's renderers, except that a device that [isLight] decodes no picture larger than 1080p by software: it would do
 * nothing else, and still not keep up. Such a stream fails for want of a decoder, instead of playing its sound alone; up to
 * 1080p, software comes after hardware.
 *
 * @param isLight asked for each decoder, on the playback thread.
 * @param softwarePixels the largest picture software may decode there.
 */
@OptIn(UnstableApi::class)
internal class LightRenderersFactory(
    context: Context,
    private val softwarePixels: Int = PIXELS_1080P,
    val isLight: () -> Boolean,
) : DefaultRenderersFactory(context) {

    override fun buildVideoRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        eventHandler: Handler,
        eventListener: VideoRendererEventListener,
        allowedVideoJoiningTimeMs: Long,
        out: ArrayList<Renderer>,
    ) {
        out += LightVideoRenderer(
            // What Media3 sets by default.
            MediaCodecVideoRenderer.Builder(context)
                .setCodecAdapterFactory(codecAdapterFactory)
                .setMediaCodecSelector(mediaCodecSelector)
                .setAllowedJoiningTimeMs(allowedVideoJoiningTimeMs)
                .setEnableDecoderFallback(enableDecoderFallback)
                .setEventHandler(eventHandler)
                .setEventListener(eventListener)
                .setMaxDroppedFramesToNotify(MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY),
            mediaCodecSelector,
            softwarePixels,
            isLight,
        )
    }

    internal companion object {
        /** 1080 lines are coded as 1088. */
        const val PIXELS_1080P = 1920 * 1088
    }
}

@OptIn(UnstableApi::class)
internal class LightVideoRenderer(
    builder: Builder,
    private val selector: MediaCodecSelector,
    private val softwarePixels: Int,
    private val isLight: () -> Boolean,
) : MediaCodecVideoRenderer(builder) {
    /** The decoders a stream in [format] may open, the first one first. */
    internal fun decodersFor(format: Format): List<MediaCodecInfo> = getDecoderInfos(selector, format, false)

    override fun getDecoderInfos(mediaCodecSelector: MediaCodecSelector, format: Format, requiresSecureDecoder: Boolean): List<MediaCodecInfo> =
        super.getDecoderInfos(mediaCodecSelector.forPicture(format), format, requiresSecureDecoder)

    override fun supportsFormat(mediaCodecSelector: MediaCodecSelector, format: Format): Int {
        val support = super.supportsFormat(mediaCodecSelector.forPicture(format), format)
        // A track of an unsupported type is left out, and the sound plays alone; one that exceeds the device is tried, and fails.
        val leftOut = RendererCapabilities.getFormatSupport(support) == C.FORMAT_UNSUPPORTED_SUBTYPE
        return if (leftOut && isLight() && format.isTooLarge()) RendererCapabilities.create(C.FORMAT_EXCEEDS_CAPABILITIES) else support
    }

    /** A transport stream may change size without a word, or never have said it: the decoder is the first to know. */
    override fun onOutputFormatChanged(format: Format, mediaFormat: MediaFormat?) {
        if (mediaFormat != null && codecInfo?.softwareOnly == true && isLight() && mediaFormat.pixels() > softwarePixels) {
            throw createRendererException(
                IllegalStateException("picture too large for a software decoder"),
                format,
                PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            )
        }
        super.onOutputFormatChanged(format, mediaFormat)
    }

    private fun MediaCodecSelector.forPicture(format: Format) = MediaCodecSelector { mimeType, secure, tunneling ->
        val decoders = getDecoderInfos(mimeType, secure, tunneling)
        when {
            !isLight() -> decoders
            format.isTooLarge() -> decoders.filterNot { it.softwareOnly }
            else -> decoders.sortedBy { it.softwareOnly }
        }
    }

    /** The displayed size, the one a playlist or a container gives; an unknown one is not too large. */
    private fun Format.isTooLarge() =
        width != Format.NO_VALUE && height != Format.NO_VALUE && width.toLong() * height > softwarePixels

    /** The size within the crop, when the decoder gives one: some round the whole up. */
    private fun MediaFormat.pixels(): Long {
        fun side(start: String, end: String, whole: String) =
            if (containsKey(start) && containsKey(end)) getInteger(end) - getInteger(start) + 1 else getInteger(whole)
        return side("crop-left", "crop-right", MediaFormat.KEY_WIDTH).toLong() * side("crop-top", "crop-bottom", MediaFormat.KEY_HEIGHT)
    }
}
