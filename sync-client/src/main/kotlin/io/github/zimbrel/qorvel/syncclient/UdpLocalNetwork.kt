package io.github.zimbrel.qorvel.syncclient

import io.github.zimbrel.qorvel.core.crypto.isAddressAtHome
import io.github.zimbrel.qorvel.core.vault.HeardMessage
import io.github.zimbrel.qorvel.core.vault.LocalNetwork
import io.github.zimbrel.qorvel.core.vault.LocalPort
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.StandardSocketOptions
import java.nio.ByteBuffer
import java.nio.channels.DatagramChannel
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay

/**
 * The local network of a device, in single datagrams: a message goes to one address, never to everybody, and nothing is answered. No thread waits for what comes.
 *
 * @param mayUse whether the system lets the app reach the devices of the home: looked at each time, for the user may change it.
 */
class UdpLocalNetwork(private val mayUse: () -> Boolean = { true }) : LocalNetwork {
    override suspend fun listen(): LocalPort? {
        val address = if (mayUse()) ownAddress() else null
        return address?.let { opened { bind(InetSocketAddress(it, 0)) } }?.let(::UdpPort)
    }

    /** That of a network that is on, IPv4 first: a tunnel is no network of the home. */
    private fun ownAddress(): InetAddress? = networks().filter { !it.isPointToPoint }.flatMap { it.inetAddresses.toList() }
        .filter { isAddressAtHome(it.address) }.minByOrNull { (if (it.address.size == IPV4_BYTES) 0 else 2) + if (it.isLinkLocalAddress) 1 else 0 }

    override suspend fun send(message: ByteArray, address: ByteArray, port: Int): Boolean {
        if (!mayUse() || !isAddressAtHome(address) || isBroadcast(address)) return false
        // The system refuses to send to everybody unless it is asked to let it, which it never is.
        val channel = opened { setOption(StandardSocketOptions.SO_BROADCAST, false) } ?: return false
        return try {
            channel.use { it.send(ByteBuffer.wrap(message), InetSocketAddress(InetAddress.getByAddress(address), port)) == message.size }
        } catch (_: IOException) {
            false
        } catch (_: RuntimeException) {
            // The system refuses it: to this app, or to this thread. No cancellation comes by here, for nothing above waits.
            false
        }
    }

    override fun isBroadcast(address: ByteArray): Boolean = networks().flatMap { it.interfaceAddresses }.any { it.broadcast?.address?.contentEquals(address) == true }

    /** None where the system does not say. */
    private fun networks(): List<NetworkInterface> = try {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().filter { it.isUp && !it.isLoopback }
    } catch (_: IOException) {
        emptyList()
    }

    /** Null when the system gives none. */
    private fun opened(set: DatagramChannel.() -> Unit): DatagramChannel? {
        var channel: DatagramChannel? = null
        return try {
            DatagramChannel.open().also { channel = it }.apply {
                configureBlocking(false)
                set()
            }
        } catch (_: IOException) {
            channel?.close()
            null
        } catch (_: SecurityException) {
            channel?.close()
            null
        }
    }

    private companion object {
        const val IPV4_BYTES = 4
    }
}

private class UdpPort(private val channel: DatagramChannel) : LocalPort {
    private val bound = channel.localAddress as InetSocketAddress
    override val address: ByteArray = bound.address.address
    override val port: Int = bound.port

    /** What does not fit is cut, and refused by whoever reads it: this is more than any message has. */
    private val buffer = ByteBuffer.allocate(LARGEST)

    /** It waits for nothing more once the port is closed: whoever waits is cancelled. */
    override suspend fun receive(): HeardMessage {
        while (true) {
            buffer.clear()
            val from = try {
                channel.receive(buffer) as InetSocketAddress?
            } catch (_: IOException) {
                null
            }
            if (from != null) return HeardMessage(buffer.array().copyOf(buffer.position()), from.address.address)
            delay(LOOKING_AGAIN)
        }
    }

    override fun close() = channel.close()

    private companion object {
        const val LARGEST = 1_500
        val LOOKING_AGAIN = 200.milliseconds
    }
}
