package io.github.zimbrel.qorvel.core.device

/** Picks the render level a device holds, and applies the manual setting over it. Pure, no Android. */
object RenderLevelPolicy {
    // Heuristic thresholds: set from typical devices (Formuler Z7 light,
    // Fire TV Stick 4K Max standard, Shield 2019 rich). To be recalibrated on real readings.
    private const val GIB = 1024L * 1024L * 1024L
    private const val LIGHT_BELOW_MEMORY_BYTES = 3 * GIB / 2
    private const val RICH_FROM_MEMORY_BYTES = 5 * GIB / 2
    private const val LIGHT_BELOW_SDK = 26
    private const val RICH_FROM_CORES = 4

    // Bench thresholds: past the share of slow frames scrolling the guide may have (5 %)
    // the level goes one step down; from a quarter (heuristic, to recalibrate too) it is light.
    private const val ONE_STEP_DOWN_ABOVE_SHARE = 0.05
    private const val LIGHT_FROM_SHARE = 0.25

    fun choose(profile: HardwareProfile): RenderLevel = when {
        profile.isLowRamDevice -> RenderLevel.LIGHT
        profile.sdkInt < LIGHT_BELOW_SDK -> RenderLevel.LIGHT
        profile.totalMemoryBytes < LIGHT_BELOW_MEMORY_BYTES -> RenderLevel.LIGHT
        profile.totalMemoryBytes >= RICH_FROM_MEMORY_BYTES && profile.cpuCores >= RICH_FROM_CORES -> RenderLevel.RICH
        else -> RenderLevel.STANDARD
    }

    /**
     * The [level] of [choose] corrected by the first-launch bench: lowered when [slowFrameShare] is past
     * the budget, never raised. No share (bench without result) keeps [level].
     */
    fun adjust(level: RenderLevel, slowFrameShare: Double?): RenderLevel = when {
        slowFrameShare == null -> level
        slowFrameShare >= LIGHT_FROM_SHARE -> RenderLevel.LIGHT
        slowFrameShare > ONE_STEP_DOWN_ABOVE_SHARE -> RenderLevel.entries[maxOf(0, level.ordinal - 1)]
        else -> level
    }

    /** The level in use: the one [setting] forces, or [automatic] when it is [RenderSetting.AUTOMATIC]. */
    fun resolve(setting: RenderSetting, automatic: RenderLevel): RenderLevel = setting.forced ?: automatic
}
