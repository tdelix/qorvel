package io.github.zimbrel.qorvel.server.sync

import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LimitersTest {
    private val clock = ManualClock()

    @Test
    fun anIpv6AddressCountsWithItsNetworkAndAnIpv4OneAlone() {
        val network = TrustedProxies.networkOf("2001:db8:1:2:aaaa::1")
        assertEquals(network, TrustedProxies.networkOf("2001:db8:1:2:ffff:1:2:3"))
        assertNotEquals(network, TrustedProxies.networkOf("2001:db8:1:3::1"))
        assertEquals("203.0.113.7", TrustedProxies.networkOf("203.0.113.7"))
        assertEquals("not an address", TrustedProxies.networkOf("not an address"))
    }

    @Test
    fun theTablesDoNotGrowPastTheirBoundAndEmptyWithTime() {
        val failures = FailureLimiter(3, 60_000, clock)
        val requests = RequestLimiter(3, 60_000, clock)
        repeat(FailureLimiter.MAX_KEYS + 500) { failures.recordFailure("$it"); requests.hit("$it") }
        assertEquals(FailureLimiter.MAX_KEYS, failures.size())
        assertEquals(RequestLimiter.MAX_KEYS, requests.size())
        clock.advance(Duration.ofMinutes(2))
        failures.recordFailure("last")
        requests.hit("last")
        assertEquals(listOf(1, 1), listOf(failures.size(), requests.size()))
    }

    @Test
    fun whoeverIsBlockedStaysSoWhileOthersFail() {
        val failures = FailureLimiter(3, 60_000, clock)
        repeat(3) { failures.recordFailure("blocked") }
        repeat(1_000) { failures.recordFailure("$it") }
        assertNotNull(failures.retryAfterSeconds("blocked"))
        assertTrue(failures.retryAfterSeconds("0") == null)
    }
}
