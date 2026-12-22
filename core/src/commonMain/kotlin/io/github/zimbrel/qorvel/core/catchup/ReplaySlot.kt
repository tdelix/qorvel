package io.github.zimbrel.qorvel.core.catchup

import kotlin.time.Instant

/**
 * What a replay plays: a programme that aired from [start] to [end], as shown on screen, with the user's offsets for
 * the guide and for the source added. They correct the guide to when the channel really aired the programme, which
 * is what its provider recorded.
 */
data class ReplaySlot(val start: Instant, val end: Instant) {
    init {
        require(end > start) { "a replay ends after it starts" }
    }
}
