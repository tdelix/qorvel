package io.github.zimbrel.qorvel.tv.device

import io.github.zimbrel.qorvel.core.device.HardwareDecoding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HardwareDecodersTest {

    private fun decoder(
        mimeType: String,
        hardware: Boolean = true,
        supportsUhd: Boolean = false,
        profiles: Set<Int> = emptySet(),
    ) = VideoDecoder(mimeType, hardware, supportsUhd, profiles)

    @Test
    fun hevcAndAv1HardwareDecodersAreDetected() {
        assertEquals(setOf(HardwareDecoding.HEVC), HardwareDecoders.classify(listOf(decoder("video/hevc"))))
        assertEquals(setOf(HardwareDecoding.AV1), HardwareDecoders.classify(listOf(decoder("video/av01"))))
    }

    @Test
    fun uhdNeedsADecoderAccepting3840By2160() {
        assertEquals(
            setOf(HardwareDecoding.UHD),
            HardwareDecoders.classify(listOf(decoder("video/avc", supportsUhd = true))),
        )
        assertEquals(emptySet<HardwareDecoding>(), HardwareDecoders.classify(listOf(decoder("video/avc"))))
    }

    @Test
    fun hdrProfilesAndDolbyVisionGiveHdr() {
        val hdr = listOf(
            decoder("video/hevc", profiles = setOf(HardwareDecoders.HEVC_MAIN10_HDR10)),
            decoder("video/x-vnd.on2.vp9", profiles = setOf(HardwareDecoders.VP9_PROFILE2_HDR)),
            decoder("video/av01", profiles = setOf(HardwareDecoders.AV1_MAIN10_HDR10)),
            decoder("video/dolby-vision"),
        )
        hdr.forEach { assertTrue(it.toString(), HardwareDecoding.HDR in HardwareDecoders.classify(listOf(it))) }
    }

    @Test
    fun main10AloneIsNotHdr() {
        val main10 = decoder("video/hevc", profiles = setOf(HEVC_MAIN10))

        assertFalse(HardwareDecoding.HDR in HardwareDecoders.classify(listOf(main10)))
    }

    @Test
    fun softwareDecodersAndAnEmptyListCountForNothing() {
        val software = decoder(
            "video/hevc",
            hardware = false,
            supportsUhd = true,
            profiles = setOf(HardwareDecoders.HEVC_MAIN10_HDR10),
        )

        assertEquals(emptySet<HardwareDecoding>(), HardwareDecoders.classify(listOf(software)))
        assertEquals(emptySet<HardwareDecoding>(), HardwareDecoders.classify(emptyList()))
    }

    @Test
    fun softwareNamesFollowTheMedia3Rule() {
        listOf(
            "OMX.google.hevc.decoder",
            "c2.android.av1.decoder",
            "c2.google.av1.decoder",
            "OMX.qcom.video.decoder.hevcswvdec",
            "OMX.SEC.hevc.sw.dec",
            "OMX.ffmpeg.hevc.decoder",
            "AVCDecoder",
        ).forEach { assertTrue(it, HardwareDecoders.isSoftwareName(it)) }
        listOf(
            "OMX.amlogic.hevc.decoder.awesome",
            "c2.qti.hevc.decoder",
            "OMX.MTK.VIDEO.DECODER.HEVC",
        ).forEach { assertFalse(it, HardwareDecoders.isSoftwareName(it)) }
    }

    private companion object {
        // MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10
        const val HEVC_MAIN10 = 0x2
    }
}
