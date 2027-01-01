package io.github.zimbrel.qorvel.core.epg

import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * The instant to show for [utcMillis], a time of the guide as stored: the user's offsets, that of the guide and
 * that of the source which plays the channel, add up. Times are shifted here and nowhere else, at display.
 *
 * The result is an instant, not a local time: the formats put it in the time zone of the device afterwards, so
 * that a shift across a change of the clocks lasts as long as it says.
 */
fun shownAt(utcMillis: Long, guideOffsetMinutes: Int, sourceOffsetMinutes: Int): Instant =
    Instant.fromEpochMilliseconds(utcMillis) + guideOffsetMinutes.minutes + sourceOffsetMinutes.minutes
