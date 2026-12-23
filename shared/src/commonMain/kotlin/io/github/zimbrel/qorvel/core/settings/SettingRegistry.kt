package io.github.zimbrel.qorvel.core.settings

import io.github.zimbrel.qorvel.core.overlay.ACCENT
import io.github.zimbrel.qorvel.core.overlay.AUDIO_LANGUAGES
import io.github.zimbrel.qorvel.core.overlay.BACKGROUND
import io.github.zimbrel.qorvel.core.overlay.GROUP_MODE
import io.github.zimbrel.qorvel.core.overlay.GROUP_VARIANTS
import io.github.zimbrel.qorvel.core.overlay.IS_CHILD
import io.github.zimbrel.qorvel.core.overlay.NAME
import io.github.zimbrel.qorvel.core.overlay.OverlayPath
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.PIN_HASH
import io.github.zimbrel.qorvel.core.overlay.PIN_SALT
import io.github.zimbrel.qorvel.core.overlay.RANKING
import io.github.zimbrel.qorvel.core.overlay.RATING_CAP
import io.github.zimbrel.qorvel.core.overlay.SETTING
import io.github.zimbrel.qorvel.core.overlay.SETTING_VALUE
import io.github.zimbrel.qorvel.core.overlay.SHOW_NUMBERS
import io.github.zimbrel.qorvel.core.overlay.SIMPLE_NAMES
import io.github.zimbrel.qorvel.core.overlay.SUBTITLE_LANGUAGES
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.UI_LANGUAGE

/** Whom a setting is the same for. [code] names it outside the app. */
enum class SettingScope(val code: String) {
    HOUSEHOLD("household"),
    PROFILE("profile"),

    /** This device alone: never told to another. */
    DEVICE("device"),
}

/** What a setting holds; a flag is the integer 0 or 1. */
enum class SettingType(val code: String) { TEXT("text"), INTEGER("integer"), FLAG("flag") }

/** The record that carries a setting from one device to another. */
enum class SettingPlace {
    /** One of its own: [SharedRecord.Setting]. */
    OWN_RECORD,

    /** A field of what describes the profile: [SharedRecord.Profile]. */
    PROFILE,

    /** A field of how the profile groups its lists: [OverlayRecord.Layout]. */
    LAYOUT,
}

/**
 * A setting, by the [key] it is kept under.
 *
 * @property default its scope as long as nobody chose another.
 * @property allowed the scopes it may be given: [SettingScope.DEVICE] beside another one lets a device keep its own value.
 */
data class Setting(val key: String, val type: SettingType, val default: SettingScope, val allowed: Set<SettingScope>, val place: SettingPlace) {
    init {
        require(default in allowed) { "$key: a default that is not allowed" }
        require(default != SettingScope.DEVICE || allowed.size == 1) { "$key: shared only once asked, which no device keeps" }
        require(place == SettingPlace.OWN_RECORD || SettingScope.HOUSEHOLD !in allowed) { "$key: the record of a profile is of the profile" }
        require(!(SettingScope.HOUSEHOLD in allowed && SettingScope.PROFILE in allowed)) { "$key: shared in two ways" }
    }

    /** Whether the other devices may be told of it. */
    val isShareable: Boolean get() = allowed != setOf(SettingScope.DEVICE)

    /** Whether a device may keep its own value of it while the others share theirs. */
    val isDetachable: Boolean get() = isShareable && SettingScope.DEVICE in allowed
}

/** One [setting] of profile [profileId], or of the household when it is `null`, as the devices share it. */
data class SettingTarget(val setting: Setting, val profileId: String?) {
    init {
        require(setting.isShareable) { "${setting.key} is of the device alone" }
        require((profileId == null) == (SettingScope.HOUSEHOLD in setting.allowed)) { "${setting.key}: of another scope" }
    }

    val record: OverlayRecord
        get() = when (setting.place) {
            SettingPlace.OWN_RECORD -> SharedRecord.Setting(profileId, setting.key)
            SettingPlace.PROFILE -> SharedRecord.Profile(checkNotNull(profileId))
            SettingPlace.LAYOUT -> OverlayRecord.Layout(checkNotNull(profileId))
        }

    /** The field of [record] that holds it. */
    val field: String get() = if (setting.place == SettingPlace.OWN_RECORD) SETTING_VALUE else setting.key
}

/** Every setting there is, and the scopes it may have. What is not here is no setting, and what is of the device alone is told to nobody. */
class SettingRegistry internal constructor(val settings: List<Setting>) {
    private val byPlace = settings.associateBy { it.place to it.key }

    init {
        require(settings.map { it.key }.toSet().size == settings.size) { "Two settings under one key" }
    }

    /** The setting kept under [key], or `null` when this version knows none. */
    fun find(key: String): Setting? = settings.firstOrNull { it.key == key }

    /** Which setting the [field] of [record] holds, or `null` when it is none that the devices share. */
    fun targetOf(record: OverlayRecord, field: String): SettingTarget? {
        val (setting, profileId) = when (record) {
            is SharedRecord.Setting -> byPlace[SettingPlace.OWN_RECORD to record.key].takeIf { field == SETTING_VALUE } to record.profileId
            is SharedRecord.Profile -> byPlace[SettingPlace.PROFILE to field] to record.id
            is OverlayRecord.Layout -> byPlace[SettingPlace.LAYOUT to field] to record.profileId
            else -> null to null
        }
        if (setting == null || !setting.isShareable || (profileId == null) != (SettingScope.HOUSEHOLD in setting.allowed)) return null
        return SettingTarget(setting, profileId)
    }

    /**
     * Whether another device may be told of the [field] of record [recordId]. A record of settings is refused unless its setting is known and
     * shared; the others are none of the business of this registry.
     */
    fun isPublishable(recordId: String, field: String): Boolean {
        if (OverlayPath.decode(recordId).first() != SETTING) return true
        return OverlayRecord.decode(recordId)?.let { targetOf(it, field) } != null
    }

    /** For whoever does not run this code: every setting, in the order of [settings]. */
    fun toJson(): String = settings.joinToString(",", "{\"version\":$VERSION,\"settings\":[", "]}") { setting ->
        // Every key is made of letters and underscores: nothing is to be escaped.
        val allowed = SettingScope.entries.filter { it in setting.allowed }.joinToString(",") { "\"${it.code}\"" }
        "{\"key\":\"${setting.key}\",\"type\":\"${setting.type.code}\",\"default\":\"${setting.default.code}\",\"allowed\":[$allowed]}"
    }

    companion object {
        private const val VERSION = 1

        private val DEVICE_ALONE = setOf(SettingScope.DEVICE)
        private val PROFILE_ALONE = setOf(SettingScope.PROFILE)
        private val PROFILE_OR_DEVICE = setOf(SettingScope.PROFILE, SettingScope.DEVICE)

        private fun ofDevice(key: String, type: SettingType) = Setting(key, type, SettingScope.DEVICE, DEVICE_ALONE, SettingPlace.OWN_RECORD)

        private fun ofProfile(key: String, type: SettingType, place: SettingPlace, allowed: Set<SettingScope> = PROFILE_OR_DEVICE) =
            Setting(key, type, SettingScope.PROFILE, allowed, place)

        val ALL = SettingRegistry(
            listOf(
                // What the hardware is, and what is held in the hand: the value of one device means nothing on another.
                ofDevice("render_setting", SettingType.TEXT),
                ofDevice("render_level", SettingType.TEXT),
                ofDevice("screen_margin", SettingType.INTEGER),
                ofDevice("remote_mapping", SettingType.TEXT),
                ofDevice("double_press_millis", SettingType.INTEGER),
                // One value for each channel, under this key, a dot and the channel.
                ofDevice("engine", SettingType.TEXT),
                // Not offered yet: its key is taken so that it is never shared once it is.
                ofDevice("buffer_size", SettingType.INTEGER),
                // How this device is used, and where its app comes from.
                ofDevice("idle_stop_hours", SettingType.INTEGER),
                ofDevice("start_screen", SettingType.TEXT),
                ofDevice("update_channel", SettingType.TEXT),
                // Who the profile is, and what locks it: a device with values of its own would be a way around the lock.
                ofProfile(NAME, SettingType.TEXT, SettingPlace.PROFILE, PROFILE_ALONE),
                ofProfile(IS_CHILD, SettingType.FLAG, SettingPlace.PROFILE, PROFILE_ALONE),
                ofProfile(PIN_HASH, SettingType.TEXT, SettingPlace.PROFILE, PROFILE_ALONE),
                ofProfile(PIN_SALT, SettingType.TEXT, SettingPlace.PROFILE, PROFILE_ALONE),
                ofProfile(RATING_CAP, SettingType.INTEGER, SettingPlace.PROFILE, PROFILE_ALONE),
                ofProfile(UI_LANGUAGE, SettingType.TEXT, SettingPlace.PROFILE),
                ofProfile(AUDIO_LANGUAGES, SettingType.TEXT, SettingPlace.PROFILE),
                ofProfile(SUBTITLE_LANGUAGES, SettingType.TEXT, SettingPlace.PROFILE),
                ofProfile(ACCENT, SettingType.TEXT, SettingPlace.PROFILE),
                ofProfile(BACKGROUND, SettingType.TEXT, SettingPlace.PROFILE),
                ofProfile(RANKING, SettingType.TEXT, SettingPlace.LAYOUT),
                ofProfile(GROUP_MODE, SettingType.TEXT, SettingPlace.LAYOUT),
                ofProfile(GROUP_VARIANTS, SettingType.FLAG, SettingPlace.LAYOUT),
                ofProfile(SIMPLE_NAMES, SettingType.FLAG, SettingPlace.LAYOUT),
                ofProfile(SHOW_NUMBERS, SettingType.FLAG, SettingPlace.LAYOUT),
            ),
        )

        /**
         * What a device keeps beside its settings, under their keys or under the text before a colon: what it is, what it did and what it is
         * to do again. No setting, and of the device alone.
         */
        val DEVICE_STATE = setOf(
            "render_bench_version_code", "render_proposal_sleep_until", "remote_mapping_told", "vault_data_key", "vault_key_missing", "device_id", "hlc_last",
            "subscription_notice_day", "profile_in_use", "list_play_order", "classification_rules", "lists_read_by", "import_rules", "guides_read_by",
            "guides_purged_at", "titles_indexed_until", "guides_due", "list_shrunk", "channels_compared_since", "renames_due", "own_setting",
            "resume_place", "last_playlist", "movies_read", "series_read", "clock_skew_ms", "automatic_backup", "backup_folder", "index_seen",
        )
    }
}
