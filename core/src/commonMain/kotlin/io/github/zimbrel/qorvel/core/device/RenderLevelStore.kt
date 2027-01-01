package io.github.zimbrel.qorvel.core.device

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlin.time.Instant

/**
 * The manual render setting and the last measured level, kept in `device_setting` (this device only,
 * never synchronised); database calls run on [ioDispatcher]. An unreadable value is harmless here,
 * unlike the last HLC: it reads as [RenderSetting.AUTOMATIC], or as no level, which is then measured again.
 */
class RenderLevelStore(
    private val settings: DeviceSettingStore,
    private val ioDispatcher: CoroutineDispatcher,
) {
    suspend fun loadSetting(): RenderSetting = withContext(ioDispatcher) {
        settingOf(settings.get(SETTING_KEY))
    }

    /** [loadSetting] now, then each time it changes. */
    fun followSetting(): Flow<RenderSetting> = settings.follow(SETTING_KEY).map(::settingOf).distinctUntilChanged().flowOn(ioDispatcher)

    suspend fun saveSetting(setting: RenderSetting) = withContext(ioDispatcher) {
        settings.put(SETTING_KEY, setting.code)
    }

    suspend fun loadMeasuredLevel(): RenderLevel? = withContext(ioDispatcher) {
        measuredOf(settings.get(LEVEL_KEY))
    }

    /** The level in use now, then each time the setting or a measure changes it; [unmeasured] stands for the measured one until there is one. */
    fun followLevel(unmeasured: RenderLevel): Flow<RenderLevel> =
        combine(settings.follow(SETTING_KEY), settings.follow(LEVEL_KEY)) { setting, measured ->
            RenderLevelPolicy.resolve(settingOf(setting), measuredOf(measured) ?: unmeasured)
        }.distinctUntilChanged().flowOn(ioDispatcher)

    suspend fun saveMeasuredLevel(level: RenderLevel) = withContext(ioDispatcher) {
        settings.put(LEVEL_KEY, level.code)
    }

    /** The `versionCode` the bench last ran for, or null: never ran, or unreadable (it then runs again). */
    suspend fun loadBenchVersionCode(): Long? = withContext(ioDispatcher) {
        settings.get(BENCH_VERSION_KEY)?.toLongOrNull()
    }

    suspend fun saveBenchVersionCode(versionCode: Long) = withContext(ioDispatcher) {
        settings.put(BENCH_VERSION_KEY, versionCode.toString())
    }

    /**
     * Takes the level in use down to [level], as the viewer agreed when it was proposed: the measured level when the setting is
     * automatic, which stays so, else the setting itself.
     */
    suspend fun lowerTo(level: RenderLevel) {
        if (loadSetting() == RenderSetting.AUTOMATIC) saveMeasuredLevel(level) else saveSetting(RenderSetting.entries.first { it.forced == level })
    }

    /** Until when the viewer asked not to be proposed a lighter level again, or null: never asked, or unreadable. */
    suspend fun loadProposalSleep(): Instant? = withContext(ioDispatcher) {
        settings.get(PROPOSAL_SLEEP_KEY)?.toLongOrNull()?.let(Instant::fromEpochMilliseconds)
    }

    suspend fun saveProposalSleep(until: Instant) = withContext(ioDispatcher) {
        settings.put(PROPOSAL_SLEEP_KEY, until.toEpochMilliseconds().toString())
    }

    /** The level in use given the [automatic] one: the stored manual setting wins over it. */
    suspend fun effectiveLevel(automatic: RenderLevel): RenderLevel =
        RenderLevelPolicy.resolve(loadSetting(), automatic)

    private fun settingOf(stored: String?): RenderSetting = stored?.let(RenderSetting::fromCode) ?: RenderSetting.AUTOMATIC

    private fun measuredOf(stored: String?): RenderLevel? = stored?.let(RenderLevel::fromCode)

    companion object {
        const val SETTING_KEY = "render_setting"
        const val LEVEL_KEY = "render_level"
        const val BENCH_VERSION_KEY = "render_bench_version_code"
        const val PROPOSAL_SLEEP_KEY = "render_proposal_sleep_until"
    }
}
