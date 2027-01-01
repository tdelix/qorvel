package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.live.RatingGate
import io.github.zimbrel.qorvel.tv.live.WatchRecorder
import io.github.zimbrel.qorvel.ui.AppData
import kotlin.time.Duration
import kotlin.time.Instant
import kotlin.time.TimeSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * Keeps the channel each profile watched last, to come back to it once the app was closed: not one only passed by a zap. [opened] is the
 * session of the live screen, and [ordinary] its channel once it is known that the PIN opened neither it nor its programme: no other is kept.
 */
suspend fun AppData.rememberWatched(opened: Flow<LiveSession<Channel>?>, ordinary: Flow<Channel?>) =
    recordWatched(viewers.current.map { it?.profile?.id }, opened, ordinary, begin = { id, channel -> watchedAgain(id, channel) }, add = { id, channel, time -> watched(id, channel, time) })

/** Tells [begin] each time a channel starts to count for the [profile], then [add] for how long it plays, as on the TV; anew for each profile. */
internal suspend fun recordWatched(
    profile: Flow<String?>, opened: Flow<LiveSession<Channel>?>, ordinary: Flow<Channel?>, begin: (profileId: String, Channel) -> Unit, add: (profileId: String, Channel, Duration) -> Unit,
    time: TimeSource = TimeSource.Monotonic,
) = combine(profile, opened, ::Pair).distinctUntilChanged().collectLatest { (id, session) ->
    if (id != null && session != null) WatchRecorder(session.state, session.viewing, time, ordinary, begin = { begin(id, it) }) { channel, played -> add(id, channel, played) }.run()
}

/** What a session plays: the line [channel], whichever of its qualities that is, the live of another source in its place if any, and when the programme seen again began. */
data class OnScreen(val channel: Channel, val standIn: Channel?, val seenAgain: Instant?)

@OptIn(ExperimentalCoroutinesApi::class)
fun Flow<LiveSession<Channel>?>.onScreen(): Flow<OnScreen?> = flatMapLatest { session ->
    session?.state?.map { OnScreen(it.channel, it.played.takeIf { played -> played.sourceId != it.channel.sourceId }, it.replay?.slot?.start) } ?: flowOf(null)
}.distinctUntilChanged()

/** Whether the line [on] the screen is an adult channel, or the one in its place. */
fun AppData.isAdult(on: OnScreen): Flow<Boolean> = if (on.standIn == null) isAdult(on.channel) else combine(isAdult(on.channel), isAdult(on.standIn)) { line, standIn -> line || standIn }

/** Whether what the line [on] the screen shows is above [cap], or not known not to be; so of the one in its place, whose own guide tells it. */
fun AppData.isAbove(on: OnScreen, cap: Int): Flow<Boolean> {
    fun above(channel: Channel, start: Instant?) = rated(channel, start).map { it.isAwaited || it.isAbove(cap) }
    return if (on.standIn == null) above(on.channel, on.seenAgain) else combine(above(on.channel, on.seenAgain), above(on.standIn, null)) { line, standIn -> line || standIn }
}

/** What the profile that watches is not to see, null where it has no cap. */
fun AppData.ratingGate(): RatingGate<Channel>? = viewers.current.value?.profile?.let { viewer ->
    viewer.ratingCap?.let { cap -> RatingGate(viewer.id, cap) { channel, replay -> rated(channel, replay?.slot?.start) } }
}
