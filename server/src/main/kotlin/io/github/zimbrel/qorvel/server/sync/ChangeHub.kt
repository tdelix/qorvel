package io.github.zimbrel.qorvel.server.sync

import kotlinx.coroutines.channels.Channel

/** What a stream says: that something changed, never what. */
object ChangeEvent {
    const val ENTRIES = "entries"
    const val SNAPSHOT = "snapshot"
    const val KEYRING = "keyring"
}

/** One open stream: the kinds of change not yet told, and a signal that wakes the writer. */
class Subscriber internal constructor(val vault: String, val device: String, private val hub: ChangeHub) {
    private val pending = LinkedHashSet<String>()
    internal val signal = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    var closed = false
        private set

    internal fun offer(event: String) {
        synchronized(pending) { pending += event }
        signal.trySend(Unit)
    }

    /** The kinds of change since the last call, each once, in the order they came. */
    fun drain(): List<String> = synchronized(pending) { pending.toList().also { pending.clear() } }

    internal fun shut() {
        closed = true
        signal.close()
    }

    fun close() = hub.unsubscribe(this)
}

/**
 * The open streams of this process, by vault. A write tells the streams of its vault; a revocation closes those of the device.
 * Two processes on one file would not hear each other: the server is one process.
 */
class ChangeHub(private val maxPerDevice: Int = 8) {
    private val streams = HashMap<String, MutableSet<Subscriber>>()

    /**
     * A new stream for the device. The oldest one of a device that has [maxPerDevice] already ends: a connection that died without a word may hold its place for a quarter
     * of an hour, and the device would hear of nothing meanwhile.
     */
    fun subscribe(vault: String, device: String): Subscriber {
        val (added, oldest) = synchronized(streams) {
            val held = streams[vault].orEmpty().filter { it.device == device }
            val added = Subscriber(vault, device, this)
            streams.getOrPut(vault) { LinkedHashSet() } += added
            added to held.dropLast(maxPerDevice - 1)
        }
        oldest.forEach { unsubscribe(it) }
        return added
    }

    internal fun unsubscribe(subscriber: Subscriber) {
        synchronized(streams) {
            streams[subscriber.vault]?.let {
                it -= subscriber
                if (it.isEmpty()) streams -= subscriber.vault
            }
        }
        subscriber.shut()
    }

    fun publish(vault: String, event: String) {
        val targets = synchronized(streams) { streams[vault]?.toList().orEmpty() }
        targets.forEach { it.offer(event) }
    }

    /** Closes the streams of a device: its token is revoked. */
    fun revoke(vault: String, device: String) {
        val targets = synchronized(streams) { streams[vault]?.filter { it.device == device }.orEmpty() }
        targets.forEach { unsubscribe(it) }
    }

    /** The devices of [vault] that listen. */
    fun listeners(vault: String): Set<String> = synchronized(streams) { streams[vault]?.mapTo(HashSet()) { it.device }.orEmpty() }

    fun openStreams(): Int = synchronized(streams) { streams.values.sumOf { it.size } }
}
