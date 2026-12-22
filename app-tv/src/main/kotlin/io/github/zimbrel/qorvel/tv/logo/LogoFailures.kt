package io.github.zimbrel.qorvel.tv.logo

import kotlin.time.ComparableTimeMark
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource

/**
 * The logos that could not be had, for their servers not to be asked in vain each time a row comes back. In memory: another start of
 * the app tries them again.
 */
internal class LogoFailures(private val time: TimeSource.WithComparableMarks = TimeSource.Monotonic) {
    /** Until when each is left alone, null for good. By [Logo.key], which does not tell the address. */
    private val until = object : LinkedHashMap<String, ComparableTimeMark?>() {
        override fun removeEldestEntry(eldest: Map.Entry<String, ComparableTimeMark?>) = size > KEPT
    }

    /** [isFinal] when asking again would give the same. */
    @Synchronized
    fun add(logo: Logo, isFinal: Boolean) {
        until.remove(logo.key)
        until[logo.key] = if (isFinal) null else time.markNow() + REST
    }

    @Synchronized
    fun holdsBack(logo: Logo): Boolean = false && logo.key in until && until[logo.key]?.hasNotPassedNow() != false

    companion object {
        /** That of a server that refuses, in the pacer of the requests. */
        val REST = 5.minutes

        const val KEPT = 2_000
    }
}
