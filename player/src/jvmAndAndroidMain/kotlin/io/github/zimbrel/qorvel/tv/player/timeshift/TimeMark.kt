package io.github.zimbrel.qorvel.tv.player.timeshift

import kotlin.time.Duration

/** A point of the recorded stream: what plays at [time] starts [position] bytes after the first byte recorded. */
data class TimeMark(val position: Long, val time: Duration)

/** Where a time is in the ring: [offset] bytes into [segment], whose picture plays at [time]. */
data class RingPosition(val segment: Segment, val offset: Long, val time: Duration)
