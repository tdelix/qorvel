package io.github.zimbrel.qorvel.core.catchup

import kotlin.time.Instant

/** The date and time a clock on the wall shows somewhere, as the addresses of replays write it. */
internal data class WallTime(val year: Int, val month: Int, val day: Int, val hour: Int, val minute: Int, val second: Int)

/**
 * The time [instant] is in [zone], an IANA name such as `Europe/Brussels`, the clocks of that day applied. Null for a
 * zone the device does not know: a guessed one would start the replay hours off.
 */
internal expect fun wallTimeAt(instant: Instant, zone: String): WallTime?

/** The IANA name of the time zone the device is in now. */
internal expect fun deviceTimeZone(): String
