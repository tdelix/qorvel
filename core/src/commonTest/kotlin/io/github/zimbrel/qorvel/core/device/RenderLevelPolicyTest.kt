package io.github.zimbrel.qorvel.core.device

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RenderLevelPolicyTest {

    @Test
    fun formulerZ7ProfileIsLight() {
        assertEquals(RenderLevel.LIGHT, RenderLevelPolicy.choose(formulerZ7()))
    }

    @Test
    fun fireTvStick4kMaxProfileIsStandard() {
        assertEquals(RenderLevel.STANDARD, RenderLevelPolicy.choose(fireTvStick4kMax()))
    }

    @Test
    fun shield2019ProProfileIsRich() {
        assertEquals(RenderLevel.RICH, RenderLevelPolicy.choose(shield2019Pro()))
    }

    @Test
    fun lowRamDeviceIsLightEvenWithMemoryAndRecentApi() {
        assertEquals(RenderLevel.LIGHT, RenderLevelPolicy.choose(shield2019Pro().copy(isLowRamDevice = true)))
    }

    @Test
    fun recentApiWithLittleMemoryIsLight() {
        assertEquals(RenderLevel.LIGHT, RenderLevelPolicy.choose(fireTvStick4kMax().copy(totalMemoryBytes = 1_400L * MIB)))
    }

    @Test
    fun richMemoryWithFewerThanFourCoresIsStandard() {
        assertEquals(RenderLevel.STANDARD, RenderLevelPolicy.choose(shield2019Pro().copy(cpuCores = 2)))
    }

    @Test
    fun unknownCpuFrequencyKeepsTheSameLevel() {
        for (profile in listOf(formulerZ7(), fireTvStick4kMax(), shield2019Pro())) {
            assertEquals(
                RenderLevelPolicy.choose(profile),
                RenderLevelPolicy.choose(profile.copy(cpuMaxFrequencyKhz = null)),
            )
        }
    }

    @Test
    fun aDisplayHdrInformsButDoesNotClassify() {
        for (profile in listOf(formulerZ7(), fireTvStick4kMax(), shield2019Pro())) {
            assertEquals(
                RenderLevelPolicy.choose(profile.copy(displayHdr = false)),
                RenderLevelPolicy.choose(profile.copy(displayHdr = true)),
            )
        }
    }

    @Test
    fun aBenchWithinTheBudgetKeepsTheLevel() {
        for (level in RenderLevel.entries) {
            assertEquals(level, RenderLevelPolicy.adjust(level, 0.0))
            assertEquals(level, RenderLevelPolicy.adjust(level, 0.05))
        }
    }

    @Test
    fun aBenchOverTheBudgetLowersTheLevelByOne() {
        assertEquals(RenderLevel.STANDARD, RenderLevelPolicy.adjust(RenderLevel.RICH, 0.06))
        assertEquals(RenderLevel.LIGHT, RenderLevelPolicy.adjust(RenderLevel.STANDARD, 0.06))
        assertEquals(RenderLevel.LIGHT, RenderLevelPolicy.adjust(RenderLevel.LIGHT, 0.06))
        assertEquals(RenderLevel.STANDARD, RenderLevelPolicy.adjust(RenderLevel.RICH, 0.249))
    }

    @Test
    fun aQuarterOfSlowFramesOrMoreIsLight() {
        for (level in RenderLevel.entries) {
            assertEquals(RenderLevel.LIGHT, RenderLevelPolicy.adjust(level, 0.25))
            assertEquals(RenderLevel.LIGHT, RenderLevelPolicy.adjust(level, 1.0))
        }
    }

    @Test
    fun theBenchNeverRaisesTheLevel() {
        for (level in RenderLevel.entries) {
            for (permille in 0..1000) {
                assertTrue(RenderLevelPolicy.adjust(level, permille / 1000.0).ordinal <= level.ordinal)
            }
        }
    }

    @Test
    fun aBenchWithoutResultKeepsTheLevel() {
        for (level in RenderLevel.entries) {
            assertEquals(level, RenderLevelPolicy.adjust(level, null))
        }
    }

    @Test
    fun automaticSettingFollowsTheComputedLevel() {
        for (level in RenderLevel.entries) {
            assertEquals(level, RenderLevelPolicy.resolve(RenderSetting.AUTOMATIC, level))
        }
    }

    @Test
    fun manualSettingWinsOverTheComputedLevel() {
        val forced = mapOf(
            RenderSetting.LIGHT to RenderLevel.LIGHT,
            RenderSetting.STANDARD to RenderLevel.STANDARD,
            RenderSetting.RICH to RenderLevel.RICH,
        )
        for ((setting, expected) in forced) {
            for (computed in RenderLevel.entries) {
                assertEquals(expected, RenderLevelPolicy.resolve(setting, computed))
            }
        }
    }

    // Fabricated readings: memory as MemoryInfo.totalMem reports it, below the marketed capacity.
    private fun formulerZ7() = HardwareProfile(
        totalMemoryBytes = 1_900L * MIB,
        isLowRamDevice = false,
        cpuCores = 4,
        cpuMaxFrequencyKhz = 1_512_000,
        sdkInt = 24,
        hardwareDecoders = setOf(HardwareDecoding.HEVC, HardwareDecoding.UHD),
        displayHdr = false,
    )

    private fun fireTvStick4kMax() = HardwareProfile(
        totalMemoryBytes = 1_950L * MIB,
        isLowRamDevice = false,
        cpuCores = 4,
        cpuMaxFrequencyKhz = 1_800_000,
        sdkInt = 28,
        hardwareDecoders = HardwareDecoding.entries.toSet(),
        displayHdr = true,
    )

    private fun shield2019Pro() = HardwareProfile(
        totalMemoryBytes = 2_950L * MIB,
        isLowRamDevice = false,
        cpuCores = 4,
        cpuMaxFrequencyKhz = 2_014_500,
        sdkInt = 30,
        hardwareDecoders = setOf(HardwareDecoding.HEVC, HardwareDecoding.UHD, HardwareDecoding.HDR),
        displayHdr = true,
    )

    private companion object {
        const val MIB = 1024L * 1024L
    }
}
