package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.live.RatingGate
import io.github.zimbrel.qorvel.ui.AppData
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf

/** As on the TV: how long a channel plays before it is one the viewer watched, then how often its time is written. */
private val WATCHED_FROM = 5.seconds
private val TOLD_EVERY = 1.minutes

/** What plays, for the profile it plays for, as long as its picture moves. */
private data class Watched(val profileId: String, val channel: Channel)

/**
 * Keeps the channel each profile watched last, to come back to it once the app was closed: not one only passed by a zap. [opened] is the
 * session of the live screen, and [ordinary] its channel once it is known that the PIN opened neither it nor its programme: no other is kept.
 */
@OptIn(ExperimentalCoroutinesApi::class)
suspend fun AppData.rememberWatched(opened: Flow<LiveSession<Channel>?>, ordinary: Flow<Channel?>) {
    val moving = opened.flatMapLatest { session ->
        if (session == null) flowOf<Channel?>(null)
        else combine(session.state, session.playback) { state, playback -> state.channel.takeIf { isWatched(state, playback) } }
    }
    combine(viewers.current, moving, ordinary) { viewer, channel, known ->
        if (viewer == null || channel == null || channel != known) null else Watched(viewer.profile.id, channel)
    }.distinctUntilChanged().collectLatest { watched ->
        if (watched == null) return@collectLatest
        var time = WATCHED_FROM
        while (true) {
            delay(time)
            watched(watched.profileId, watched.channel, time)
            time = TOLD_EVERY
        }
    }
}

/** What the profile that watches is not to see, null where it has no cap. */
fun AppData.ratingGate(): RatingGate<Channel>? = viewers.current.value?.profile?.let { viewer ->
    viewer.ratingCap?.let { cap -> RatingGate(viewer.id, cap) { channel, replay -> rated(channel, replay?.slot?.start) } }
}
