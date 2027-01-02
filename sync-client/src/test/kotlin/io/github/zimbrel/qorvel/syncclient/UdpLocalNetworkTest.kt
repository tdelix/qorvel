package io.github.zimbrel.qorvel.syncclient

import io.github.zimbrel.qorvel.core.crypto.isAddressAtHome
import java.net.NetworkInterface
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Over the network of the machine, to itself. */
class UdpLocalNetworkTest {
    private val network = UdpLocalNetwork()

    private suspend fun port() = network.listen().also { assumeTrue("this machine is on no network of a home", it != null) }!!

    @Test
    fun aMessageGoesToOnePortAsItIs() = runBlocking {
        port().use { port ->
            assertTrue(isAddressAtHome(port.address))
            val message = ByteArray(1_200) { it.toByte() }
            val heard = async { withTimeout(5.seconds) { port.receive() } }
            assertTrue(network.send(message, port.address, port.port))
            assertArrayEquals(message, heard.await().bytes)
            assertArrayEquals(port.address, heard.await().from)
            assertFalse("$port" in "${heard.await()}")
        }
    }

    /** Whoever reads it is to see that it is none of ours. */
    @Test
    fun whatIsLongerThanAnyMessageIsCut() = runBlocking {
        port().use { port ->
            assertTrue(network.send(ByteArray(5_000), port.address, port.port))
            assertEquals(1_500, withTimeout(5.seconds) { port.receive() }.bytes.size)
        }
    }

    @Test
    fun aPortThatIsClosedHearsNothing() = runBlocking {
        val port = port()
        port.close()
        assertNull(withTimeoutOrNull(500.milliseconds) { port.receive() })
    }

    @Test
    fun nothingGoesElsewhereNorToEverybody() = runBlocking {
        assertFalse(network.send(ByteArray(10), byteArrayOf(8, 8, 8, 8), 40_000))
        assertFalse(network.send(ByteArray(10), byteArrayOf(127, 0, 0, 1), 40_000))
        val everybody = NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }.flatMap { it.interfaceAddresses }.mapNotNull { it.broadcast?.address }
        for (address in everybody) {
            assertTrue(network.isBroadcast(address))
            assertFalse(network.send(ByteArray(10), address, 40_000))
        }
        assertFalse(network.isBroadcast(byteArrayOf(192.toByte(), 168.toByte(), 77, 1)))
    }

    /** As Android does on the thread of the screen: whoever sends is told that nothing left. */
    @Test
    fun whatTheSystemRefusesIsNotSent() = runBlocking {
        port().use { port -> assertFalse(network.send(ByteArray(10), port.address, port = 70_000)) }
    }

    /** Android asks the user first. */
    @Test
    fun nothingIsUsedThatTheSystemDoesNotLet() = runBlocking {
        val refused = UdpLocalNetwork { false }
        assertNull(refused.listen())
        port().use { assertFalse(refused.send(ByteArray(10), it.address, it.port)) }
    }
}
