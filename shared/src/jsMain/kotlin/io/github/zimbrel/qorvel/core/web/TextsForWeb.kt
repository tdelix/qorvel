@file:OptIn(ExperimentalJsExport::class)
@file:JsExport

package io.github.zimbrel.qorvel.core.web

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.FractionalIndex
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.HlcResult
import io.github.zimbrel.qorvel.core.overlay.HlcStep
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.Theme

// The texts the overlay is made of: clocks, identifiers and positions.

/** The value of a clock; [text] is what the devices exchange, and the texts sort as the clocks do. */
class Clock(val time: Double, val counter: Int, val device: String) {
    val text: String = Hlc(time.toWhole(), counter, device).encode()
}

/** The clock written in [text], or null if it is none. */
fun readClock(text: String): Clock? = Hlc.decode(text)?.let { Clock(it.physicalMillis.toDouble(), it.counter, it.deviceId) }

/** The clock [device] dates its next write with, at [now], after all those [seen]; null when none greater fits the format: nothing may be written. */
fun nextClock(now: Double, seen: Array<String>, device: String): String? {
    val time = now.toWhole()
    if (HlcStep.refusal(time, buildMillis = 0) != null) return null
    return when (val next = HlcStep.next(time, seen.map(::clockOf), device)) {
        is HlcResult.Issued -> next.hlc.encode()
        else -> null
    }
}

/**
 * What an identifier names.
 *
 * @property type `channel`, `group`, `country`, `theme` or `country_theme`.
 * @property parts the source and the key of the first two, the codes of the others, null for none.
 */
class Item(val type: String, val parts: Array<String?>) {
    /** Its identifier. */
    val id: String get() = when (type) {
        "channel" -> Channel(parts[0]!!, parts[1]!!)
        "group" -> ProviderGroup(parts[0]!!, parts[1]!!)
        "country" -> Country(parts[0])
        "theme" -> Theme(parts[0])
        "country_theme" -> CountryTheme(parts[0], parts[1])
        else -> throw IllegalArgumentException("Unknown type of item")
    }.encode()
}

/** What [id] names, or null if this version does not know. */
fun readItem(id: String): Item? = when (val item = ListItem.decode(id)) {
    null -> null
    is Channel -> Item("channel", arrayOf(item.sourceId, item.key))
    is ProviderGroup -> Item("group", arrayOf(item.sourceId, item.key))
    is Country -> Item("country", arrayOf(item.code))
    is Theme -> Item("theme", arrayOf(item.code))
    is CountryTheme -> Item("country_theme", arrayOf(item.country, item.theme))
}

/** Whether this version knows what the record [id] holds. */
fun isKnownRecord(id: String): Boolean = OverlayRecord.decode(id) != null

/** The only profile the record [id] is of; null when it belongs to the household, or is not known. */
fun profileOf(id: String): String? = OverlayRecord.decode(id)?.profileId

/** Whether [position] is one an item may have in an order. */
fun isPosition(position: String): Boolean = FractionalIndex.isValid(position)

/** A position between two others, null being the head or the tail. It throws unless both are [isPosition], and [before] sorts first. */
fun positionBetween(before: String?, after: String?): String = FractionalIndex.between(before, after)

internal fun clockOf(text: String): Hlc = requireNotNull(Hlc.decode(text)) { "Not a clock" }

/** As the integer it must be: one JavaScript holds exactly. */
internal fun Double.toWhole(): Long {
    require(this % 1.0 == 0.0 && this in -MAX_SAFE_INTEGER..MAX_SAFE_INTEGER) { "Not an integer" }
    return toLong()
}

private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991.0
