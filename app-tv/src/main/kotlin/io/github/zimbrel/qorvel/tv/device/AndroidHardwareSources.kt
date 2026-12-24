package io.github.zimbrel.qorvel.tv.device

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import android.view.Display
import io.github.zimbrel.qorvel.core.device.HardwareDecoding
import java.io.File

/**
 * The Android sources of the hardware measures, all present from API 24 (`Display.HdrCapabilities` included)
 * but `isHardwareAccelerated` (API 29).
 *
 * @param sdkInt the running API level; a parameter so that tests can take the pre-29 path.
 */
class AndroidHardwareSources(
    context: Context,
    cpuDir: File = File("/sys/devices/system/cpu"),
    private val sdkInt: Int = Build.VERSION.SDK_INT,
) : HardwareSources {
    private val activityManager = context.getSystemService(ActivityManager::class.java)
    private val displayManager = context.getSystemService(DisplayManager::class.java)
    private val cpuFrequency = CpuFrequencyReader(cpuDir)

    override fun totalMemoryBytes(): Long =
        ActivityManager.MemoryInfo().also(activityManager::getMemoryInfo).totalMem

    override fun isLowRamDevice(): Boolean = activityManager.isLowRamDevice

    override fun cpuCores(): Int = Runtime.getRuntime().availableProcessors()

    override fun cpuMaxFrequencyKhz(): Int? = cpuFrequency.maxFrequencyKhz()

    override fun sdkInt(): Int = sdkInt

    override fun hardwareDecoders(): Set<HardwareDecoding> =
        HardwareDecoders.classify(
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .filterNot { it.isEncoder }
                .flatMap(::videoDecoders),
        )

    override fun displayHdr(): Boolean =
        displayManager.getDisplay(Display.DEFAULT_DISPLAY)?.hdrCapabilities?.supportedHdrTypes?.isNotEmpty() == true

    private fun videoDecoders(info: MediaCodecInfo): List<VideoDecoder> {
        val hardware = isHardware(info)
        return info.supportedTypes.filter { it.startsWith(VIDEO_PREFIX) }.map { type ->
            val capabilities = info.getCapabilitiesForType(type)
            VideoDecoder(
                mimeType = type,
                hardware = hardware,
                supportsUhd = capabilities.videoCapabilities?.isSizeSupported(UHD_WIDTH, UHD_HEIGHT) == true,
                profiles = capabilities.profileLevels.mapTo(mutableSetOf()) { it.profile },
            )
        }
    }

    // Guarded by the injected sdkInt, which is Build.VERSION.SDK_INT outside tests.
    @SuppressLint("NewApi")
    private fun isHardware(info: MediaCodecInfo): Boolean =
        if (sdkInt >= Build.VERSION_CODES.Q) info.isHardwareAccelerated else !HardwareDecoders.isSoftwareName(info.name)

    private companion object {
        const val VIDEO_PREFIX = "video/"
        const val UHD_WIDTH = 3840
        const val UHD_HEIGHT = 2160
    }
}
