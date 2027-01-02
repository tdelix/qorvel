package io.github.zimbrel.qorvel.core.settings

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.changes
import io.github.zimbrel.qorvel.core.db.outdateList
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.model.GroupMode
import io.github.zimbrel.qorvel.core.overlay.ACCENT
import io.github.zimbrel.qorvel.core.overlay.AUDIO_LANGUAGES
import io.github.zimbrel.qorvel.core.overlay.BACKGROUND
import io.github.zimbrel.qorvel.core.overlay.GROUP_MODE
import io.github.zimbrel.qorvel.core.overlay.GROUP_VARIANTS
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.RANKING
import io.github.zimbrel.qorvel.core.overlay.SHOW_NUMBERS
import io.github.zimbrel.qorvel.core.overlay.SIMPLE_NAMES
import io.github.zimbrel.qorvel.core.overlay.SUBTITLE_LANGUAGES
import io.github.zimbrel.qorvel.core.overlay.SourceParts
import io.github.zimbrel.qorvel.core.overlay.UI_LANGUAGE
import io.github.zimbrel.qorvel.core.overlay.fieldsOf
import io.github.zimbrel.qorvel.core.overlay.toField
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlin.time.Clock

/**
 * Which settings of a profile this device keeps for itself, for the user to choose. Every call blocks on the database, as those of
 * [DeviceSettingStore].
 */
class OwnSettings(private val database: QorvelDatabase, clock: Clock) {
    private val store = OwnSettingStore(DeviceSettingStore(database, clock))

    /**
     * Whether this device keeps its own value of each setting of [profileId] that may be shared, by key: now, then each time it changes. Null while there
     * is nobody to share them with, the device having no vault; one that keeps a value from the time of a vault may still give it up.
     */
    fun follow(profileId: String): Flow<Map<String, Boolean>?> =
        merge(database.vaultQueries.selectOne().changes(), database.deviceSettingQueries.count().changes()).map { read(profileId) }.distinctUntilChanged()

    /** Now, then each time that a setting of [profileId], or of this device, may have changed; now alone while [follow] tells nothing. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun changes(profileId: String): Flow<Unit> = follow(profileId).map { it != null }.distinctUntilChanged().flatMapLatest { isShared ->
        if (!isShared) return@flatMapLatest flowOf(Unit)
        val layout = database.overlayFieldQueries.selectByRecord(OverlayRecord.Layout(profileId).encode())
        merge(layout.changes(), database.deviceSettingQueries.count().changes())
    }.conflate()

    private fun read(profileId: String): Map<String, Boolean>? {
        val areOwn = DETACHABLE.associate { it.key to store.isOwn(SettingTarget(it, profileId)) }
        return areOwn.takeIf { true in it.values || database.vaultQueries.selectOne().executeAsOneOrNull() != null }
    }

    /**
     * From now on this device keeps for itself the settings [keys] of [profileId], with the values they have, or takes again those that the devices share.
     * All of them, or none.
     */
    fun setOwn(profileId: String, keys: Collection<String>, isOwn: Boolean) = database.transaction {
        for (target in keys.map { settingTarget(it, profileId) }) {
            if (isOwn) {
                store.keep(target, database.sharedValue(target))
            } else if (store.isOwn(target)) {
                store.follow(target)
                database.outdateListOf(target)
            }
        }
    }

    private companion object {
        val DETACHABLE = SettingRegistry.ALL.settings.filter { it.isDetachable }
    }
}

/** The setting [key] of [profileId]. */
internal fun settingTarget(key: String, profileId: String) = SettingTarget(checkNotNull(SettingRegistry.ALL.find(key)) { "$key is no setting" }, profileId)

/** What the devices share as [target], whatever this one keeps for itself; null when nothing is chosen. */
private fun QorvelDatabase.sharedValue(target: SettingTarget): OverlayValue? {
    if (target.setting.place != SettingPlace.PROFILE) return overlayFieldQueries.selectField(target.record.encode(), target.field).executeAsOneOrNull()?.toField()?.value
    val row = profileQueries.selectById(checkNotNull(target.profileId)).executeAsOneOrNull() ?: return null
    return when (target.setting.key) {
        UI_LANGUAGE -> row.ui_language
        AUDIO_LANGUAGES -> row.audio_languages
        SUBTITLE_LANGUAGES -> row.subtitle_languages
        ACCENT -> row.accent
        BACKGROUND -> row.background
        else -> error("${target.setting.key} is the same on every device")
    }?.let(OverlayValue::Text)
}

private fun QorvelDatabase.ownText(target: SettingTarget): String? = deviceSettingQueries.selectByKey(OwnSettingStore.keyOf(target)).executeAsOneOrNull()?.value_

/** What this device keeps for itself of [target], cleared when that is nothing; null when it follows the others. */
internal fun QorvelDatabase.ownValue(target: SettingTarget): OverlayValue? = ownText(target)?.let(OwnSettingStore::read)

internal fun QorvelDatabase.isOwn(target: SettingTarget): Boolean = ownText(target) != null

/** Gives this device [value] as its own of [target]. In a transaction. */
internal fun QorvelDatabase.replaceOwn(target: SettingTarget, value: OverlayValue, atMillis: Long) {
    deviceSettingQueries.replace(OwnSettingStore.keyOf(target), OwnSettingStore.write(value), atMillis)
    outdateListOf(target)
}

/** The list of the profile is made, or read, from some of its settings: what this device has of [target] changed. In a transaction. */
internal fun QorvelDatabase.outdateListOf(target: SettingTarget) {
    if (target.setting.place == SettingPlace.LAYOUT && target.setting.key in OF_THE_LIST) target.profileId?.let { outdateList(it) }
}

/** The rankings and the modes of the groups only pick one of the lists, which are made for each. */
private val OF_THE_LIST = setOf(GROUP_VARIANTS, SIMPLE_NAMES, SHOW_NUMBERS)

/** The [field] of how [profileId] groups its lists on this device: its own, or the one the devices share. */
internal fun QorvelDatabase.layoutFieldHere(profileId: String, field: String): OverlayField? {
    val target = settingTarget(field, profileId)
    val record = target.record.encode()
    val own = ownText(target) ?: return overlayFieldQueries.selectField(record, field).executeAsOneOrNull()?.toField()
    return OwnSettingStore.read(own).takeIf { it != OverlayValue.Cleared }?.let { OverlayField(record, field, it, UNDATED) }
}

/** Every [layoutFieldHere] of [profileId], by field. */
internal fun QorvelDatabase.layoutHere(profileId: String): Map<String, OverlayField> =
    LAYOUT_FIELDS.mapNotNull { layoutFieldHere(profileId, it) }.associateBy { it.field }

/** As it is in the list that [parts] are of. */
internal fun QorvelDatabase.layoutHere(profileId: String, parts: SourceParts): Map<String, OverlayField> {
    val shared = parts.fieldsOf(fieldsOf(OverlayRecord.Layout(profileId)))
    // What is said of one source is under a name of its own.
    return LAYOUT_FIELDS.mapNotNull { field -> (if (isOwn(settingTarget(field, profileId))) layoutFieldHere(profileId, field) else shared[field])?.let { field to it } }.toMap()
}

private val LAYOUT_FIELDS = SettingRegistry.ALL.settings.filter { it.place == SettingPlace.LAYOUT }.map { it.key }

/** The clock value of no write: what a device keeps for itself is merged with nothing. */
private val UNDATED = Hlc(physicalMillis = 0, counter = 0, deviceId = "")

/** Whether [value] is one of those that this version has for a setting that a device may keep for itself, as its own screens would give it. */
fun Setting.takes(value: OverlayValue): Boolean {
    val text = (value as? OverlayValue.Text)?.value
    return when (key) {
        UI_LANGUAGE -> text != null && LANGUAGE.matches(text) && text.substringBefore('-').lowercase() in TRANSLATED
        AUDIO_LANGUAGES, SUBTITLE_LANGUAGES -> text != null && text.split(',').all(LANGUAGE::matches)
        ACCENT -> text != null && COLOUR.matches(text)
        BACKGROUND -> text in BACKGROUNDS
        RANKING -> ChannelRanking.entries.any { it.code == text }
        GROUP_MODE -> GroupMode.entries.any { it.code == text }
        else -> type == SettingType.FLAG && value is OverlayValue.Integer && value.value in 0..1
    }
}

private val LANGUAGE = Regex("[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})*")
private val COLOUR = Regex("#[0-9a-f]{6}")
private val TRANSLATED = setOf("de", "en", "es", "fr", "nl")
private val BACKGROUNDS = setOf("night", "slate", "black", "ink")
