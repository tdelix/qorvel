package io.github.zimbrel.qorvel.syncclient

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.JUnitCore

/** What the client plays of the suite, counted: all but the fork case of a storage without compare-and-swap, which the server is not. */
class ClientConformanceCountsTest {
    @Test
    fun theClientPlaysTwentySixCasesOfTwentySevenThroughHttp() {
        val r = JUnitCore().run(ClientConformanceTest::class.java)
        assertEquals(0, r.failureCount)
        assertEquals(27, r.runCount)
        assertEquals(1, r.assumptionFailureCount)
    }
}
