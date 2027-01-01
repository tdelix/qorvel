package io.github.zimbrel.qorvel.tv.vault

import java.time.Duration
import kotlin.time.Duration.Companion.hours
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSystemClock

@RunWith(RobolectricTestRunner::class)
class SinceBootTest {
    /** A storage that was left alone when the device went to sleep is asked again when it wakes. */
    @Test
    fun theTimeThatADeviceSleepsGoesBy() {
        val asleep = SinceBoot.markNow()
        ShadowSystemClock.simulateDeepSleep(Duration.ofHours(8))
        assertTrue("${asleep.elapsedNow()}", asleep.elapsedNow() >= 8.hours)
    }
}
