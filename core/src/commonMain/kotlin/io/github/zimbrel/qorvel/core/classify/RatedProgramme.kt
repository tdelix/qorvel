package io.github.zimbrel.qorvel.core.classify

import kotlin.time.Instant

/**
 * What a channel shows, as far as the cap of a profile is concerned: the programme that started at [start], meant to be seen from [age] on.
 * Both are null when no guide tells them. [isOnAdultChannel] is of the channel, not of the programme. [isAwaited] while its guide is on its
 * way: nobody knows yet, which is not to have no rating.
 */
data class RatedProgramme(val start: Instant?, val age: Int?, val isOnAdultChannel: Boolean, val isAwaited: Boolean = false) {

    /** Whether it is not to be seen under the cap [cap]. Without a rating it is, but on an adult channel: most programmes have none. */
    fun isAbove(cap: Int): Boolean = if (age == null) isOnAdultChannel else age > cap
}
