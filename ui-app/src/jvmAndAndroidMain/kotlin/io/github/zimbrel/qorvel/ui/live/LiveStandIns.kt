package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.tv.live.LiveState
import io.github.zimbrel.qorvel.tv.live.StreamServer
import kotlin.time.ComparableTimeMark
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * What may play in place of a channel that fails: first the other qualities of its line, all those of the line as [qualitiesOf] follows them in the order they
 * are played, then the channels of other sources that someone said are the same: [of] a channel, in the order they are tried, [sourceOf] telling which source
 * one is of and [serverOf] the server it is asked of, null for one that is gone. [followed] are those that [of] tells, as they change. Both
 * are null as long as nothing is known, which is not to have none.
 */
class LiveStandIns<C : Any>(
    val of: suspend (C) -> List<C>, val sourceOf: (C) -> Any, val serverOf: suspend (C) -> StreamServer?, val qualitiesOf: (C) -> Flow<List<C>?> = { flowOf(emptyList()) },
    val followed: (C) -> Flow<List<C>?> = { flowOf(emptyList()) },
) {
    /** When each was last tried: kept from one session to the next, a live closed and opened again asks nothing sooner. */
    internal val tried: MutableMap<C, ComparableTimeMark> = HashMap()
}

/** What the stream is of: the channel asked for, or the one that plays in its place. */
val <C : Any> LiveState<C>.played: C get() = variant?.takeIf { replay == null } ?: channel
