package io.github.zimbrel.qorvel.core.catchup

import kotlin.time.Instant

/** Where a provider can start the replay of a programme. */
enum class ReplayStarts {
    /** Wherever it is asked to, or hardly before. */
    ANYWHERE,

    /** On a minute of the clock: its addresses have no seconds. */
    ON_THE_MINUTE,

    /** At the beginning of the programme only. */
    AT_THE_BEGINNING,
}

/**
 * What plays a replay. [url] may carry credentials: never stored nor logged.
 *
 * @property startsAt when what it plays was aired, which may be before what was asked for: an address may have no seconds.
 */
class ReplayAddress(val url: String, val startsAt: Instant) {
    override fun toString(): String = "ReplayAddress(startsAt=$startsAt)"
}
