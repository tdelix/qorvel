package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.model.SourceType

// What the records of SharedRecords.kt hold, to and from their fields, by the rules of OverlayRecords.kt. A record that lacks what makes
// it reads as null: never received whole, or deleted by clearing it. No toString tells a secret, nor an address.

/**
 * What the user set on a source. [host], [scheme] and [basePath] are its address without credentials, [host] being `null` when it has none.
 *
 * @property streamFormat the format the user chose, `null` for the automatic one.
 * @property maxConnections the streams it allows at once; `null` where its account tells it to each device.
 * @property createdAt when it was added, UTC milliseconds: it gives the order of the sources, their identifiers parting equals.
 * @property secrets what opens it, by the names of [SOURCE_SECRETS]; one that this device cannot read is left out, and stays as it is elsewhere.
 */
data class SourceContent(
    val type: SourceType,
    val name: String,
    val host: String?,
    val scheme: String,
    val basePath: String,
    val streamFormat: String?,
    val offsetMinutes: Int,
    val refreshIntervalMs: Long,
    val maxConnections: Int?,
    val createdAt: Long,
    val secrets: Map<String, String> = emptyMap(),
) {
    init {
        require(secrets.keys.all { it in SOURCE_SECRETS }) { "Not a secret of a source" }
    }

    fun fields(): Map<String, OverlayValue> = mapOf(
        TYPE to OverlayValue.Text(type.name),
        NAME to OverlayValue.Text(name),
        HOST to host.orCleared(),
        SCHEME to OverlayValue.Text(scheme),
        BASE_PATH to OverlayValue.Text(basePath),
        STREAM_FORMAT to streamFormat.orCleared(),
        OFFSET to offsetMinutes.toValue(),
        REFRESH_INTERVAL to OverlayValue.Integer(refreshIntervalMs),
        MAX_CONNECTIONS to maxConnections.orCleared(),
        CREATED_AT to OverlayValue.Integer(createdAt),
    ) + secrets.mapValues { OverlayValue.Text(it.value) }

    override fun toString() = "SourceContent(type=$type)"

    companion object {
        fun of(fields: Map<String, OverlayField>): SourceContent? {
            return SourceContent(
                type = SourceType.entries.firstOrNull { it.name == fields.text(TYPE) } ?: return null,
                name = fields.text(NAME) ?: return null,
                host = fields.text(HOST),
                scheme = fields.text(SCHEME) ?: "http",
                basePath = fields.text(BASE_PATH).orEmpty(),
                streamFormat = fields.text(STREAM_FORMAT),
                offsetMinutes = fields.int(OFFSET) ?: 0,
                refreshIntervalMs = fields.long(REFRESH_INTERVAL) ?: return null,
                maxConnections = fields.int(MAX_CONNECTIONS),
                createdAt = fields.long(CREATED_AT) ?: return null,
                secrets = SOURCE_SECRETS.mapNotNull { name -> fields.text(name)?.let { name to it } }.toMap(),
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

/** Where a movie or a replay was stopped, at [stoppedAt] on [deviceName]. [durationMs] is `null` while the player did not know it. */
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

/**
 * What finds and opens a file kept beside the journal. [key] deciphers it: a secret. [size] is that of the file as it is stored, [rawSize]
 * that of what it holds. All its fields are written at one clock value: one device wins them all.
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
    companion object {
        /** `null` when the list was deleted: it is there as long as it has a name. */
        fun of(fields: Map<String, OverlayField>): PlaylistContent? = fields.text(NAME)?.let { name ->
            PlaylistContent(name, fields.int(FIRST_NUMBER) ?: 1, fields[POSITION]?.position(), positionsOf(fields))
        }

        fun nameField(name: String?): Map<String, OverlayValue> {
            require(name == null || name.isNotBlank()) { "An empty name" }
            return mapOf(NAME to name.orCleared())
        }

        fun firstNumberField(number: Int): Map<String, OverlayValue> = mapOf(FIRST_NUMBER to number.toValue())
    }
}

/** The value of a [SharedRecord.Setting]; `null` for its default. */
fun settingValueOf(fields: Map<String, OverlayField>): OverlayValue? = fields[SETTING_VALUE]?.value?.takeIf { it != OverlayValue.Cleared }

fun settingField(value: OverlayValue): Map<String, OverlayValue> = mapOf(SETTING_VALUE to value)

private fun Map<String, OverlayField>.long(field: String): Long? = (get(field)?.value as? OverlayValue.Integer)?.value

/** `null` as well for what no such number is, which a later version, or a fault, may have written. */
private fun Map<String, OverlayField>.int(field: String): Int? = long(field)?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()

private fun Int.toValue() = OverlayValue.Integer(toLong())

private fun Long?.orCleared(): OverlayValue = if (this == null) OverlayValue.Cleared else OverlayValue.Integer(this)

private fun Int?.orCleared(): OverlayValue = this?.toLong().orCleared()

const val LIST_URL = "list_url"
const val USERNAME = "username"
const val PASSWORD = "password"
const val MAC = "mac"
const val SERIAL_NUMBER = "serial_number"
const val GUIDE_URL = "guide_url"
const val PIN_HASH = "pin_hash"
const val PIN_SALT = "pin_salt"
const val ATTACHMENT_KEY = "attachment_key"

/** What opens a source, of any type. */
val SOURCE_SECRETS = setOf(LIST_URL, USERNAME, PASSWORD, MAC, SERIAL_NUMBER)

private const val TYPE = "type"
private const val HOST = "host"
private const val SCHEME = "scheme"
private const val BASE_PATH = "base_path"
private const val STREAM_FORMAT = "stream_format"
private const val OFFSET = "offset_minutes"
private const val REFRESH_INTERVAL = "refresh_interval_ms"
private const val MAX_CONNECTIONS = "max_connections"
private const val CREATED_AT = "created_at"
private const val ANNOUNCED_BY = "announced_by"
internal const val IS_CHILD = "is_child"
internal const val RATING_CAP = "rating_cap"
internal const val UI_LANGUAGE = "ui_language"
internal const val AUDIO_LANGUAGES = "audio_languages"
internal const val SUBTITLE_LANGUAGES = "subtitle_languages"
internal const val ACCENT = "accent"
internal const val BACKGROUND = "background"
private const val WATCHED_AT = "watched_at"
private const val WATCHED_MS = "watched_ms"
private const val ERASED = "erased"
private const val POSITION_MS = "position_ms"
private const val DURATION_MS = "duration_ms"
private const val DEVICE_NAME = "device_name"
private const val STOPPED_AT = "stopped_at"
private const val ATTACHMENT_ID = "attachment_id"
private const val ATTACHMENT_SHA256 = "attachment_sha256"
private const val ATTACHMENT_SIZE = "attachment_size"
private const val ATTACHMENT_RAW_SIZE = "attachment_raw_size"
private const val DIGEST = "digest"
private const val MADE_AT = "made_at"
private const val AUTHOR = "author"
private const val MAIN = "main"
private const val FIRST_NUMBER = "first_number"
internal const val SETTING_VALUE = "value"
