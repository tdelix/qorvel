package io.github.zimbrel.qorvel.core.settings

import io.github.zimbrel.qorvel.core.overlay.ACCENT
import io.github.zimbrel.qorvel.core.overlay.AUDIO_LANGUAGES
import io.github.zimbrel.qorvel.core.overlay.BACKGROUND
import io.github.zimbrel.qorvel.core.overlay.CHILD_SOURCES
import io.github.zimbrel.qorvel.core.overlay.DEVICE
import io.github.zimbrel.qorvel.core.overlay.DeviceField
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
import io.github.zimbrel.qorvel.core.overlay.isSecretField

/** Whom a setting is the same for. [code] names it outside the app. */
enum class SettingScope(val code: String) {
    HOUSEHOLD("household"),
    PROFILE("profile"),

    /** This device alone. The others are told of it in the record of the device at most ([SharedRecord.Device]), and do not take it for theirs. */
    DEVICE("device"),
}

/** What a setting holds; a flag is the integer 0 or 1. */
enum class SettingType(val code: String) { TEXT("text"), INTEGER("integer"), FLAG("flag") }

/** The record that carries a setting from one device to another; [code] is how the identifier of the record begins. */
enum class SettingPlace(val code: String) {
    /** One of its own: [SharedRecord.Setting]. */
    OWN_RECORD("setting"),

    /** A field of what describes the profile: [SharedRecord.Profile]. */
    PROFILE("profile"),

    /** A field of how the profile groups its lists: [OverlayRecord.Layout]. */
    LAYOUT("layout"),
}

/** Under what a screen shows a setting. */
enum class SettingHeading(val code: String) {
    PLAYBACK("playback"),
    PICTURE("picture"),
    REMOTE("remote"),
    APP("app"),
    LISTS("lists"),
    APPEARANCE("appearance"),
}

/**
 * A setting, by the [key] it is kept under.
 *
 * @property default its scope as long as nobody chose another.
 * @property allowed the scopes it may be given: [SettingScope.DEVICE] beside another one lets a device keep its own value.
 * @property heading `null` for what the profile is, which is no choice among others.
 * @property isMeasured found by the device: shown, and set by nobody.
 */
data class Setting(
    val key: String,
    val type: SettingType,
    val default: SettingScope,
    val allowed: Set<SettingScope>,
    val place: SettingPlace,
    val heading: SettingHeading? = null,
    val isMeasured: Boolean = false,
) {
    init {
        require(default in allowed) { "$key: a default that is not allowed" }
        require(default != SettingScope.DEVICE || allowed.size == 1) { "$key: shared only once asked, which no device keeps" }
        require(place == SettingPlace.OWN_RECORD || SettingScope.HOUSEHOLD !in allowed) { "$key: the record of a profile is of the profile" }
        require(!(SettingScope.HOUSEHOLD in allowed && SettingScope.PROFILE in allowed)) { "$key: shared in two ways" }
        require(!isMeasured || allowed == setOf(SettingScope.DEVICE)) { "$key: measured by one device" }
    }

    /** Whether the other devices may be told of it. */
    val isShareable: Boolean get() = allowed != setOf(SettingScope.DEVICE)

    /** Whether a device may keep its own value of it while the others share theirs. */
    val isDetachable: Boolean get() = isShareable && SettingScope.DEVICE in allowed

    /** What starts the field that holds it in the record of a device; `null` when no device has one of its own. */
    val deviceField: String?
        get() = when {
            isMeasured -> "about"
            !isShareable -> "set"
            isDetachable -> "own"
            else -> null
        }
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

/**
 * Whether a profile has a list for each source. False until all of it is there: what other devices say of one source is read, kept, moved and deleted, and nothing is written of one
 * source alone. What a parent refused a child is closed to it all the same ([io.github.zimbrel.qorvel.core.overlay.ChildSources.accessOf]); what nobody answered is not, and this
 * device writes no answer: there is no page to give one on.
 */
const val IS_LIST_PER_SOURCE = false

/** Every setting there is, and the scopes it may have. What is not here is no setting, and what is of the device alone is told in its own record only. */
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
     * Whether the [field] of record [recordId] may go from one device to another: it is neither told nor kept otherwise. What this version does not
     * know may be of a later one, and goes on to the devices that know it. Refused are the settings and the state of a device as those of everybody,
     * and in the record of a device, what is of its app alone, what a profile is, what locks it, whatever else is said of it that this version does not know, and what a parent answered for a child.
     */
    fun isPublishable(recordId: String, field: String): Boolean {
        val parts = OverlayPath.decode(recordId)
        if (parts.first() == SETTING) return parts.drop(1).none { isState(it) || of(it)?.isShareable == false }
        return parts.first() != DEVICE || OverlayRecord.decode(recordId) !is SharedRecord.Device || DeviceField.decode(field)?.let(::isOfItsDevice) != false
    }

    private fun isOfItsDevice(field: DeviceField): Boolean = when (field) {
        is DeviceField.Setting -> !isState(field.key) && of(field.key).let { it == null || (!it.isShareable && !it.isMeasured) }
        is DeviceField.Own -> !isSecretField(field.name) && isPublishable(field.recordId, field.name) && OverlayPath.decode(field.recordId).first() != CHILD_SOURCES &&
            OverlayRecord.decode(field.recordId).let { record -> (record?.let { targetOf(it, field.name) }?.setting?.isDetachable ?: (record !is SharedRecord.Profile)) }
        is DeviceField.About -> !isState(field.name) && !isSecretField(field.name)
        is DeviceField.Answer -> isOfItsDevice(field.answered)
    }

    /** The setting [key] is of: one of a channel is under the key of the setting, a dot and the channel. */
    private fun of(key: String): Setting? = find(key.substringBefore('.'))

    private fun isState(key: String): Boolean = key.substringBefore(':') in DEVICE_STATE

    /** For whoever does not run this code: every setting, in the order of [settings], then what a device keeps beside them. */
    fun toJson(): String = settings.joinToString(",", "{\"version\":$VERSION,\"settings\":[", "],\"state\":[${DEVICE_STATE.joinToString(",") { it.quoted() }}]}") { setting ->
        // Every key is made of letters and underscores: nothing is to be escaped.
        val allowed = SettingScope.entries.filter { it in setting.allowed }.joinToString(",") { "\"${it.code}\"" }
        "{\"key\":\"${setting.key}\",\"type\":\"${setting.type.code}\",\"default\":\"${setting.default.code}\",\"allowed\":[$allowed]," +
            "\"place\":\"${setting.place.code}\",\"heading\":${setting.heading?.code.quoted()},\"field\":${setting.deviceField.quoted()}}"
    }

    private fun String?.quoted(): String = if (this == null) "null" else "\"$this\""

    companion object {
        private const val VERSION = 1

        private val DEVICE_ALONE = setOf(SettingScope.DEVICE)
        private val PROFILE_ALONE = setOf(SettingScope.PROFILE)
        private val PROFILE_OR_DEVICE = setOf(SettingScope.PROFILE, SettingScope.DEVICE)

        private fun ofDevice(key: String, type: SettingType, heading: SettingHeading, isMeasured: Boolean = false) =
            Setting(key, type, SettingScope.DEVICE, DEVICE_ALONE, SettingPlace.OWN_RECORD, heading, isMeasured)

        /** One that each device may have a value of its own of, unless it has no [heading]. */
        private fun ofProfile(key: String, type: SettingType, place: SettingPlace, heading: SettingHeading? = null) =
            Setting(key, type, SettingScope.PROFILE, if (heading == null) PROFILE_ALONE else PROFILE_OR_DEVICE, place, heading)

        val ALL = SettingRegistry(
            listOf(
                // What the hardware is, and what is held in the hand: the value of one device means nothing on another.
                ofDevice("render_setting", SettingType.TEXT, SettingHeading.PICTURE),
                ofDevice("render_level", SettingType.TEXT, SettingHeading.PICTURE, isMeasured = true),
                ofDevice("screen_margin", SettingType.INTEGER, SettingHeading.PICTURE),
                ofDevice("remote_mapping", SettingType.TEXT, SettingHeading.REMOTE),
                ofDevice("double_press_millis", SettingType.INTEGER, SettingHeading.REMOTE),
                // One value for each channel, under this key, a dot and the channel.
                ofDevice("engine", SettingType.TEXT, SettingHeading.PICTURE),
                // Neither is offered here yet: their keys are taken so that they are never shared once they are.
                ofDevice("buffer_size", SettingType.INTEGER, SettingHeading.PICTURE),
                ofDevice("small_window", SettingType.FLAG, SettingHeading.PLAYBACK),
                // How this device is used, and where its app comes from.
                ofDevice("idle_stop_hours", SettingType.INTEGER, SettingHeading.PLAYBACK),
                ofDevice("start_screen", SettingType.TEXT, SettingHeading.APP),
                ofDevice("update_channel", SettingType.TEXT, SettingHeading.APP),
                // Who the profile is, and what locks it: a device with values of its own would be a way around the lock.
                ofProfile(NAME, SettingType.TEXT, SettingPlace.PROFILE),
                ofProfile(IS_CHILD, SettingType.FLAG, SettingPlace.PROFILE),
                ofProfile(PIN_HASH, SettingType.TEXT, SettingPlace.PROFILE),
                ofProfile(PIN_SALT, SettingType.TEXT, SettingPlace.PROFILE),
                ofProfile(RATING_CAP, SettingType.INTEGER, SettingPlace.PROFILE),
                ofProfile(UI_LANGUAGE, SettingType.TEXT, SettingPlace.PROFILE, SettingHeading.APPEARANCE),
                ofProfile(AUDIO_LANGUAGES, SettingType.TEXT, SettingPlace.PROFILE, SettingHeading.PLAYBACK),
                ofProfile(SUBTITLE_LANGUAGES, SettingType.TEXT, SettingPlace.PROFILE, SettingHeading.PLAYBACK),
                ofProfile(ACCENT, SettingType.TEXT, SettingPlace.PROFILE, SettingHeading.APPEARANCE),
                ofProfile(BACKGROUND, SettingType.TEXT, SettingPlace.PROFILE, SettingHeading.APPEARANCE),
                ofProfile(RANKING, SettingType.TEXT, SettingPlace.LAYOUT, SettingHeading.LISTS),
                ofProfile(GROUP_MODE, SettingType.TEXT, SettingPlace.LAYOUT, SettingHeading.LISTS),
                ofProfile(GROUP_VARIANTS, SettingType.FLAG, SettingPlace.LAYOUT, SettingHeading.LISTS),
                ofProfile(SIMPLE_NAMES, SettingType.FLAG, SettingPlace.LAYOUT, SettingHeading.LISTS),
                ofProfile(SHOW_NUMBERS, SettingType.FLAG, SettingPlace.LAYOUT, SettingHeading.LISTS),
            ),
        )

        /**
         * What a device keeps beside its settings, under their keys or under the text before a colon: what it is, what it did and what it is
         * to do again. No setting, and of the device alone.
         */
        val DEVICE_STATE = setOf(
            "render_bench_version_code", "render_proposal_sleep_until", "remote_mapping_told", "vault_data_key", "vault_key_missing", "device_id", "hlc_last",
            "subscription_notice_day", "profile_in_use", "list_play_order", "classification_rules", "lists_read_by", "import_rules", "guides_read_by",
            "guides_purged_at", "guide_ends", "guides_led_to_a_source", "opening_refreshes", "titles_indexed_until", "guides_due", "list_shrunk", "shrunk", "channels_compared_since", "renames_due", "own_setting",
            "resume_place", "ask_who_watches", "last_catalogue", "last_playlist", "source_shown", "recent_removed", "movies_read", "series_read", "movies_sort", "series_sort", "sortable", "search_history",
            "clock_skew_ms", "automatic_backup", "backup_folder", "index_seen", "index_told", "source_refused",
            "hlc_shared",
            "vault_join_tries", "vault_join_leaving", "vault_leaving_devices", "vault_taken_over_snapshot", "vault_later_key", "vault_read_again", "vault_first_reading", "vault_read_whole",
            "vault_refused", "vault_bare_storage", "vault_words_shown", "vault_words_tries", "twins_told", "names_shared",
            "source_parts_swept", "children_before", "sources_before",
        )
    }
}
