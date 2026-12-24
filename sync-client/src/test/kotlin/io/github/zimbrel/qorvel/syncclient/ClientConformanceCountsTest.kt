package io.github.zimbrel.qorvel.syncclient

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.Description
import org.junit.runner.JUnitCore
import org.junit.runner.notification.Failure
import org.junit.runner.notification.RunListener

/** What the client plays of the suite, counted: all but the fork case of a storage without compare-and-swap, which the server is not. */
class ClientConformanceCountsTest {
    @Test
    fun theClientPlaysTheWholeSuiteThroughHttpButTheForkOfAStorageWithoutCompareAndSwap() {
        val begun = mutableSetOf<String>()
        val skipped = mutableListOf<String>()
        val listener = object : RunListener() {
            override fun testStarted(description: Description) {
                begun += description.methodName
            }

            override fun testAssumptionFailure(failure: Failure) {
                skipped += failure.description.methodName
            }
        }
        val r = JUnitCore().apply { addListener(listener) }.run(ClientConformanceTest::class.java)
        assertEquals(0, r.failureCount)
        assertEquals(listOf("withoutCompareAndSwapAForkKeepsBothBranchesForTheSignedRuleToResolve"), skipped)
        assertEquals(31, (begun - skipped).size)
    }
}
