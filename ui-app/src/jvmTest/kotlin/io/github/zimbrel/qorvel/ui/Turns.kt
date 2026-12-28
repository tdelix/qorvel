package io.github.zimbrel.qorvel.ui

import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** Whether [condition] comes true within half a minute, [turn] being taken until it does: a time, not a count of turns that may each be long. */
internal inline fun comes(turn: () -> Unit, condition: () -> Boolean): Boolean {
    val began = TimeSource.Monotonic.markNow()
    while (!condition()) {
        if (began.elapsedNow() > 30.seconds) return false
        turn()
    }
    return true
}
