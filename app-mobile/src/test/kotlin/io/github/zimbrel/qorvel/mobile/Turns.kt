package io.github.zimbrel.qorvel.mobile

import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Whether [condition] comes true within [turns] of [turn], and within half a minute whatever each of them takes: in the small window, two
 * seconds. What never comes is said, instead of holding back all the other tests.
 */
internal inline fun comesWithin(turns: Int, turn: () -> Unit, condition: () -> Boolean): Boolean {
    val began = TimeSource.Monotonic.markNow()
    repeat(turns) {
        if (condition()) return true
        if (began.elapsedNow() > 30.seconds) return false
        turn()
    }
    return condition()
}
