package io.github.zimbrel.qorvel.tv.db

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.db.createDatabase
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.time.Clock

@RunWith(RobolectricTestRunner::class)
class DriverFactoryConcurrencyTest {

    /** An import writes while the user opens the app and reads a list. */
    @Test
    fun aRunningWriteHoldsNoReadBack() {
        val driver = DriverFactory(ApplicationProvider.getApplicationContext<Context>(), "concurrency-test.db").createDriver()
        val database = createDatabase(driver)
        val settings = DeviceSettingStore(database, Clock.System)
        settings.put("key", "before")
        val reader = Executors.newSingleThreadExecutor()
        try {
            val read = database.transactionWithResult {
                settings.put("key", "during")
                reader.submit<String?> { settings.get("key") }.get(5, TimeUnit.SECONDS)
            }
            assertEquals("before", read)
            assertEquals("during", reader.submit<String?> { settings.get("key") }.get(5, TimeUnit.SECONDS))
        } finally {
            reader.shutdownNow()
            driver.close()
        }
    }
}
