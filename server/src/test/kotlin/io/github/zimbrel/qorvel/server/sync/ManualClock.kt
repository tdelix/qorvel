package io.github.zimbrel.qorvel.server.sync

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/** A clock that only moves when told to, for what happens after days. */
class ManualClock(private var now: Long = 1_800_000_000_000L) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId?): Clock = this

    override fun instant(): Instant = Instant.ofEpochMilli(now)

    fun advance(by: Duration) {
        now += by.toMillis()
    }
}
