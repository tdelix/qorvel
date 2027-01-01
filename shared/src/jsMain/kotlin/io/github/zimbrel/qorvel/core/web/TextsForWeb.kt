@file:OptIn(ExperimentalJsExport::class)
@file:JsExport

package io.github.zimbrel.qorvel.core.web

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.DetectedGroup
import io.github.zimbrel.qorvel.core.overlay.EpisodesSeenContent
import io.github.zimbrel.qorvel.core.overlay.FractionalIndex
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.HlcResult
import io.github.zimbrel.qorvel.core.overlay.HlcStep
import io.github.zimbrel.qorvel.core.overlay.InSource
import io.github.zimbrel.qorvel.core.overlay.LastEpisode
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.ReminderContent
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.core.overlay.Title
import io.github.zimbrel.qorvel.core.overlay.TitleCategory
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.core.overlay.isSecretField
import io.github.zimbrel.qorvel.core.settings.SettingRegistry

// The texts the overlay is made of: clocks, identifiers and positions.

/** The value of a clock; [text] is what the devices exchange, and the texts sort as the clocks do. */
class Clock(val time: Double, val counter: Double, val device: String) {
    val text: String = Hlc(time.toWhole(), counter.toWholeInt(), device).encode()
}

/** The clock written in [text], or null if it is none. */
fun readClock(text: String): Clock? = Hlc.decode(text)?.let { Clock(it.physicalMillis.toDouble(), it.counter.toDouble(), it.deviceId) }

/**
 * What dates a write.
 *
 * @property text the clock, null when nothing may be written.
 * @property refusal why, null when it may: `before_build` for a device whose time is wrong, `exhausted` when no greater clock fits the format.
 */
class NextClock internal constructor(val text: String?, val refusal: String?)

/** The clock [device] dates its next write with at [now], after all those [seen], in a site built at [builtAt]. */
fun nextClock(now: Double, builtAt: Double, seen: Array<String>, device: String): NextClock {
    val time = now.toWhole()
    return when (val next = HlcStep.refusal(time, builtAt.toWhole()) ?: HlcStep.next(time, seen.map(::clockOf), device)) {
        is HlcResult.Issued -> NextClock(next.hlc.encode(), null)
        is HlcResult.ClockBeforeBuild -> NextClock(null, "before_build")
        HlcResult.Exhausted -> NextClock(null, "exhausted")
    }
}

/**
 * What an identifier names.
 *
 * @property type `channel`, `group`, `movie_category`, `series_category`, `movie`, `series`, `country`, `theme` or `country_theme`; the last three after `source_` or `shown_` for the list
 *   of one source alone.
 * @property parts the source and the key of the first six, the codes of the others, null for none, after the source when there is one.
 */
class Item(val type: String, val parts: Array<String?>) {
    /** Its identifier. */
    val id: String get() = when (type) {
        "source_country", "source_theme", "source_country_theme" -> InSource(parts[0]!!, detected("source_"))
        "shown_country", "shown_theme", "shown_country_theme" -> InSource(parts[0]!!, detected("shown_"), isShown = true)
        "channel" -> Channel(parts[0]!!, parts[1]!!)
        "group" -> ProviderGroup(parts[0]!!, parts[1]!!)
        "movie_category" -> TitleCategory(TitleKind.MOVIES, parts[0]!!, parts[1]!!)
        "series_category" -> TitleCategory(TitleKind.SERIES, parts[0]!!, parts[1]!!)
        "movie" -> Title(TitleKind.MOVIES, parts[0]!!, parts[1]!!)
        "series" -> Title(TitleKind.SERIES, parts[0]!!, parts[1]!!)
        "country" -> Country(parts[0])
        "theme" -> Theme(parts[0])
        "country_theme" -> CountryTheme(parts[0], parts[1])
        else -> throw IllegalArgumentException("Unknown type of item")
    }.encode()

    private fun detected(prefix: String): DetectedGroup = when (type.removePrefix(prefix)) {
        "country" -> Country(parts[1])
        "theme" -> Theme(parts[1])
        else -> CountryTheme(parts[1], parts[2])
    }
}

/** What [id] names, or null if this version does not know. */
fun readItem(id: String): Item? = ListItem.decode(id)?.asItem()

private fun ListItem.asItem(): Item = when (val item = this) {
    is Channel -> Item("channel", arrayOf(item.sourceId, item.key))
    is ProviderGroup -> Item("group", arrayOf(item.sourceId, item.key))
    is TitleCategory -> Item(if (item.kind == TitleKind.MOVIES) "movie_category" else "series_category", arrayOf(item.sourceId, item.key))
    is Title -> Item(if (item.kind == TitleKind.MOVIES) "movie" else "series", arrayOf(item.sourceId, item.key))
    is Country -> Item("country", arrayOf(item.code))
    is Theme -> Item("theme", arrayOf(item.code))
    is CountryTheme -> Item("country_theme", arrayOf(item.country, item.theme))
    is InSource -> item.item.asItem().let { Item((if (item.isShown) "shown_" else "source_") + it.type, arrayOf<String?>(item.sourceId) + it.parts) }
}

/** Whether this version knows what the record [id] holds. */
fun isKnownRecord(id: String): Boolean = OverlayRecord.decode(id) != null

/** The only profile the record [id] is of; null when it belongs to the household, or is not known. */
fun profileOf(id: String): String? = OverlayRecord.decode(id)?.profileId

/** The last episode watched of a series, and when, in milliseconds UTC; [text] is what its record holds. */
class WatchedEpisode(val watchedAt: Double, val episode: String) {
    val text: String = LastEpisode(watchedAt.toWhole(), episode).encode()
}

/** What [text] tells of the last episode watched, or null if it is none. */
fun readWatchedEpisode(text: String): WatchedEpisode? = LastEpisode.decode(text)?.let { WatchedEpisode(it.watchedAt.toDouble(), it.episode) }

/** The field that tells when [episode] was seen. */
fun seenField(episode: String): String = EpisodesSeenContent.fieldOf(episode)

/** The episode that [field] tells of, or null if it is of none. */
fun seenEpisode(field: String): String? = EpisodesSeenContent.episodeOf(field)

/** Whether the value of [field] is never to be kept in clear, whatever its record. */
fun isSecret(field: String): Boolean = isSecretField(field)

/** The text whose SHA-256, in UTF-8, names the reminder of a programme; [title] is null when it has none. */
fun reminderIdentity(source: String, channel: String, start: Double, title: String?): String = ReminderContent.identityOf(source, channel, start.toWhole(), title)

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

internal fun Double.toWholeInt(): Int = toWhole().also { require(it in Int.MIN_VALUE..Int.MAX_VALUE) { "Too large an integer" } }.toInt()

private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991.0

/**
 * Every setting of the app with the scopes it may have, as JSON: `{version, settings: [{key, type, default, allowed, place, heading, field}], state}`. `place` is
 * the record it is written in, `profile`, `layout` or `setting` for one of its own, `heading`
 what it is shown under, `field` what starts the one that holds it in the record of a device, both null when there is none; `state` lists the keys
 * that no device tells.
 */
fun settingsRegistry(): String = SettingRegistry.ALL.toJson()

/** Whether the devices tell one another of the [field] of the record [id]: a setting of a device alone, or that this version does not know, is left out. */
fun isShared(id: String, field: String): Boolean = SettingRegistry.ALL.isPublishable(id, field)
