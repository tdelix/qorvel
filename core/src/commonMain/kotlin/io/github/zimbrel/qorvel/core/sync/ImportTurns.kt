package io.github.zimbrel.qorvel.core.sync

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * When a television may import a source that was added on another device, for two of them not to ask its provider at once: the account is the same.
 *
 * The one that whoever added the source chose goes first, alone for [FIRST]. Without one, or if it did not do it by then, each has a turn of its own, one
 * after the other for as long as it takes. A single television never waits.
 *
 * This parts them **in time only, and locks nothing**: nobody tells another that it began. Two of them would still meet if their clocks were further apart than
 * [TURN] - [START], or if an import lasted longer than that. Each clock is known to be wrong once it is some minutes off that of the storage
 * ([AuthorClockGuard][io.github.zimbrel.qorvel.core.overlay.AuthorClockGuard]).
 *
 * Nor does it know what plays elsewhere: a television with nothing to show reads the list while the first one may already play from it, one connection more on the
 * same account. Accepted: a refusal is asked again after the interval of the source, which stays.
 *
 * @param televisions those of the household, this one ([own]) included.
 * @param chosen ignored when it is none of [televisions]: revoked, or not one that imports.
 */
internal class ImportTurns(private val own: String, televisions: Set<String>, chosen: String?) {
    private val first = chosen?.takeIf { it in televisions }
    private val order = listOfNotNull(first) + (televisions - setOfNotNull(first)).sorted()

    /** When this one may begin to import what was added at [addedAt]: [now] when it may at once. */
    fun next(addedAt: Instant, now: Instant): Instant {
        if (order.size == 1) return now
        if (own == first && now < addedAt + FIRST) return now
        val ownFirst = addedAt + (if (first == null) Duration.ZERO else FIRST) + TURN * order.indexOf(own)
        if (now < ownFirst) return ownFirst
        val round = (TURN * order.size).inWholeMilliseconds
        val since = (now - ownFirst).inWholeMilliseconds
        return if (since % round < START.inWholeMilliseconds) now else ownFirst + ((since / round + 1) * round).milliseconds
    }

    companion object {
        val TURN = 15.minutes

        /** Only the beginning of a turn is one to begin in: the rest keeps this import apart from the next one's. */
        val START = 5.minutes

        val FIRST = 15.minutes
    }
}
