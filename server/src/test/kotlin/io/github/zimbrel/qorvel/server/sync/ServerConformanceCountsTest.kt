package io.github.zimbrel.qorvel.server.sync

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.JUnitCore

/** What the server's store plays of the conformance suite, counted: the rest waits for the routes that give it the capability. */
class ServerConformanceCountsTest {
    @Test
    fun theStoreContractPlaysFourteenCasesAndSkipsThirteen() {
        val r = JUnitCore().run(ServerStoreConformanceTest::class.java)
        assertEquals(0, r.failureCount)
        assertEquals(13, r.assumptionFailureCount)
    }

    @Test
    fun theRecoveryCasesAreAllFourPlayed() {
        val r = JUnitCore().run(ServerRecoveryConformanceTest::class.java)
        assertEquals(0, r.failureCount)
        assertEquals(0, r.assumptionFailureCount)
    }
}
