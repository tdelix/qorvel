package io.github.zimbrel.qorvel.tv.device

import io.github.zimbrel.qorvel.core.device.HardwareDecoding

/** A video decoder as [HardwareDecoders] needs it, read from `MediaCodecList` by [AndroidHardwareSources]. */
data class VideoDecoder(
    val mimeType: String,
    val hardware: Boolean,
    val supportsUhd: Boolean,
    val profiles: Set<Int>,
)

/** Which formats of [HardwareDecoding] the device's hardware decoders handle. */
object HardwareDecoders {
    // MediaCodecInfo.CodecProfileLevel values, constant across versions; those of API 29 are named
    // here so that API 24 devices can compare against them.
    const val HEVC_MAIN10_HDR10 = 0x1000 // HEVCProfileMain10HDR10, API 24
    const val HEVC_MAIN10_HDR10_PLUS = 0x2000 // HEVCProfileMain10HDR10Plus, API 29
    const val VP9_PROFILE2_HDR = 0x1000 // VP9Profile2HDR, API 24
    const val VP9_PROFILE3_HDR = 0x2000 // VP9Profile3HDR, API 24
    const val VP9_PROFILE2_HDR10_PLUS = 0x4000 // VP9Profile2HDR10Plus, API 29
    const val VP9_PROFILE3_HDR10_PLUS = 0x8000 // VP9Profile3HDR10Plus, API 29
    const val AV1_MAIN10_HDR10 = 0x1000 // AV1ProfileMain10HDR10, API 29
    const val AV1_MAIN10_HDR10_PLUS = 0x2000 // AV1ProfileMain10HDR10Plus, API 29

    private const val HEVC = "video/hevc"
    private const val VP9 = "video/x-vnd.on2.vp9"
    private const val AV1 = "video/av01"
    private const val DOLBY_VISION = "video/dolby-vision"

    private val HDR_PROFILES = mapOf(
        HEVC to setOf(HEVC_MAIN10_HDR10, HEVC_MAIN10_HDR10_PLUS),
        VP9 to setOf(VP9_PROFILE2_HDR, VP9_PROFILE3_HDR, VP9_PROFILE2_HDR10_PLUS, VP9_PROFILE3_HDR10_PLUS),
        AV1 to setOf(AV1_MAIN10_HDR10, AV1_MAIN10_HDR10_PLUS),
    )

    fun classify(decoders: List<VideoDecoder>): Set<HardwareDecoding> {
        val hardware = decoders.filter { it.hardware }
        return buildSet {
            if (hardware.any { it.mimeType == HEVC }) add(HardwareDecoding.HEVC)
            if (hardware.any { it.mimeType == AV1 }) add(HardwareDecoding.AV1)
            if (hardware.any { it.supportsUhd }) add(HardwareDecoding.UHD)
            if (hardware.any(::handlesHdr)) add(HardwareDecoding.HDR)
        }
    }

    private fun handlesHdr(decoder: VideoDecoder): Boolean =
        decoder.mimeType == DOLBY_VISION ||
            HDR_PROFILES[decoder.mimeType].orEmpty().any { it in decoder.profiles }

    /**
     * Whether a codec name is a software one, for devices before API 29 (no `isHardwareAccelerated`).
     * Same rule as Media3 1.11.1 (`MediaCodecUtil.isSoftwareOnly`, private there), but for its `arc.`
     * branch (ChromeOS codecs, no TV has them).
     */
    fun isSoftwareName(name: String): Boolean {
        val lower = name.lowercase()
        return lower.startsWith("omx.google.") ||
            lower.startsWith("omx.ffmpeg.") ||
            (lower.startsWith("omx.sec.") && lower.contains(".sw.")) ||
            lower == "omx.qcom.video.decoder.hevcswvdec" ||
            lower.startsWith("c2.android.") ||
            lower.startsWith("c2.google.") ||
            (!lower.startsWith("omx.") && !lower.startsWith("c2."))
    }
}
