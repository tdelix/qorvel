package io.github.zimbrel.qorvel.tv.player

import java.util.concurrent.atomic.AtomicLong

/**
 * Gives an engine with a network of its own the streams from an address of this computer, and asks the real ones itself: one stream at a
 * time, with the headers of the channel, and no real address where a library may log it. Called on one thread.
 */
interface LocalStreams : AutoCloseable {
    /**
     * The local address of [item], in the place of the one before; null when it cannot be asked for. Its bytes are added to [received];
     * [onFailure] is called once, on any thread, when it can no longer be read. Asked there as a proxy is, for whatever address, it gives nothing
     * but the stream.
     */
    fun serve(item: PlaybackItem, received: AtomicLong, onFailure: (PlaybackState.Failed) -> Unit): String?

    /** Whether the server of the stream gives it in parts, null until it said. */
    val givesParts: Boolean?

    /** Closes the connections of the stream under way: they are once this returns. */
    fun leave()
}
