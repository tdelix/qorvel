package io.github.zimbrel.qorvel.tv.player

import io.github.zimbrel.qorvel.tv.player.relay.StreamRelay
import java.util.concurrent.atomic.AtomicLong
import okhttp3.OkHttpClient

/**
 * [LocalStreams] over the relay the phone and the TV have, which refuses besides what mpv would open by itself.
 *
 * @param okHttp the client of the app for the streams, neither changed nor closed.
 * @param userAgent for a channel that has none of its own.
 * @param gate shared by all that opens a stream in the app: the one before is closed when another opens, be it of another engine.
 */
internal class RelayStreams(okHttp: OkHttpClient, userAgent: String, private val gate: StreamGate) : LocalStreams {
    private val relay = StreamRelay(okHttp, userAgent, gate, isForMpv = true)

    override fun serve(item: PlaybackItem, received: AtomicLong, onFailure: (PlaybackState.Failed) -> Unit): String? =
        relay.serve(item, gate.ticket(), received, onFailure)

    override val givesParts: Boolean? get() = relay.givesParts

    /** Those to the engine too, at once: mpv does not wait for the end of a stream to stop. */
    override fun leave() = relay.leave().close()

    override fun close() = relay.close()
}
