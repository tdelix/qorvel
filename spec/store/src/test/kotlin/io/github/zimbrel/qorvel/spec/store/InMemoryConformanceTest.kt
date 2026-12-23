package io.github.zimbrel.qorvel.spec.store

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class ManualClock(private var now: Long = 1_800_000_000_000L) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC
    override fun withZone(zone: ZoneId?): Clock = this
    override fun instant(): Instant = Instant.ofEpochMilli(now)
    fun advance(by: Duration) {
        now += by.toMillis()
    }
}

private fun inMemory(conditional: Boolean): Subject {
    val vault = Sealed.id()
    val first = Sealed.keyring(vault, 1)
    val clock = ManualClock()
    val hash = Sealed.hash()
    val store = InMemorySyncStore(first, hash, clock, conditional)
    val common = setOf(
        Capability.Journal, Capability.Blobs, Capability.Snapshots, Capability.KeyringRead, Capability.KeyringSwap, Capability.ControlledClock,
    )
    return Subject(store, vault, first, if (conditional) common + Capability.ConditionalKeyring else common, clock::advance, store, hash)
}

/** The reference storage, with compare-and-swap on its keyring. */
class InMemoryConformanceTest : StoreConformance() {
    override fun subject() = inMemory(conditional = true)
}

/** The same storage without compare-and-swap: the cases that need it are skipped and the fork variant is played. */
class InMemoryWithoutCasConformanceTest : StoreConformance() {
    override fun subject() = inMemory(conditional = false)
}

class InMemoryRecoveryConformanceTest : RecoveryConformance() {
    override fun subject() = inMemory(conditional = true)
}
