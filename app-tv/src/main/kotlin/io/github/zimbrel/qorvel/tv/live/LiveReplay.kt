package io.github.zimbrel.qorvel.tv.live

import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import kotlin.time.Duration

/**
 * A programme of the past that plays in place of the live. [slot] is when its channel showed it; [title] is null when the guide has none.
 * Two are never equal: the same programme asked for again plays from its beginning.
 */
class LiveReplay(val slot: ReplaySlot, val title: String?)

/**
 * What plays a replay, [from] so far in its programme: not all that was asked to be passed may be.
 *
 * @param fromAnyTime whether its provider can start within a programme, and not at its beginning only.
 */
class ReplayItem(val item: PlaybackItem, val from: Duration, val fromAnyTime: Boolean = true)

/** How much of it was seen once it [played] so long, from 0 to 1. */
internal fun LiveReplay.progress(played: Duration): Float = (played / (slot.end - slot.start)).toFloat().coerceIn(0f, 1f)

/** [replay] from its beginning, on the channel that showed it; the live comes after it. */
fun <C : Any> openReplay(channel: C, replay: LiveReplay, group: String? = null): LiveState<C> = openLive(channel, group).copy(replay = replay)
