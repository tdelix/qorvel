package io.github.zimbrel.qorvel.tv.live

import io.github.zimbrel.qorvel.core.classify.RatedProgramme
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.transformLatest

/** The rating cap of a profile, and what the live screen needs to hold to it. */
class RatingCap(
    val profileId: String,
    /** The highest age allowed. */
    val age: Int,
    /** What a channel shows, or showed in a replay, then each time another programme starts there. */
    val rated: (channel: Channel, replay: LiveReplay?) -> Flow<RatedProgramme>,
    /** Asks for the PIN of the profile. */
    val pin: PinSource,
)

/**
 * Tells what is not to play for being above the [cap] of the profile [profileId], as [rated] tells one programme after the other. Each is
 * opened for itself alone: the next one, the same one asked for again after a zap, or once the app was left, is blocked anew.
 */
class RatingGate<C : Any>(private val profileId: String, private val cap: Int, private val rated: (channel: C, replay: LiveReplay?) -> Flow<RatedProgramme>) {

    private val opened = MutableStateFlow<LivePlayback.Blocked?>(null)

    /**
     * What blocks [channel], or its [replay], null when nothing does. Nothing is told, hence nothing is to play, until it is known; one
     * whose guide is awaited is blocked too. Opened while no programme is known, it stays so until one is, which is looked at as any other.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun of(channel: C, replay: LiveReplay?): Flow<LivePlayback.Blocked?> = flow {
        var isOpen = false
        emitAll(
            rated(channel, replay).distinctUntilChanged().transformLatest { programme ->
                // Opened without knowing for what: the first one that is known was not looked at.
                if (programme.start != null) isOpen = false
                if (!isOpen && (programme.isAwaited || programme.isAbove(cap))) {
                    val blocked = LivePlayback.Blocked(programme.age, programme.isAwaited)
                    emit(blocked)
                    opened.first { it === blocked }
                    isOpen = programme.start == null
                }
                emit(null)
            },
        )
    }.distinctUntilChanged()

    /** Lets what is [blocked] play, with the [pass] of the profile alone. */
    fun open(blocked: LivePlayback.Blocked, pass: PinPass) {
        if (pass.profileId == profileId) opened.value = blocked
    }
}
