package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.model.SourceType

// What the records of SharedRecords.kt hold, to and from their fields, by the rules of OverlayRecords.kt. A record that lacks what makes
// it reads as null: never received whole, or deleted by clearing it. No toString tells a secret, nor an address.

/**
 * Where a source is and what opens it there, in one value: its fields are merged one by one, and what opens a source would otherwise go to an address that
 * another device wrote. Whoever changes a part writes the whole, and the last one written stands whole. There is none with a part missing.
 *
 * @property host its address without credentials, with [scheme] and [basePath]; `null` when it has none, as a list may.
 * @property secrets what opens it, by the names of [SOURCE_SECRETS] that its [type] has.
 */
data class SourceAccess(val type: SourceType, val host: String?, val scheme: String, val basePath: String, val secrets: Map<String, String>) {
    init {
        require(isWhole(type, host, secrets)) { "A part is missing" }
    }

    /** The only text of this value: its parts in their order, those of the address first. */
    fun encode(): String = OverlayPath.encode(listOf(type.name, scheme, host.orEmpty(), basePath) + secretsOf(type).map(secrets::getValue))

    override fun toString() = "SourceAccess(type=$type)"

    companion object {
        private const val ADDRESS_PARTS = 4

        private fun secretsOf(type: SourceType): List<String> = when (type) {
            SourceType.M3U -> listOf(LIST_URL)
            SourceType.XTREAM -> listOf(USERNAME, PASSWORD)
            SourceType.STALKER -> listOf(MAC, SERIAL_NUMBER)
        }

        private fun isWhole(type: SourceType, host: String?, secrets: Map<String, String>): Boolean =
            secrets.keys == secretsOf(type).toSet() && if (type == SourceType.M3U) !secrets[LIST_URL].isNullOrBlank() else !host.isNullOrEmpty()

        /** `null` when a part is missing. */
        fun of(type: SourceType, host: String?, scheme: String, basePath: String, secrets: Map<String, String>): SourceAccess? =
            if (isWhole(type, host, secrets)) SourceAccess(type, host, scheme, basePath, secrets) else null

        /** What [encode] wrote, `null` for anything else: a part missing, or a type this version does not know. */
        fun decode(text: String): SourceAccess? {
            val parts = OverlayPath.decode(text)
            val type = SourceType.entries.firstOrNull { it.name == parts.first() } ?: return null
            val names = secretsOf(type)
            if (parts.size != ADDRESS_PARTS + names.size) return null
            return of(type, parts[2].ifEmpty { null }, parts[1], parts[3], names.zip(parts.drop(ADDRESS_PARTS)).toMap())?.takeIf { it.encode() == text }
        }
    }
}

/**
 * What the user set on a source.
 *
 * @property access where it is and what opens it; `null` when this device cannot read it, or when a part of it is missing: the source then waits, and is
 * never opened with a part of another value.
 * @property streamFormat the format the user chose, `null` for the automatic one.
 * @property maxConnections the streams it allows at once; `null` where its account tells it to each device.
 * @property createdAt when it was added, UTC milliseconds: it gives the order of the sources, their identifiers parting equals.
 */
data class SourceContent(
    val name: String,
    val access: SourceAccess?,
    val streamFormat: String?,
    val offsetMinutes: Int,
    val refreshIntervalMs: Long,
    val maxConnections: Int?,
    val createdAt: Long,
) {
    /** Without [access], its field is left out: it stays as it is elsewhere. */
    fun fields(): Map<String, OverlayValue> = mapOf(
        NAME to OverlayValue.Text(name),
        STREAM_FORMAT to streamFormat.orCleared(),
        OFFSET to offsetMinutes.toValue(),
        REFRESH_INTERVAL to OverlayValue.Integer(refreshIntervalMs),
        MAX_CONNECTIONS to maxConnections.orCleared(),
        CREATED_AT to OverlayValue.Integer(createdAt),
    ) + listOfNotNull(access?.let { SOURCE_ACCESS to OverlayValue.Text(it.encode()) })

    override fun toString() = "SourceContent(access=$access)"

    companion object {
        fun of(fields: Map<String, OverlayField>): SourceContent? {
            return SourceContent(
                name = fields.text(NAME) ?: return null,
                access = fields.text(SOURCE_ACCESS)?.let(SourceAccess::decode),
                streamFormat = fields.text(STREAM_FORMAT),
                offsetMinutes = fields.int(OFFSET) ?: 0,
                refreshIntervalMs = fields.long(REFRESH_INTERVAL) ?: return null,
                maxConnections = fields.int(MAX_CONNECTIONS),
                createdAt = fields.long(CREATED_AT) ?: return null,
            )
        }
    }
}

/**
 * What the user set on a guide. [url], which often carries the account, is `null` when this device cannot read it. [announcedBy] is the source
 * that announced it, whose account it then is: it goes with that source, unless it serves another one. The links of a guide do not say whether they
 * were announced: only the one to [announcedBy] is known to be. Another source may announce the same guide, which its own import then tells.
 */
data class GuideContent(val url: String?, val offsetMinutes: Int, val refreshIntervalMs: Long, val createdAt: Long, val announcedBy: String? = null) {
    /** Without [url], its field is left out: it stays as it is elsewhere. */
    fun fields(): Map<String, OverlayValue> = mapOf(
        OFFSET to offsetMinutes.toValue(),
        REFRESH_INTERVAL to OverlayValue.Integer(refreshIntervalMs),
        CREATED_AT to OverlayValue.Integer(createdAt),
        ANNOUNCED_BY to announcedBy.orCleared(),
    ) + listOfNotNull(url?.let { GUIDE_URL to OverlayValue.Text(it) })

    override fun toString() = "GuideContent"

    companion object {
        fun of(fields: Map<String, OverlayField>): GuideContent? {
            // Its address cleared, the guide is deleted.
            if (fields[GUIDE_URL]?.value == OverlayValue.Cleared) return null
            return GuideContent(
                url = fields.text(GUIDE_URL),
                offsetMinutes = fields.int(OFFSET) ?: 0,
                refreshIntervalMs = fields.long(REFRESH_INTERVAL) ?: return null,
                createdAt = fields.long(CREATED_AT) ?: return null,
                announcedBy = fields.text(ANNOUNCED_BY),
            )
        }
    }
}

/**
 * A profile, as its table holds it. [audioLanguages] and [subtitleLanguages] are BCP 47 tags separated by commas, none when empty; `null`
 * follows the system.
 *
 * @property pin its PIN, `null` without one.
 */
data class ProfileContent(
    val name: String,
    val isChild: Boolean,
    val pin: PinDigest?,
    val ratingCap: Int?,
    val uiLanguage: String?,
    val audioLanguages: String?,
    val subtitleLanguages: String?,
    val accent: String?,
    val background: String?,
    val createdAt: Long,
) {
    fun fields(): Map<String, OverlayValue> = mapOf(
        NAME to OverlayValue.Text(name),
        IS_CHILD to OverlayValue.Integer(if (isChild) 1 else 0),
        PIN_HASH to pin?.hash.orCleared(),
        PIN_SALT to pin?.salt.orCleared(),
        RATING_CAP to ratingCap.orCleared(),
        UI_LANGUAGE to uiLanguage.orCleared(),
        AUDIO_LANGUAGES to audioLanguages.orCleared(),
        SUBTITLE_LANGUAGES to subtitleLanguages.orCleared(),
        ACCENT to accent.orCleared(),
        BACKGROUND to background.orCleared(),
        CREATED_AT to OverlayValue.Integer(createdAt),
    )

    companion object {
        fun of(fields: Map<String, OverlayField>): ProfileContent? {
            return ProfileContent(
                name = fields.text(NAME) ?: return null,
                isChild = fields.long(IS_CHILD) == 1L,
                pin = fields.text(PIN_HASH)?.let { hash -> fields.text(PIN_SALT)?.let { PinDigest(hash, it) } },
                ratingCap = fields.int(RATING_CAP),
                uiLanguage = fields.text(UI_LANGUAGE),
                audioLanguages = fields.text(AUDIO_LANGUAGES),
                subtitleLanguages = fields.text(SUBTITLE_LANGUAGES),
                accent = fields.text(ACCENT),
                background = fields.text(BACKGROUND),
                createdAt = fields.long(CREATED_AT) ?: return null,
            )
        }
    }
}

/** What is kept of a PIN, in hexadecimal: so few digits are soon found back from their hash, which is a secret as well. */
data class PinDigest(val hash: String, val salt: String) {
    override fun toString() = "PinDigest"
}

/**
 * What a profile watched of a channel. [watchedAt] gives the order, always after what the device showed before: a clock set back makes it
 * another time than the real one. [watchedMs] is what the device that wrote last knew of.
 */
data class WatchedChannel(val watchedAt: Long, val watchedMs: Long) {
    fun fields(): Map<String, OverlayValue> = mapOf(WATCHED_AT to OverlayValue.Integer(watchedAt), WATCHED_MS to OverlayValue.Integer(watchedMs))

    companion object {
        /** `null` when all of it was written before [erasedAt], where the profile last forgot what it watched ([erasureOf]). */
        fun of(fields: Map<String, OverlayField>, erasedAt: Hlc? = null): WatchedChannel? {
            val standing = if (erasedAt == null) fields else fields.filterValues { it.hlc > erasedAt }
            return WatchedChannel(standing.long(WATCHED_AT) ?: return null, standing.long(WATCHED_MS) ?: 0)
        }

        /** What forgetting everything writes in the [SharedRecord.HistoryErasure] of the profile: its clock value alone counts. */
        fun erasure(): Map<String, OverlayValue> = mapOf(ERASED to OverlayValue.Integer(1))

        /** The last erasure among the [fields] of a [SharedRecord.HistoryErasure]. */
        fun erasureOf(fields: Map<String, OverlayField>): Hlc? = fields[ERASED]?.hlc
    }
}

/** Where a movie, an episode or a replay was stopped, at [stoppedAt] on [deviceName]. [durationMs] is `null` while the player did not know it. */
data class ResumePoint(val positionMs: Long, val durationMs: Long?, val deviceName: String, val stoppedAt: Long) {
    fun fields(): Map<String, OverlayValue> = mapOf(
        POSITION_MS to OverlayValue.Integer(positionMs),
        DURATION_MS to durationMs.orCleared(),
        DEVICE_NAME to OverlayValue.Text(deviceName),
        STOPPED_AT to OverlayValue.Integer(stoppedAt),
    )

    companion object {
        /** `null` once it was watched to its end, which clears the position. */
        fun of(fields: Map<String, OverlayField>): ResumePoint? {
            return ResumePoint(
                positionMs = fields.long(POSITION_MS) ?: return null,
                durationMs = fields.long(DURATION_MS),
                deviceName = fields.text(DEVICE_NAME).orEmpty(),
                stoppedAt = fields.long(STOPPED_AT) ?: return null,
            )
        }
    }
}

/** The episode a profile watched last of a series, and when, in milliseconds UTC. One value, written whole: see [SharedRecord.SeriesWatched]. */
data class LastEpisode(val watchedAt: Long, val episode: String) {
    init {
        require(watchedAt >= 0) { "Before 1970" }
    }

    /** The only text of this value. */
    fun encode(): String = OverlayPath.encode("$watchedAt", episode)

    fun fields(): Map<String, OverlayValue> = mapOf(LAST_EPISODE to OverlayValue.Text(encode()))

    companion object {
        /** `null` once the series was taken out of those the profile watches, and for what [encode] does not write. */
        fun of(fields: Map<String, OverlayField>): LastEpisode? = fields.text(LAST_EPISODE)?.let(::decode)

        fun decode(text: String): LastEpisode? {
            val parts = OverlayPath.decode(text)
            if (parts.size != 2) return null
            return parts[0].toLongOrNull()?.takeIf { it >= 0 }?.let { LastEpisode(it, parts[1]) }?.takeIf { it.encode() == text }
        }
    }
}

/**
 * The episodes of a [SharedRecord.EpisodesSeen], each by a field that holds when it was seen, in milliseconds UTC. A provider names its episodes as it
 * likes, `access` for one: what comes before the name keeps it from being taken for another field.
 */
object EpisodesSeenContent {
    fun fieldOf(episode: String): String = OverlayPath.encode(EPISODE, episode)

    fun episodeOf(field: String): String? = OverlayPath.decode(field).takeIf { it.size == 2 && it[0] == EPISODE }?.get(1)?.takeIf { fieldOf(it) == field }

    /** When each was seen; one that was cleared was not. */
    fun of(fields: Map<String, OverlayField>): Map<String, Long> = buildMap {
        fields.keys.forEach { field -> episodeOf(field)?.let { episode -> fields.long(field)?.let { put(episode, it) } } }
    }
}

/** [given] by a provider, as the records of the household hold a name: without half a surrogate pair, which no entry can hold, and cut to [MOST_NAME_LENGTH]. */
fun keptName(given: String): String {
    val whole = StringBuilder(given)
    for (at in given.indices) if (isHalfAlone(given, at)) whole[at] = '\uFFFD'
    if (whole.length <= MOST_NAME_LENGTH) return whole.toString()
    return whole.substring(0, if (whole[MOST_NAME_LENGTH - 1].isHighSurrogate()) MOST_NAME_LENGTH - 1 else MOST_NAME_LENGTH)
}

private fun isHalfAlone(text: String, at: Int): Boolean {
    val unit = text[at]
    return (unit.isHighSurrogate() && text.getOrNull(at + 1)?.isLowSurrogate() != true) || (unit.isLowSurrogate() && text.getOrNull(at - 1)?.isHighSurrogate() != true)
}

/** In UTF-16 code units. */
const val MOST_NAME_LENGTH = 300

/**
 * What an episode is called, in the record of its series ([OverlayRecord.TitleMeta]), under [fieldOf]. All in one value, so that the number of one write never goes with the
 * title of another. Null where the provider tells nothing.
 *
 * @property season 0 for the specials.
 */
data class EpisodeName(val season: Int?, val number: Int?, val title: String?) {
    fun encode(): String = OverlayPath.encode(season?.toString().orEmpty(), number?.toString().orEmpty(), title.orEmpty())

    companion object {
        fun fieldOf(episode: String): String = EpisodesSeenContent.fieldOf(episode)

        fun episodeOf(field: String): String? = EpisodesSeenContent.episodeOf(field)

        /** From what a provider gives: a negative number tells nothing. */
        fun given(season: Int?, number: Int?, title: String?): EpisodeName =
            EpisodeName(season?.takeIf { it >= 0 }, number?.takeIf { it >= 0 }, title?.let(::keptName)?.ifEmpty { null })

        /** What [encode] wrote, null for any other text. */
        fun decode(text: String): EpisodeName? {
            val (season, number, title) = OverlayPath.decode(text).takeIf { it.size == 3 } ?: return null
            return EpisodeName(season.toIntOrNull()?.takeIf { it >= 0 }, number.toIntOrNull()?.takeIf { it >= 0 }, title.ifEmpty { null }).takeIf { it.encode() == text }
        }
    }
}

/** The movies of a [SharedRecord.MoviesSeen], as the episodes of [EpisodesSeenContent]. */
object MoviesSeenContent {
    fun fieldOf(movie: String): String = OverlayPath.encode(MOVIE, movie)

    fun movieOf(field: String): String? = OverlayPath.decode(field).takeIf { it.size == 2 && it[0] == MOVIE }?.get(1)?.takeIf { fieldOf(it) == field }

    /** When each was seen; one that was cleared was not. */
    fun of(fields: Map<String, OverlayField>): Map<String, Long> = buildMap {
        fields.keys.forEach { field -> movieOf(field)?.let { movie -> fields.long(field)?.let { put(movie, it) } } }
    }
}

/**
 * A programme of [channelKey] to be told of, from [start] to [stop] as it was shown when the reminder was set at [createdAt], all in milliseconds UTC.
 *
 * @property title `null` when nothing named it.
 * @property isInGuide false when no guide had it but the provider alone: nothing tells what becomes of it.
 */
data class ReminderContent(val channelKey: String, val start: Long, val stop: Long, val title: String?, val isInGuide: Boolean, val createdAt: Long) {
    fun fields(): Map<String, OverlayValue> = mapOf(
        CHANNEL_KEY to OverlayValue.Text(channelKey),
        START to OverlayValue.Integer(start),
        STOP to OverlayValue.Integer(stop),
        TITLE to title.orCleared(),
        IN_GUIDE to OverlayValue.Integer(if (isInGuide) 1 else 0),
        CREATED_AT to OverlayValue.Integer(createdAt),
    )

    /** What tells it from the others, for its SHA-256 to name it in UTF-8: set on two devices, it is one. Without a title there is no last part, which an empty title has. */
    fun identity(sourceId: String): String = identityOf(sourceId, channelKey, start, title)

    // What someone wants to watch is not for a log.
    override fun toString() = "ReminderContent(start=$start, stop=$stop)"

    companion object {
        fun identityOf(sourceId: String, channelKey: String, start: Long, title: String?): String =
            OverlayPath.encode(listOfNotNull(sourceId, channelKey, "$start", title))

        /** `null` once it was taken off, which clears its start. */
        fun of(fields: Map<String, OverlayField>): ReminderContent? {
            return ReminderContent(
                channelKey = fields.text(CHANNEL_KEY) ?: return null,
                start = fields.long(START) ?: return null,
                stop = fields.long(STOP) ?: return null,
                title = fields.text(TITLE),
                isInGuide = fields.long(IN_GUIDE) == 1L,
                createdAt = fields.long(CREATED_AT) ?: return null,
            )
        }
    }
}

/**
 * What finds and opens a file kept beside the journal. [key] deciphers it: a secret. [size] is that of its content before padding,
 * [rawSize] that of the same once decompressed. All its fields are written at one clock value: one device wins them all.
 */
data class Attachment(val id: String, val key: String, val sha256: String, val size: Long, val rawSize: Long) {
    fun fields(): Map<String, OverlayValue> = mapOf(
        ATTACHMENT_ID to OverlayValue.Text(id),
        ATTACHMENT_KEY to OverlayValue.Text(key),
        ATTACHMENT_SHA256 to OverlayValue.Text(sha256),
        ATTACHMENT_SIZE to OverlayValue.Integer(size),
        ATTACHMENT_RAW_SIZE to OverlayValue.Integer(rawSize),
    )

    override fun toString() = "Attachment(id=$id, size=$size)"

    companion object {
        /** The [id] of what [of] reads, for whoever has not decrypted the key; `null` when a part is missing. */
        fun idOf(fields: Map<String, OverlayField>): String? {
            val hasKey = fields[ATTACHMENT_KEY]?.value.let { it is OverlayValue.Text || it is OverlayValue.Sealed }
            val hasRest = fields.text(ATTACHMENT_SHA256) != null && fields.long(ATTACHMENT_SIZE) != null && fields.long(ATTACHMENT_RAW_SIZE) != null
            return if (hasKey && hasRest) fields.text(ATTACHMENT_ID) else null
        }

        fun of(fields: Map<String, OverlayField>): Attachment? {
            return Attachment(
                id = fields.text(ATTACHMENT_ID) ?: return null,
                key = fields.text(ATTACHMENT_KEY) ?: return null,
                sha256 = fields.text(ATTACHMENT_SHA256) ?: return null,
                size = fields.long(ATTACHMENT_SIZE) ?: return null,
                rawSize = fields.long(ATTACHMENT_RAW_SIZE) ?: return null,
            )
        }
    }
}

/** The channels of a source as the device [author] read them at [madeAt]; the same channels have the same [digest]. */
data class SourceIndexContent(val attachment: Attachment, val digest: String, val madeAt: Long, val author: String) {
    fun fields(): Map<String, OverlayValue> = attachment.fields() + mapOf(
        DIGEST to OverlayValue.Text(digest),
        MADE_AT to OverlayValue.Integer(madeAt),
        AUTHOR to OverlayValue.Text(author),
    )

    companion object {
        /** All that a device writes at once. */
        internal val FIELDS = setOf(ATTACHMENT_ID, ATTACHMENT_KEY, ATTACHMENT_SHA256, ATTACHMENT_SIZE, ATTACHMENT_RAW_SIZE, DIGEST, MADE_AT, AUTHOR)

        fun of(fields: Map<String, OverlayField>): SourceIndexContent? {
            return SourceIndexContent(
                attachment = Attachment.of(fields) ?: return null,
                digest = fields.text(DIGEST) ?: return null,
                madeAt = fields.long(MADE_AT) ?: return null,
                author = fields.text(AUTHOR) ?: return null,
            )
        }
    }
}

/** Which of the channels of a variant is played first, `null` until one is chosen, and the positions ([positionsOf]) in which the others follow. */
data class VariantContent(val main: Channel?, val order: Map<ListItem, OrderPosition>) {
    companion object {
        /** [members] is the set of its channels: a first one that left it, its source being deleted for instance, is none. */
        fun of(fields: Map<String, OverlayField>, members: Set<ListItem>) =
            VariantContent((fields.text(MAIN)?.let(ListItem::decode) as? Channel)?.takeIf { it in members }, positionsOf(fields))

        fun mainField(channel: Channel?): Map<String, OverlayValue> = mapOf(MAIN to channel?.encode().orCleared())
    }
}

/**
 * A list the profile made. [firstNumber] is the number of its first channel, the others following in their [order]. [position], among the
 * lists of the profile, is `null` only if it cannot be read.
 */
data class PlaylistContent(val name: String, val firstNumber: Int, val position: OrderPosition?, val order: Map<ListItem, OrderPosition>) {
    /** The channels [added], each with the time it was, in the order of the list: one that no position was given comes after them all. */
    fun ordered(added: Map<Channel, Hlc?>): List<Channel> =
        added.entries.sortedWith(compareBy<Map.Entry<Channel, Hlc?>, OrderPosition?>(nullsLast()) { order[it.key] }.thenBy(nullsLast()) { it.value }.thenBy { it.key.encode() })
            .map { it.key }

    companion object {
        /** The highest number a list may begin at: what can be typed has six digits. */
        const val LAST_FIRST_NUMBER = 999_999

        /** `null` when the list was deleted: it is there as long as it has a name. */
        fun of(fields: Map<String, OverlayField>): PlaylistContent? = fields.text(NAME)?.let { name ->
            // What no list begins at, a later version may have written.
            val first = fields.int(FIRST_NUMBER)?.takeIf { it in 1..LAST_FIRST_NUMBER } ?: 1
            PlaylistContent(name, first, fields[POSITION]?.position(), positionsOf(fields))
        }

        fun nameField(name: String?): Map<String, OverlayValue> {
            require(name == null || name.isNotBlank()) { "An empty name" }
            return mapOf(NAME to name.orCleared())
        }

        fun firstNumberField(number: Int): Map<String, OverlayValue> = mapOf(FIRST_NUMBER to number.toValue())
    }
}

/** These lists of one profile, each with its identifier, in their order: one whose position cannot be read comes last. */
fun List<Pair<String, PlaylistContent>>.inOrder(): Map<String, PlaylistContent> =
    sortedWith(compareBy<Pair<String, PlaylistContent>, OrderPosition?>(nullsLast()) { it.second.position }.thenBy { it.first }).toMap()

/** The value of a [SharedRecord.Setting]; `null` for its default. */
fun settingValueOf(fields: Map<String, OverlayField>): OverlayValue? = fields[SETTING_VALUE]?.value?.takeIf { it != OverlayValue.Cleared }

fun settingField(value: OverlayValue): Map<String, OverlayValue> = mapOf(SETTING_VALUE to value)

private fun Map<String, OverlayField>.long(field: String): Long? = (get(field)?.value as? OverlayValue.Integer)?.value

/** `null` as well for what no such number is, which a later version, or a fault, may have written. */
private fun Map<String, OverlayField>.int(field: String): Int? = long(field)?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()

private fun Int.toValue() = OverlayValue.Integer(toLong())

private fun Long?.orCleared(): OverlayValue = if (this == null) OverlayValue.Cleared else OverlayValue.Integer(this)

private fun Int?.orCleared(): OverlayValue = this?.toLong().orCleared()

const val SOURCE_ACCESS = "access"

/** The device that whoever added the source elsewhere chose to import it first, as the keyring names it. A device that does not know it keeps it. */
const val SOURCE_IMPORTER = "importer"
const val LIST_URL = "list_url"
const val USERNAME = "username"
const val PASSWORD = "password"
const val MAC = "mac"
const val SERIAL_NUMBER = "serial_number"
const val GUIDE_URL = "guide_url"
const val PIN_HASH = "pin_hash"
const val PIN_SALT = "pin_salt"
const val ATTACHMENT_KEY = "attachment_key"

/** What opens a source, of any type: parts of its [SourceAccess], and no fields of their own. */
val SOURCE_SECRETS = setOf(LIST_URL, USERNAME, PASSWORD, MAC, SERIAL_NUMBER)

private const val STREAM_FORMAT = "stream_format"
private const val OFFSET = "offset_minutes"
private const val REFRESH_INTERVAL = "refresh_interval_ms"
private const val MAX_CONNECTIONS = "max_connections"
private const val CREATED_AT = "created_at"
const val ANNOUNCED_BY = "announced_by"
internal const val IS_CHILD = "is_child"
internal const val RATING_CAP = "rating_cap"
const val UI_LANGUAGE = "ui_language"
const val AUDIO_LANGUAGES = "audio_languages"
const val SUBTITLE_LANGUAGES = "subtitle_languages"
const val ACCENT = "accent"
const val BACKGROUND = "background"
const val WATCHED_AT = "watched_at"
private const val WATCHED_MS = "watched_ms"
private const val ERASED = "erased"
const val POSITION_MS = "position_ms"
private const val DURATION_MS = "duration_ms"
const val DEVICE_NAME = "device_name"
const val STOPPED_AT = "stopped_at"
const val LAST_EPISODE = "last"
private const val CHANNEL_KEY = "channel_key"
const val START = "start"
const val STOP = "stop"
private const val TITLE = "title"
private const val IN_GUIDE = "in_guide"
private const val ATTACHMENT_ID = "attachment_id"
private const val ATTACHMENT_SHA256 = "attachment_sha256"
private const val ATTACHMENT_SIZE = "attachment_size"
private const val ATTACHMENT_RAW_SIZE = "attachment_raw_size"
private const val DIGEST = "digest"
private const val MADE_AT = "made_at"
private const val AUTHOR = "author"
private const val MAIN = "main"
const val FIRST_NUMBER = "first_number"
internal const val SETTING_VALUE = "value"
