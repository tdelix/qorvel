package io.github.zimbrel.qorvel.tv.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.zimbrel.qorvel.core.vault.LocalPort
import io.github.zimbrel.qorvel.syncclient.UdpLocalNetwork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Duration.Companion.seconds

/** The local network by the classes of the device, whose system lets no message leave from the thread of the screen. */
@RunWith(AndroidJUnit4::class)
class LocalNetworkInstrumentedTest {
    private val network = UdpLocalNetwork()
    private val message = ByteArray(1_200) { it.toByte() }

    private fun onAPort(body: suspend (LocalPort) -> Unit) = runBlocking {
        val port = withContext(Dispatchers.IO) { network.listen() }
        assumeTrue("this device is on no network of a home", port != null)
        port!!.use { body(it) }
    }

    @Test
    fun aMessageLeavesFromAnotherThreadThanThatOfTheScreen() = onAPort { port ->
        assertTrue(withContext(Dispatchers.IO) { network.send(message, port.address, port.port) })
        assertArrayEquals(message, withTimeout(5.seconds) { port.receive() }.bytes)
    }

    @Test
    fun fromTheScreenItIsRefusedAndNothingFalls() = onAPort { port ->
        assertFalse(withContext(Dispatchers.Main) { network.send(message, port.address, port.port) })
    }
}
