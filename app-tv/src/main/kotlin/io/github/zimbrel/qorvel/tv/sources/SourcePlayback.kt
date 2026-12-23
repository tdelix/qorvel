package io.github.zimbrel.qorvel.tv.sources

import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.db.CacheRead
import io.github.zimbrel.qorvel.core.db.ChannelStore
import io.github.zimbrel.qorvel.core.model.Channel
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.ShortProgramme
import io.github.zimbrel.qorvel.core.sources.SourceReader
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import kotlin.time.Duration

/** The channel left the list, or no longer decrypts: the source is to be opened again. */
class ChannelUnavailable : Exception("channel not in the cache")

/**
 * Gives the channels of one open source to the player. One [reader] for all of them: a Stalker portal's
 * token lives in it, and a new one would open a session at each zap.
 *
 * @param offset added to the times of the programmes of the source.
 */
class SourcePlayback(
    private val sourceId: String,
    private val offset: Duration,
    private val reader: SourceReader,
    private val secrets: SourceSecrets,
    private val store: ChannelStore,
) {
    /** What its provider says is on now and next on channel [key], null when that takes a session and none is open. Fails as its reader does. */
    suspend fun shortGuide(key: String): List<ShortProgramme>? =
        reader.shortGuide(key, secrets)?.map { it.copy(start = it.start + offset, stop = it.stop + offset) }

    /**
     * What channel [key] showed over [slot], past what was [seen] of it, its address composed now; null when its provider does not have
     * it. Fails as [channel] does.
     */
    suspend fun replay(key: String, slot: ReplaySlot, seen: Duration): Replay? {
        val channel = read(key)
        val from = if (reader.replaysFromAnyTime) seen else Duration.ZERO
        val url = reader.replayUrl(channel, ReplaySlot(slot.start + from, slot.end), secrets) ?: return null
        return Replay(Channel(name = channel.name, streamUrl = url, attributes = channel.headers), from, reader.replaysFromAnyTime)
    }

    /** What plays a replay, which starts [from] so far in its programme, [fromAnyTime] if its provider can start within one. */
    class Replay(val channel: Channel, val from: Duration, val fromAnyTime: Boolean)

    /** Channel [key] with its address composed now, never kept. Fails with [ChannelUnavailable] or as its reader does. */
    suspend fun channel(key: String): Channel {
        val channel = read(key)
        return Channel(name = channel.name, streamUrl = reader.playbackUrl(channel.stream, secrets), attributes = channel.headers)
    }

    private suspend fun read(key: String): ReadChannel = (store.channel(sourceId, key) as? CacheRead.Readable)?.value ?: throw ChannelUnavailable()
}
