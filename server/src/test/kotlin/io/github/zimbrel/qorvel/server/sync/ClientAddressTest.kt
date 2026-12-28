package io.github.zimbrel.qorvel.server.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which address a request counts as, with or without a proxy that is declared. */
class ClientAddressTest {
    private val proxies = TrustedProxies.of("172.18.0.0/16", "10.1.2.3", "fd00::/8")

    @Test
    fun noProxyIsDeclaredByDefaultAndTheHeaderIsThenIgnored() {
        assertEquals("203.0.113.5", TrustedProxies.NONE.clientOf("203.0.113.5", listOf("198.51.100.1")))
        assertEquals("172.18.0.2", TrustedProxies.NONE.clientOf("172.18.0.2", listOf("198.51.100.1")))
    }

    @Test
    fun theHeaderCountsOnlyFromADeclaredProxy() {
        assertEquals("198.51.100.1", proxies.clientOf("172.18.0.2", listOf("198.51.100.1")))
        assertEquals("198.51.100.1", proxies.clientOf("10.1.2.3", listOf("198.51.100.1")))
        assertEquals("198.51.100.1", proxies.clientOf("fd00::5", listOf("198.51.100.1")))
        assertEquals("203.0.113.5", proxies.clientOf("203.0.113.5", listOf("198.51.100.1")))
        assertEquals("172.19.0.2", proxies.clientOf("172.19.0.2", listOf("198.51.100.1")))
    }

    @Test
    fun theRightmostAddressThatIsNotAProxyIsTheVisitor() {
        assertEquals("198.51.100.1", proxies.clientOf("172.18.0.2", listOf("1.2.3.4, 198.51.100.1, 172.18.0.9")))
        assertEquals("198.51.100.1", proxies.clientOf("172.18.0.2", listOf("1.2.3.4", "198.51.100.1")))
        // Everything is a proxy, or nothing readable: the address of the connection.
        assertEquals("172.18.0.2", proxies.clientOf("172.18.0.2", listOf("172.18.0.9")))
        assertEquals("172.18.0.2", proxies.clientOf("172.18.0.2", emptyList()))
        assertEquals("172.18.0.2", proxies.clientOf("172.18.0.2", listOf("not an address")))
        assertEquals("172.18.0.2", proxies.clientOf("172.18.0.2", listOf("198.51.100.1, garbage")))
    }

    @Test
    fun addressesAreWrittenOneWay() {
        assertEquals("2001:db8:0:0:0:0:0:1", proxies.clientOf("172.18.0.2", listOf("2001:DB8::1")))
        assertTrue(proxies.contains("fd00:0:0:0:0:0:0:1"))
        assertFalse(proxies.contains("fe80::1"))
    }

    @Test
    fun aDeclarationThatIsNoAddressIsRefused() {
        listOf("0.0.0.0/0", "::/0", "128.0.0.0/7", "proxy.local", "10.0.0.1/33", "10.0.0.256", "::1/129", "").forEach {
            assertTrue(it, runCatching { TrustedProxies.of(it) }.isFailure)
        }
    }
}
