package io.github.zimbrel.qorvel.core.update

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.FixedClock
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The channel of this device and its default. */
class UpdateChannelStoreTest {

    private val driver = inMemoryDriver()
    private val settings = DeviceSettingStore(createDatabase(driver), FixedClock(FIXED_INSTANT))

    @AfterTest
    fun closeDriver() = driver.close()

    private fun TestScope.store(versionName: String) =
        UpdateChannelStore(settings, StandardTestDispatcher(testScheduler), versionName)

    @Test
    fun anInstalledRcFollowsTheTestChannelUntilTheUserChooses() = runTest {
        assertEquals(UpdateChannel.TEST, store("0.1.0-rc1").load())
        assertEquals(UpdateChannel.TEST, store("0.1.0-rc.12").load())
        assertEquals(UpdateChannel.TEST, store("0.1.0-RC2").load())
    }

    @Test
    fun anyOtherVersionFollowsTheStableChannel() = runTest {
        listOf("0.1.0", "", "0.1.0-arch").forEach { assertEquals(UpdateChannel.STABLE, store(it).load(), it) }
    }

    @Test
    fun theChoiceWinsOverTheDefaultAndOutlivesTheProcess() = runTest {
        store("0.1.0-rc1").save(UpdateChannel.STABLE)
        assertEquals(UpdateChannel.STABLE, store("0.1.0-rc2").load())

        store("0.1.0").save(UpdateChannel.TEST)
        assertEquals(UpdateChannel.TEST, store("0.2.0").load())
    }

    @Test
    fun anUnreadableChoiceReadsAsTheDefault() = runTest {
        settings.put(UpdateChannelStore.SETTING_KEY, "nightly")

        assertEquals(UpdateChannel.STABLE, store("0.1.0").load())
        assertEquals(UpdateChannel.TEST, store("0.1.0-rc1").load())
    }
}
