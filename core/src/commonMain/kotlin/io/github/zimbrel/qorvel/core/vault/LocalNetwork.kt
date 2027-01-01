package io.github.zimbrel.qorvel.core.vault

/** The network at home of this device, by which one that shows a QR code hears from the one that read it (`pairing-v1.md` § 3, case 2). What goes there is never in a journal. */
interface LocalNetwork {
    /** Where this device can be reached from now on. Null when nothing reaches it, or when it may not listen. The caller closes it. */
    suspend fun listen(): LocalPort?

    /** Sends [message] once to [port] of [address], and to nobody else. False when it did not leave: it may get lost all the same. */
    suspend fun send(message: ByteArray, address: ByteArray, port: Int): Boolean

    /** Whether [address] is that of everybody on a network of this device. */
    fun isBroadcast(address: ByteArray): Boolean
}

/** What this device hears at [port] of its [address] alone. */
interface LocalPort : AutoCloseable {
    val address: ByteArray
    val port: Int

    /** Waits for the next message, whoever sends it. */
    suspend fun receive(): HeardMessage
}

class HeardMessage(val bytes: ByteArray, val from: ByteArray) {
    override fun toString(): String = "HeardMessage(hidden)"
}
