package io.github.zimbrel.qorvel.core.resume

import io.github.zimbrel.qorvel.core.db.MovieResume
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class StillPlayingTest {
    private fun stopped(at: Long, on: String?) = MovieResume(5_000, 60_000, updatedAt = at, stoppedOn = on)

    @Test
    fun anotherDeviceMayStillPlayForAMinuteAfterItToldWhereItIs() {
        val now = 1_000_000L
        assertEquals(
            listOf(true, true, true, false, false),
            listOf(now + 30_000, now, now - 59_999, now - 60_000, 0).map { stopped(it, "Bedroom").mayStillPlayElsewhere(now) },
        )
        assertEquals(true, stopped(now, "").mayStillPlayElsewhere(now), "whatever its name")
        assertFalse(stopped(now, on = null).mayStillPlayElsewhere(now), "this device")
    }
}
