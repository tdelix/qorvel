package io.github.zimbrel.qorvel.core.device

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * How long the app was out of sight, read when it comes back: nothing runs meanwhile. [elapsed] is the time since the device started,
 * sleep included, never its hour, which may be changed.
 */
class Absence(private val elapsed: () -> Duration, private val long: Duration = LONG) {
    private var leftAt: Duration? = null

    /** The app went behind everything else. A window of the system over it, such as the voice assistant, leaves it in sight. */
    fun left() {
        leftAt = elapsed()
    }

    /** The app is back: whether it was away for [long] or more. Told once for each absence. */
    fun isLongAtReturn(): Boolean {
        val since = leftAt ?: return false
        leftAt = null
        return elapsed() - since >= long
    }

    companion object {
        val LONG = 5.minutes
    }
}
