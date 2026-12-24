package io.github.zimbrel.qorvel.tv.device

import android.app.ActivityManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecInfo
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaFormat
import android.os.Build
import android.view.Display
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.device.HardwareDecoding
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.MediaCodecInfoBuilder
import org.robolectric.shadows.MediaCodecInfoBuilder.CodecCapabilitiesBuilder
import org.robolectric.shadows.ShadowMediaCodecList

@RunWith(RobolectricTestRunner::class)
class AndroidHardwareSourcesTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() = ShadowMediaCodecList.reset()

    private fun sources(sdkInt: Int = Build.VERSION.SDK_INT) = AndroidHardwareSources(context, folder.root, sdkInt)

    @Test
    fun memoryAndLowRamComeFromTheActivityManager() {
        val activityManager = context.getSystemService(ActivityManager::class.java)
        shadowOf(activityManager).setMemoryInfo(ActivityManager.MemoryInfo().apply { totalMem = 2_013_265_920L })
        shadowOf(activityManager).setIsLowRamDevice(true)

        assertEquals(2_013_265_920L, sources().totalMemoryBytes())
        assertTrue(sources().isLowRamDevice())
    }

    @Test
    fun coresAndSdkComeFromTheRuntimeAndTheBuild() {
        assertEquals(Runtime.getRuntime().availableProcessors(), sources().cpuCores())
        assertEquals(Build.VERSION.SDK_INT, sources().sdkInt())
    }

    @Test
    fun aScreenDeclaringHdr10IsAnHdrDisplay() {
        val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        shadowOf(display).setDisplayHdrCapabilities(
            Display.DEFAULT_DISPLAY,
            MAX_LUMINANCE,
            MAX_LUMINANCE,
            0f,
            Display.HdrCapabilities.HDR_TYPE_HDR10,
        )

        assertTrue(sources().displayHdr())
    }

    @Test
    fun aScreenWithoutHdrCapabilityIsNotAnHdrDisplay() {
        assertFalse(sources().displayHdr())
    }

    @Test
    fun hardwareDecodersAreReadFromTheCodecList() {
        ShadowMediaCodecList.addCodec(hevcUhdHdr10(name = "c2.vendor.hevc.decoder", hardware = true))
        ShadowMediaCodecList.addCodec(av1(name = "c2.android.av1.decoder", hardware = false))

        assertEquals(
            setOf(HardwareDecoding.HEVC, HardwareDecoding.UHD, HardwareDecoding.HDR),
            sources().hardwareDecoders(),
        )
    }

    @Test
    fun aDecoderLimitedTo1080pIsNotUhd() {
        ShadowMediaCodecList.addCodec(hevcUhdHdr10(name = "c2.vendor.hevc.decoder", hardware = true, maxWidth = 1920, maxHeight = 1080))

        assertEquals(setOf(HardwareDecoding.HEVC, HardwareDecoding.HDR), sources().hardwareDecoders())
    }

    @Test
    fun fromApi29TheHardwareFlagDecidesOverTheName() {
        ShadowMediaCodecList.addCodec(hevcUhdHdr10(name = "OMX.vendor.hevc.decoder", hardware = false))

        assertEquals(emptySet<HardwareDecoding>(), sources(sdkInt = 29).hardwareDecoders())
    }

    @Test
    fun beforeApi29TheNameDecidesOverTheHardwareFlag() {
        ShadowMediaCodecList.addCodec(hevcUhdHdr10(name = "OMX.qcom.video.decoder.hevcswvdec", hardware = true))

        assertEquals(emptySet<HardwareDecoding>(), sources(sdkInt = 28).hardwareDecoders())
    }

    @Test
    fun encodersAreIgnored() {
        ShadowMediaCodecList.addCodec(hevcUhdHdr10(name = "c2.vendor.hevc.encoder", hardware = true, encoder = true))

        assertEquals(emptySet<HardwareDecoding>(), sources().hardwareDecoders())
    }

    private fun hevcUhdHdr10(
        name: String,
        hardware: Boolean,
        encoder: Boolean = false,
        maxWidth: Int = UHD_WIDTH,
        maxHeight: Int = UHD_HEIGHT,
    ): MediaCodecInfo =
        codec(
            name,
            hardware,
            encoder,
            MediaFormat.MIMETYPE_VIDEO_HEVC,
            CodecProfileLevel().apply {
                profile = CodecProfileLevel.HEVCProfileMain10HDR10
                level = CodecProfileLevel.HEVCMainTierLevel51
            },
            maxWidth,
            maxHeight,
        )

    private fun av1(name: String, hardware: Boolean): MediaCodecInfo =
        codec(
            name,
            hardware,
            encoder = false,
            MediaFormat.MIMETYPE_VIDEO_AV1,
            CodecProfileLevel().apply {
                profile = CodecProfileLevel.AV1ProfileMain8
                level = CodecProfileLevel.AV1Level51
            },
        )

    private fun codec(
        name: String,
        hardware: Boolean,
        encoder: Boolean,
        mimeType: String,
        profileLevel: CodecProfileLevel,
        maxWidth: Int = UHD_WIDTH,
        maxHeight: Int = UHD_HEIGHT,
    ): MediaCodecInfo {
        val format = MediaFormat().apply {
            setString(MediaFormat.KEY_MIME, mimeType)
            // Robolectric takes the size range from width..max-width and height..max-height, both needed.
            setInteger(MediaFormat.KEY_WIDTH, MIN_SIZE)
            setInteger(MediaFormat.KEY_HEIGHT, MIN_SIZE)
            setInteger(MediaFormat.KEY_MAX_WIDTH, maxWidth)
            setInteger(MediaFormat.KEY_MAX_HEIGHT, maxHeight)
        }
        val capabilities = CodecCapabilitiesBuilder.newBuilder()
            .setMediaFormat(format)
            .setIsEncoder(encoder)
            .setProfileLevels(arrayOf(profileLevel))
            .setColorFormats(intArrayOf(MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible))
            .build()
        return MediaCodecInfoBuilder.newBuilder()
            .setName(name)
            .setIsEncoder(encoder)
            .setIsHardwareAccelerated(hardware)
            .setIsSoftwareOnly(!hardware)
            .setCapabilities(capabilities)
            .build()
    }

    private companion object {
        const val MIN_SIZE = 64
        const val MAX_LUMINANCE = 500f
        const val UHD_WIDTH = 3840
        const val UHD_HEIGHT = 2160
    }
}
