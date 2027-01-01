package io.github.zimbrel.qorvel.tv.live

import io.github.zimbrel.qorvel.core.classify.RatedProgramme
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.profile.PinPass
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update

/**
 * Tells what is not to play for being above the [cap] of the profile [profileId], as [rated] tells one programme after the other. Each is
 * opened for itself alone: the next one, the same one asked for again after a zap, or once the app was left, is blocked anew.
 */
class RatingGate<C : Any>(private val profileId: String, private val cap: Int, private val rated: (channel: C, replay: LiveReplay?) -> Flow<RatedProgramme>) {

    private val opened = MutableStateFlow<LivePlayback.Blocked?>(null)
    private val mutableLookedAt = MutableStateFlow<Map<C, Instant?>>(emptyMap())

    /**
     * The channels whose live nothing blocks now, each with the start of its programme that was looked at, null when none was known. One
     * that is blocked, or not looked at yet, is not among them.
     */
    val lookedAt: StateFlow<Map<C, Instant?>> = mutableLookedAt.asStateFlow()

    /** What blocks [channel], as below. */
    fun of(channel: C, replay: LiveReplay?): Flow<LivePlayback.Blocked?> = of(listOf(channel), replay)

    /**
     * What blocks that which plays, or its [replay], null when nothing does: [channels] each tell of it, as a quality and its line, whose guides may differ or be missing, and the
     * strictest one is heard. Nothing is told, hence nothing is to play, until each of them is known; one whose guide is awaited is blocked too. Opened while no programme is known,
     * it stays so until one is, which is looked at as any other.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun of(channels: List<C>, replay: LiveReplay?): Flow<LivePlayback.Blocked?> = flow {
        var isOpen = false
        val live = channels.first().takeIf { replay == null }
        fun forget() = live?.let { mutableLookedAt.update { looked -> looked - it } }
        try {
            emitAll(
                combine(channels.map { rated(it, replay) }) { it.toList().strictest() }.distinctUntilChanged().transformLatest { programme ->
                    // Opened without knowing for what: the first one that is known was not looked at.
                    if (programme.start != null) isOpen = false
                    if (!isOpen && (programme.isAwaited || programme.isAbove(cap))) {
                        val blocked = LivePlayback.Blocked(programme.age, programme.isAwaited)
                        forget()
                        emit(blocked)
                        opened.first { it === blocked }
                        isOpen = programme.start == null
                    }
                    live?.let { mutableLookedAt.update { looked -> looked + (it to programme.start) } }
                    emit(null)
                },
            )
        } finally {
            forget()
        }
    }.distinctUntilChanged()

    private fun List<RatedProgramme>.strictest(): RatedProgramme =
        filter { it.isAbove(cap) }.maxByOrNull { it.age ?: Int.MAX_VALUE } ?: firstOrNull { it.isAwaited } ?: firstOrNull { it.start != null } ?: first()

    /** Lets what is [blocked] play, with the [pass] of the profile alone. */
    fun open(blocked: LivePlayback.Blocked, pass: PinPass) {
        if (pass.profileId == profileId) opened.value = blocked
    }
}

/**
 * Whether what is [onAir] on [channel] may say more of itself than its title: only once a gate looked at that very programme and let it be
 * seen. What the provider alone tells of has no rating, nor is it known to the gate.
 */
fun <C : Any> Map<C, Instant?>.lets(channel: C, onAir: OnAir?): Boolean =
    channel in this && (onAir?.guideChannel == null || this[channel] == onAir.current?.start)
