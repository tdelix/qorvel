package io.github.zimbrel.qorvel.tv.device

import android.util.Log
import io.github.zimbrel.qorvel.core.device.HardwareDiagnostic
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.device.RenderLevelPolicy
import io.github.zimbrel.qorvel.core.device.RenderLevelStore
import io.github.zimbrel.qorvel.core.device.RenderSetting
import io.github.zimbrel.qorvel.tv.live.mostKeptOfAStream
import kotlinx.coroutines.flow.Flow
import kotlin.time.Instant

/**
 * The render level of this device, measured at the first launch and at each update: the bench is
 * due while no bench ran for [versionCode]. [record] reads the hardware after the bench (reading it during
 * the scroll would slow the frames it counts), chooses, lowers by the bench, stores, and writes the
 * diagnostic line of the reading ([HardwareDiagnostic]) to [log], with the [maxMemory] Android lets the app take.
 */
class RenderLevelSetup(
    private val probe: HardwareProbe,
    private val store: RenderLevelStore,
    private val versionCode: Long,
    private val maxMemory: Long = Runtime.getRuntime().maxMemory(),
    private val log: (String) -> Unit = { line -> Log.i(LOG_TAG, line) },
) {
    suspend fun benchDue(): Boolean = store.loadBenchVersionCode() != versionCode

    /** The level the screens draw at: the user's choice, else the one measured; the middle one before any bench. */
    suspend fun level(): RenderLevel = store.effectiveLevel(store.loadMeasuredLevel() ?: RenderLevel.STANDARD)

    /** [level] now, then each time it changes. */
    fun levels(): Flow<RenderLevel> = store.followLevel(RenderLevel.STANDARD)

    /** The user's choice now, then each time it changes. */
    fun settings(): Flow<RenderSetting> = store.followSetting()

    suspend fun choose(setting: RenderSetting) = store.saveSetting(setting)

    /** Takes the level in use down to [level], which the viewer agreed to. */
    suspend fun lowerTo(level: RenderLevel) = store.lowerTo(level)

    /** Until when the viewer asked not to be proposed a lighter level again. */
    suspend fun proposalSleep(): Instant? = store.loadProposalSleep()

    suspend fun sleepProposals(until: Instant) = store.saveProposalSleep(until)

    /** Stores the level for [slowFrameShare] (null: bench without result) and marks the bench done. */
    suspend fun record(slowFrameShare: Double?): RenderLevel {
        val profile = probe.measure()
        val level = RenderLevelPolicy.adjust(RenderLevelPolicy.choose(profile), slowFrameShare)
        store.saveMeasuredLevel(level)
        store.saveBenchVersionCode(versionCode)
        log(HardwareDiagnostic.line(profile, level, slowFrameShare, maxMemory, mostKeptOfAStream(maxMemory, level == RenderLevel.LIGHT)))
        return level
    }

    companion object {
        const val LOG_TAG = "QorvelDevice"
    }
}
