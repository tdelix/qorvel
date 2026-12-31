package io.github.zimbrel.qorvel.core.device

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.FixedClock
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.time.Instant

class RenderLevelStoreTest {

    private val driver = inMemoryDriver()
    private val settings = DeviceSettingStore(createDatabase(driver), FixedClock(FIXED_INSTANT))

    @AfterTest
    fun closeDriver() = driver.close()

    private fun TestScope.store() = RenderLevelStore(settings, StandardTestDispatcher(testScheduler))

    @Test
    fun nothingStoredReadsAutomaticAndNoMeasuredLevel() = runTest {
        val store = store()

        assertEquals(RenderSetting.AUTOMATIC, store.loadSetting())
        assertNull(store.loadMeasuredLevel())
    }

    @Test
    fun settingAndMeasuredLevelRoundTripUnderTheirDeviceSettingKeys() = runTest {
        val store = store()

        store.saveSetting(RenderSetting.STANDARD)
        store.saveMeasuredLevel(RenderLevel.RICH)

        assertEquals(RenderSetting.STANDARD, store.loadSetting())
        assertEquals(RenderLevel.RICH, store.loadMeasuredLevel())
        assertEquals("render_setting", RenderLevelStore.SETTING_KEY)
        assertEquals("render_level", RenderLevelStore.LEVEL_KEY)
        assertEquals("standard", settings.get(RenderLevelStore.SETTING_KEY))
        assertEquals("rich", settings.get(RenderLevelStore.LEVEL_KEY))
    }

    @Test
    fun storedManualSettingWinsUntilBackToAutomatic() = runTest {
        val store = store()

        store.saveSetting(RenderSetting.LIGHT)
        assertEquals(RenderLevel.LIGHT, store.effectiveLevel(RenderLevel.RICH))

        store.saveSetting(RenderSetting.AUTOMATIC)
        assertEquals(RenderLevel.RICH, store.effectiveLevel(RenderLevel.RICH))
    }

    @Test
    fun theLevelInUseFollowsTheSettingAndTheMeasures() = runTest {
        val store = store()
        val levels = mutableListOf<RenderLevel>()
        val settings = mutableListOf<RenderSetting>()
        backgroundScope.launch { store.followLevel(unmeasured = RenderLevel.STANDARD).toList(levels) }
        backgroundScope.launch { store.followSetting().toList(settings) }
        fun afterwards() = testScheduler.runCurrent()
        afterwards()
        assertEquals(listOf(RenderLevel.STANDARD), levels)
        assertEquals(listOf(RenderSetting.AUTOMATIC), settings)

        store.saveMeasuredLevel(RenderLevel.RICH)
        afterwards()
        store.saveSetting(RenderSetting.LIGHT)
        afterwards()
        // Hidden by the setting, as another setting of the device and the same choice made twice are by themselves.
        store.saveMeasuredLevel(RenderLevel.STANDARD)
        store.saveBenchVersionCode(42L)
        store.saveSetting(RenderSetting.LIGHT)
        afterwards()
        store.saveSetting(RenderSetting.AUTOMATIC)
        afterwards()

        assertEquals(listOf(RenderLevel.STANDARD, RenderLevel.RICH, RenderLevel.LIGHT, RenderLevel.STANDARD), levels)
        assertEquals(listOf(RenderSetting.AUTOMATIC, RenderSetting.LIGHT, RenderSetting.AUTOMATIC), settings)
    }

    @Test
    fun unreadableValuesFallBackToAutomaticAndARecomputedLevel() = runTest {
        settings.put(RenderLevelStore.SETTING_KEY, "turbo")
        settings.put(RenderLevelStore.LEVEL_KEY, "ultra")
        val store = store()

        assertEquals(RenderSetting.AUTOMATIC, store.loadSetting())
        assertNull(store.loadMeasuredLevel())
    }

    @Test
    fun theBenchVersionCodeIsAbsentThenRoundTripsUnderItsKey() = runTest {
        val store = store()
        assertNull(store.loadBenchVersionCode())

        store.saveBenchVersionCode(42L)

        assertEquals(42L, store.loadBenchVersionCode())
        assertEquals("render_bench_version_code", RenderLevelStore.BENCH_VERSION_KEY)
        assertEquals("42", settings.get(RenderLevelStore.BENCH_VERSION_KEY))
    }

    @Test
    fun anUnreadableBenchVersionCodeReadsAbsentSoTheBenchRunsAgain() = runTest {
        settings.put(RenderLevelStore.BENCH_VERSION_KEY, "v2")

        assertNull(store().loadBenchVersionCode())
    }

    @Test
    fun lowerToTakesTheMeasuredLevelDownAndStaysAutomatic() = runTest {
        val store = store()
        store.saveMeasuredLevel(RenderLevel.RICH)

        store.lowerTo(RenderLevel.STANDARD)

        assertEquals(RenderLevel.STANDARD, store.loadMeasuredLevel())
        assertEquals(RenderSetting.AUTOMATIC, store.loadSetting())
    }

    @Test
    fun lowerToChangesAManualSettingToTheLowerLevel() = runTest {
        val store = store()
        store.saveSetting(RenderSetting.STANDARD)
        store.saveMeasuredLevel(RenderLevel.RICH)

        store.lowerTo(RenderLevel.LIGHT)

        assertEquals(RenderSetting.LIGHT, store.loadSetting())
        assertEquals(RenderLevel.RICH, store.loadMeasuredLevel())
    }

    @Test
    fun theRefusalOfAProposalIsKeptUnderItsDeviceSettingKey() = runTest {
        val store = store()
        assertNull(store.loadProposalSleep())

        store.saveProposalSleep(Instant.fromEpochSeconds(1_800_000_000))

        assertEquals(Instant.fromEpochSeconds(1_800_000_000), store.loadProposalSleep())
        assertEquals("1800000000000", settings.get(RenderLevelStore.PROPOSAL_SLEEP_KEY))
        settings.put(RenderLevelStore.PROPOSAL_SLEEP_KEY, "not a time")
        assertNull(store.loadProposalSleep())
    }
}
