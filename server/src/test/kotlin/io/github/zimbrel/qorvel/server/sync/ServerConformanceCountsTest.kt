package io.github.zimbrel.qorvel.server.sync

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.JUnitCore

/** What the server's store plays of the conformance suite, counted: the one case left is the fork of a storage without compare-and-swap, which this one is not. */
class ServerConformanceCountsTest {
    @Test
    fun theStorePlaysTheWholeSuiteButTheForkOfAStorageWithoutCompareAndSwap() {
        val r = JUnitCore().run(ServerStoreConformanceTest::class.java)
        assertEquals(0, r.failureCount)
        assertEquals(39, r.runCount)
        assertEquals(1, r.assumptionFailureCount)
    }

    @Test
    fun theCasesOfTheWordsAreAllPlayed() {
        val r = JUnitCore().run(ServerRecoveryConformanceTest::class.java)
        assertEquals(0, r.failureCount)
        assertEquals(10, r.runCount)
        assertEquals(0, r.assumptionFailureCount)
    }
}
