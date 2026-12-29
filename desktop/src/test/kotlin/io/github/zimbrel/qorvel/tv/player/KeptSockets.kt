package io.github.zimbrel.qorvel.tv.player

import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.SocketFactory

/** The connections of a client, for the one closed to be known at once, where its server sees it a little later. */
internal class KeptSockets : SocketFactory() {
    private val made = CopyOnWriteArrayList<Socket>()

    val open: Int get() = made.count { !it.isClosed }

    override fun createSocket(): Socket = Socket().also(made::add)
    override fun createSocket(host: String, port: Int) = error("not asked for")
    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int) = error("not asked for")
    override fun createSocket(host: InetAddress, port: Int) = error("not asked for")
    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int) = error("not asked for")
}
