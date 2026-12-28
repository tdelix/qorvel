package io.github.zimbrel.qorvel.tv.device

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.device.HardwareDecoding
import io.github.zimbrel.qorvel.core.device.HardwareDiagnostic
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.device.RenderLevelPolicy
import io.github.zimbrel.qorvel.core.device.RenderLevelStore
import io.github.zimbrel.qorvel.core.device.RenderSetting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog
import kotlin.time.Clock

@RunWith(RobolectricTestRunner::class)
class RenderLevelSetupTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val driver = DriverFactory(context, DB_NAME).createDriver()
    private val store = RenderLevelStore(DeviceSettingStore(createDatabase(driver), Clock.System), Dispatchers.Unconfined)
    private val probe = HardwareProbe(RichSources(), Dispatchers.Unconfined)

    @After
    fun tearDown() {
        driver.close()
        context.deleteDatabase(DB_NAME)
    }

    /** A Shield 2019 Pro like reading: RICH by [RenderLevelPolicy]. */
    private class RichSources : HardwareSources {
        override fun totalMemoryBytes(): Long = 2_950L * 1024 * 1024
        override fun isLowRamDevice(): Boolean = false
        override fun cpuCores(): Int = 4
        override fun cpuMaxFrequencyKhz(): Int? = 2_014_500
        override fun sdkInt(): Int = 30
        override fun hardwareDecoders(): Set<HardwareDecoding> = setOf(HardwareDecoding.HEVC, HardwareDecoding.UHD)
        override fun displayHdr(): Boolean = true
    }

    private fun setup(versionCode: Long) = RenderLevelSetup(probe, store, versionCode, maxMemory = 128 * MIB)

    @Test
    fun theBenchIsDueAtTheFirstStart() = runBlocking {
        assertTrue(setup(VERSION).benchDue())
    }

    @Test
    fun theBenchIsNotDueAtTheNextStartsOfTheSameVersion() = runBlocking {
        setup(VERSION).record(0.0)

        assertFalse(setup(VERSION).benchDue())
        assertFalse(setup(VERSION).benchDue())
    }

    @Test
    fun theBenchIsDueAgainWhenTheVersionCodeChanges() = runBlocking {
        setup(VERSION).record(0.0)

        assertTrue(setup(VERSION + 10).benchDue())
    }

    @Test
    fun theStoredLevelIsTheMeasuredOneLoweredByTheBenchNeverRaised() = runBlocking {
        val measured = RenderLevelPolicy.choose(probe.measure())
        assertEquals(RenderLevel.RICH, measured)

        for ((share, expected) in listOf(0.0 to RenderLevel.RICH, 0.10 to RenderLevel.STANDARD, 0.5 to RenderLevel.LIGHT, null to RenderLevel.RICH)) {
            assertEquals(expected, setup(VERSION).record(share))
            assertEquals(expected, store.loadMeasuredLevel())
            assertTrue(store.loadMeasuredLevel()!!.ordinal <= measured.ordinal)
        }
        assertEquals(VERSION, store.loadBenchVersionCode())
    }

    @Test
    fun theScreensDrawAtTheLevelChosenElseTheOneMeasured() = runBlocking {
        assertEquals("before any bench", RenderLevel.STANDARD, setup(VERSION).level())
        setup(VERSION).record(0.0)
        assertEquals(RenderLevel.RICH, setup(VERSION).level())
        store.saveSetting(RenderSetting.LIGHT)
        assertEquals(RenderLevel.LIGHT, setup(VERSION).level())
    }

    @Test
    fun recordingWritesTheDiagnosticLineToLogcat() = runBlocking {
        ShadowLog.clear()

        val level = setup(VERSION).record(0.0341)

        val logs = ShadowLog.getLogsForTag(RenderLevelSetup.LOG_TAG)
        assertEquals(1, logs.size)
        assertEquals(Log.INFO, logs.single().type)
        assertEquals(HardwareDiagnostic.line(probe.measure(), level, 0.0341, heapBytes = 128 * MIB, streamBytes = 48 * MIB), logs.single().msg)
        assertEquals("QorvelDevice", RenderLevelSetup.LOG_TAG)
    }

    private companion object {
        const val MIB = 1024 * 1024L
        const val DB_NAME = "render-level-setup-test.db"
        const val VERSION = 20L
    }
}
