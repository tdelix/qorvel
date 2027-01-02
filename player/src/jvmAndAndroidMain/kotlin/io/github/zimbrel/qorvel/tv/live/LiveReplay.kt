package io.github.zimbrel.qorvel.tv.live

import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.catchup.ReplayStarts
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import kotlin.time.Duration

/**
 * A programme of the past that plays in place of the live. [slot] is when its channel showed it; [title] is null when the guide has none.
 * It plays from [startAt] on, where its provider can start within a programme, from its beginning otherwise. Two are never equal: the same
 * programme asked for again plays from where it is asked to.
 */
class LiveReplay(val slot: ReplaySlot, val title: String?, val startAt: Duration = Duration.ZERO)

/**
 * What plays a replay, [from] so far in its programme: not all that was asked to be passed may be.
 *
 * @param starts where its provider can start within a programme.
 */
class ReplayItem(val item: PlaybackItem, val from: Duration, val starts: ReplayStarts = ReplayStarts.ANYWHERE)

/** How much of it was seen once it [played] so long, from 0 to 1. */
fun LiveReplay.progress(played: Duration): Float = (played / (slot.end - slot.start)).toFloat().coerceIn(0f, 1f)

/** What played, to be played anew: its replay from [seen] on, or as it was asked for while nothing says how far it was seen. */
fun <C : Any> LiveState<C>.goingOnFrom(seen: Duration?): LiveState<C> =
    if (replay == null || seen == null) this else copy(replay = LiveReplay(replay.slot, replay.title, seen))

/** [replay] from its beginning, on the channel that showed it; the live comes after it. */
fun <C : Any> openReplay(channel: C, replay: LiveReplay, group: String? = null): LiveState<C> = openLive(channel, group).copy(replay = replay)
