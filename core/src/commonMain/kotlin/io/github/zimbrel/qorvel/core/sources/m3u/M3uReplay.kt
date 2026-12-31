package io.github.zimbrel.qorvel.core.sources.m3u

import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.catchup.WallTime
import io.github.zimbrel.qorvel.core.catchup.wallTimeAt
import io.github.zimbrel.qorvel.core.sources.Catchup
import io.github.zimbrel.qorvel.core.sources.CatchupMode
import kotlin.time.Instant

/*
 * Replay addresses of M3U lists. No standard defines them: the modes and the variables are those the players of such
 * lists agree on, and what is not recognised gives no replay rather than a wrong address.
 */

/**
 * The address that replays [slot] on the channel whose live address is [liveUrl], or null when [catchup] does not say
 * how to write it. Both may carry credentials, and so does the result: never stored nor logged.
 *
 * @param now the time it is asked, which some providers want.
 * @param zone the zone the dates of a template are written in.
 */
internal fun m3uReplayUrl(liveUrl: String, catchup: Catchup, slot: ReplaySlot, now: Instant, zone: String): String? {
    val source by lazy { catchup.source?.let { ReplayVariables(slot, now, zone).fill(it) } }
    return when (catchup.mode) {
        CatchupMode.DEFAULT -> source?.takeIf(::isWebAddress)
        CatchupMode.APPEND -> source?.let { liveUrl + it }
        CatchupMode.SHIFT -> {
            val separator = if ('?' in liveUrl) '&' else '?'
            "$liveUrl${separator}utc=${slot.start.epochSeconds}&lutc=${now.epochSeconds}"
        }
        CatchupMode.FLUSSONIC -> flussonicUrl(liveUrl, slot)
        null -> null
    }
}

/** Whether [source], of a replay, is an address of its own: it is otherwise the end of that of the channel. */
internal fun isWebAddress(source: String): Boolean = WEB_ADDRESS.containsMatchIn(source)

/** Whether a replay can be written for a channel at all, whatever its programme: what its list may announce. */
internal fun canReplay(liveUrl: String, catchup: Catchup): Boolean {
    val anyTime = Instant.fromEpochSeconds(0)
    return m3uReplayUrl(liveUrl, catchup, ReplaySlot(anyTime, Instant.fromEpochSeconds(1)), now = anyTime, zone = "UTC") != null
}

/** `<stream>/<playlist>-<start>-<length>.m3u8`: a Flussonic server cuts its archive at both ends, whatever the live is read as. */
private fun flussonicUrl(liveUrl: String, slot: ReplaySlot): String? {
    val path = liveUrl.substringBefore('?')
    val (stream, file) = FLUSSONIC_ADDRESS.find(path)?.destructured ?: return null
    val playlist = if (file == FLUSSONIC_TS) FLUSSONIC_PLAYLIST else file.removeSuffix(PLAYLIST_SUFFIX)
    return "$stream$playlist-${slot.start.epochSeconds}-${slot.seconds}$PLAYLIST_SUFFIX${liveUrl.removePrefix(path)}"
}

/** Fills `{name}`, `${name}` and `{name:argument}` in a `catchup-source`. */
private class ReplayVariables(private val slot: ReplaySlot, private val now: Instant, private val zone: String) {

    /** [template] with its variables written; null when one of them is unknown. */
    fun fill(template: String): String? {
        var known = true
        val begin = beginOf(template)
        val filled = VARIABLE.replace(template) { match ->
            val (name, separator, argument) = match.destructured
            write(name, argument.takeIf { separator.isNotEmpty() }, begin) ?: "".also { known = false }
        }
        return filled.takeIf { known }
    }

    /**
     * Where the address starts the replay, in seconds since 1970: before the programme when [template] counts the offset
     * in a unit, or names the minute without its seconds. The length runs from there, or the end would be missing.
     */
    private fun beginOf(template: String): Long {
        val variables = VARIABLE.findAll(template).map { it.groupValues[1] to it.groupValues[3] }.toList()
        val start = slot.start.epochSeconds
        val fromOffset = variables.filter { (name, unit) -> name == "offset" && unit.isNotEmpty() }
            .mapNotNull { (_, unit) -> units(now.epochSeconds - start, unit)?.let { now.epochSeconds - it.toLong() * unit.toLong() } }
        val dates = variables.filter { (name, _) -> name == "utc" || name == "start" }.map { (_, format) -> format } +
            variables.filter { (name, _) -> name.length == 1 }.joinToString("") { (name, _) -> name }
        val fromDate = if (dates.any { 'M' in it && 'S' !in it }) start - start.mod(MINUTE) else start
        return (fromOffset + fromDate).min()
    }

    private fun write(name: String, argument: String?, begin: Long): String? = when (name) {
        "utc", "start" -> time(slot.start, argument)
        "utcend", "end" -> time(slot.end, argument)
        "lutc", "now", "timestamp" -> time(now, argument)
        "duration" -> units(slot.end.epochSeconds - begin, argument)
        "offset" -> units(now.epochSeconds - slot.start.epochSeconds, argument)
        else -> if (argument == null && name.length == 1) wallTimeAt(slot.start, zone)?.field(name.single()) else null
    }

    /** Seconds since 1970, or the date as [format] says, each letter a field and the rest as it is. */
    private fun time(at: Instant, format: String?): String? {
        if (format == null) return at.epochSeconds.toString()
        val time = wallTimeAt(at, zone) ?: return null
        return format.map { time.field(it) ?: it.toString() }.joinToString("")
    }

    /** [seconds], or how many units of [unit] seconds cover them: rounded down, a part of the programme would be missing. */
    private fun units(seconds: Long, unit: String?): String? {
        if (unit == null) return seconds.toString()
        val size = unit.toLongOrNull()?.takeIf { it > 0 } ?: return null
        return (seconds / size + if (seconds % size > 0) 1 else 0).toString()
    }

    private fun WallTime.field(letter: Char): String? = when (letter) {
        'Y' -> year
        'm' -> month
        'd' -> day
        'H' -> hour
        'M' -> minute
        'S' -> second
        else -> null
    }?.toString()?.padStart(2, '0')
}

private val ReplaySlot.seconds: Long get() = end.epochSeconds - start.epochSeconds

private val VARIABLE = Regex("""\$?\{([^{}:]*)(:?)([^{}]*)\}""")
private val WEB_ADDRESS = Regex("^https?://", RegexOption.IGNORE_CASE)

private const val MINUTE = 60L
private const val FLUSSONIC_TS = "mpegts"
private const val FLUSSONIC_PLAYLIST = "index"
private const val PLAYLIST_SUFFIX = ".m3u8"
private val FLUSSONIC_ADDRESS = Regex("""^((?i:https?)://[^/]+/.+/)(mpegts|[^/]+\.m3u8)$""")
