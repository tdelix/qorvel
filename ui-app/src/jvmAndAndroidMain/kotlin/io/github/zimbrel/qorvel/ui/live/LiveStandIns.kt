package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.tv.live.LiveState
import io.github.zimbrel.qorvel.tv.live.StreamServer
import kotlin.time.ComparableTimeMark

/**
 * The channels of other sources that may play in place of one that fails, someone having said that they are the same: [of] a channel, in the order
 * they are tried, [sourceOf] telling which source one is of and [serverOf] the server it is asked of, null for one that is gone.
 */
class LiveStandIns<C : Any>(val of: suspend (C) -> List<C>, val sourceOf: (C) -> Any, val serverOf: suspend (C) -> StreamServer?) {
    /** When each was last tried: kept from one session to the next, a live closed and opened again asks nothing sooner. */
    internal val tried: MutableMap<C, ComparableTimeMark> = HashMap()
}

/** What the stream is of: the channel asked for, or the one that plays in its place. */
val <C : Any> LiveState<C>.played: C get() = variant?.takeIf { replay == null } ?: channel
