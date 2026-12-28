package io.github.zimbrel.qorvel.tv.device

import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.device.RenderLevelStore
import io.github.zimbrel.qorvel.tv.InstrumentedQorvelApplication
import io.github.zimbrel.qorvel.tv.MainActivity
import io.github.zimbrel.qorvel.tv.QorvelApplication
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Clock

/** The first-launch bench on the real rendering of API 24: run by MainActivity, its result stored. */
@RunWith(AndroidJUnit4::class)
class RenderBenchInstrumentedTest {

    @Test
    fun theBenchRunsAtLaunchAndStoresALevel() = runBlocking {
        val graph = ApplicationProvider.getApplicationContext<QorvelApplication>().graph
        // The runner's application: this launch must not ask GitHub for an update.
        assertTrue(ApplicationProvider.getApplicationContext<QorvelApplication>() is InstrumentedQorvelApplication)
        val settings = DeviceSettingStore(graph.database.await(), Clock.System)
        val store = RenderLevelStore(settings, Dispatchers.IO)
        // Another version's bench, and no readable level left by an earlier run: this launch must store one.
        store.saveBenchVersionCode(NO_VERSION)
        withContext(Dispatchers.IO) { settings.put(RenderLevelStore.LEVEL_KEY, NO_LEVEL) }
        assertNull(store.loadMeasuredLevel())
        assertTrue(graph.renderLevels.await().benchDue())

        ActivityScenario.launch(MainActivity::class.java).use {
            // A 3 s bench (8 s at most, its limit), plus the emulator's launch.
            withTimeout(TIMEOUT_MS) {
                graph.preparation.step.first { it == Preparation.Step.DONE }
                while (graph.renderLevels.await().benchDue()) delay(POLL_MS)
            }
        }

        assertNotNull(store.loadMeasuredLevel())
    }

    private companion object {
        const val NO_VERSION = -1L
        const val NO_LEVEL = "none"
        const val TIMEOUT_MS = 15_000L
        const val POLL_MS = 100L
    }
}
