package io.github.zimbrel.qorvel.core.settings

import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.changes
import io.github.zimbrel.qorvel.core.device.RenderLevelStore
import io.github.zimbrel.qorvel.core.overlay.AuthorClockGuard
import io.github.zimbrel.qorvel.core.overlay.AuthoredStamp
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.DeviceAnswer
import io.github.zimbrel.qorvel.core.overlay.DeviceField
import io.github.zimbrel.qorvel.core.overlay.DeviceIdentity
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.HlcStep
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.OverlayRows
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.SUBTITLE_LANGUAGES
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.stampAsAuthor
import io.github.zimbrel.qorvel.core.overlay.toField
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.uuid.Uuid

/**
 * Keeps the settings of this device and its record ([SharedRecord.Device]) alike: what is changed here is told there, and what another device wrote there is
 * applied here, then answered. Of two changes of one setting the later one stays. The records of the other devices are not looked at.
 *
 * A setting that the app keeps has the date of its last change and no clock value. What is applied takes the date of its write, so that a write made between
 * that one and its arrival is not taken for an older one. A date still to come is that of a clock that was ahead and was put right since: it says nothing of when
 * the setting was changed, and what another device writes takes its place.
 *
 * [onApplied] is told of the settings that were written elsewhere and that the device now has, by their key in `device_setting`, once they are kept.
 *
 * A device that takes a place in the vault again has another record: what is in the former one is not its own any more.
 */
class DeviceSettingExchange(
    private val database: QorvelDatabase,
    private val identity: DeviceIdentity,
    private val clock: HybridLogicalClock,
    private val guard: AuthorClockGuard,
    private val card: DeviceCard,
    private val ioContext: CoroutineContext,
    private val registry: SettingRegistry = SettingRegistry.ALL,
    private val onApplied: suspend (keys: Set<String>) -> Unit = {},
) {
    private val settings = database.deviceSettingQueries
    private val fields = database.overlayFieldQueries
    private val rows = OverlayRows(database)
    private val forms = card.settings.associateBy { it.key }

    /** Emits each time a setting of this device changes. */
    fun changes(): Flow<Unit> = settings.count().changes().map { held() }.distinctUntilChanged().drop(1).map { }.flowOn(ioContext)

    /**
     * Tells what changed here, applies what was written elsewhere. Nothing is written, and no clock value taken, when both say the same, nor while the clock of
     * this device is wrong.
     *
     * @throws IllegalStateException if the last clock value cannot be read; any error of the database.
     */
    suspend fun settle() {
        if (withContext(ioContext) { database.transactionWithResult { Settling(now = null).run() } }) return
        // Those of one setting each: an answer and the value that goes with it are two fields.
        val now = (clock.stampAsAuthor(guard) as? AuthoredStamp.Stamped)?.hlc ?: return
        val applied = withContext(ioContext) { database.transactionWithResult { Settling(now).apply { run() }.applied.toSet() } }
        if (applied.isNotEmpty()) onApplied(applied)
    }

    /** What this device holds of one field of its record, and when it was changed. */
    private data class Held(val value: OverlayValue, val changedAt: Long)

    /** What the app keeps, by field of the record; what it does not read is not there. */
    private fun held(): Map<DeviceField, Held> = buildMap {
        for (form in card.settings) {
            val kept = if (form.isOfChannels) between("${form.key}.") else listOfNotNull(settings.selectByKey(form.key).executeAsOneOrNull())
            for (row in kept) {
                if (form.isOfChannels && channelOf(row.key) == null) continue
                form.told(row.value_)?.let { put(DeviceField.Setting(row.key), Held(it, row.updated_at)) }
            }
        }
        for (row in between(OwnSettingStore.PREFIX)) {
            val target = OwnSettingStore.targetOf(row.key, registry) ?: continue
            put(DeviceField.Own(target.record.encode(), target.field), Held(ownTold(target, OwnSettingStore.read(row.value_)), row.updated_at))
        }
    }

    private fun between(prefix: String) = settings.selectBetween(prefix, prefix.dropLast(1) + (prefix.last() + 1)).executeAsList()

    private fun channelOf(key: String): Channel? = ListItem.decode(key.substringAfter('.', "")) as? Channel

    /** A device may keep for itself that nothing is chosen, whatever the others share: a cleared field would say that it keeps nothing for itself. */
    private fun ownTold(target: SettingTarget, value: OverlayValue): OverlayValue = when {
        value == OverlayValue.Cleared -> NOTHING_CHOSEN
        value == NO_SUBTITLES && target.setting.key == SUBTITLE_LANGUAGES -> NO_SUBTITLES_TOLD
        else -> value
    }

    /** What [ownTold] was given. */
    private fun ownRead(target: SettingTarget, told: OverlayValue): OverlayValue = when {
        told == NOTHING_CHOSEN -> OverlayValue.Cleared
        told == NO_SUBTITLES_TOLD && target.setting.key == SUBTITLE_LANGUAGES -> NO_SUBTITLES
        else -> told
    }

    /** One run, in its transaction. Without a clock value it only looks whether there is something to write. */
    private inner class Settling(private val now: Hlc?) {
        private val device = "${Identifier(Uuid.parse(identity.id).toByteArray())}"
        private val record = SharedRecord.Device(device).encode()
        private val told = fields.selectByRecord(record).executeAsList().associate { it.field_ to it.toField() }
        private val writes = mutableListOf<OverlayField>()

        /** The keys of what this device now has as another one wrote it. */
        val applied = mutableSetOf<String>()

        /** What is dated after it is not to be trusted. The time of the device, for [now] may be ahead of it until the journal brings the clock back. */
        private val latest = (guard.earliest() + guard.limit).toEpochMilliseconds()

        /** Whether there was nothing to do. */
        fun run(): Boolean {
            val held = held()
            val ofRecord = told.keys.mapNotNull(DeviceField::decode).filter { it is DeviceField.Setting || it is DeviceField.Own }
            var isQuiet = true
            for (field in held.keys + ofRecord) if (!settle(field, held[field])) isQuiet = false
            for ((field, value) in about()) if (told[field.encode()]?.value != value) {
                isQuiet = false
                tell(field, value, changedAt = null)
            }
            if (now != null && writes.isNotEmpty()) rows.keepFields(writes, isOwn = true)
            return isQuiet
        }

        /** False when there is something to write, which it does with a clock value. */
        private fun settle(field: DeviceField, held: Held?): Boolean {
            val write = told[field.encode()]
            if (write == null || !isToTreat(field, write)) {
                val value = held?.value ?: OverlayValue.Cleared
                // What a version that knows more told stays.
                if (value == (write?.value ?: OverlayValue.Cleared) || (held == null && !isKnown(field))) return true
                tell(field, value, held?.changedAt)
                return false
            }
            if (held != null && held.value != write.value && held.changedAt > write.hlc.physicalMillis && held.changedAt <= latest) {
                tell(field, held.value, held.changedAt)
                return false
            }
            // Its profile or its source may be on its way.
            if (!isThere(field)) return true
            treat(field, held, write)
            return false
        }

        /** Whether another device wrote it, and this one has not answered yet. */
        private fun isToTreat(field: DeviceField, write: OverlayField): Boolean =
            write.hlc.deviceId != identity.id && answerTo(field)?.clock != write.hlc

        private fun answerTo(field: DeviceField): DeviceAnswer? =
            (told[DeviceField.Answer(field).encode()]?.value as? OverlayValue.Text)?.let { DeviceAnswer.decode(it.value) }

        private fun treat(field: DeviceField, held: Held?, write: OverlayField) {
            if (now == null) return
            val change = changeFor(field, write.value)
            val kept = if (change == null) held?.value else change.value?.let { change.toldAs(it) }
            change?.let { (key, value) ->
                applied += key
                if (value == null) settings.deleteByKey(key) else settings.replace(key, value, minOf(write.hlc.physicalMillis, now.physicalMillis))
                if (field is DeviceField.Own) targetOf(field)?.let(database::outdateListOf)
            }
            writes += OverlayField(record, DeviceField.Answer(field).encode(), OverlayValue.Text(DeviceAnswer(write.hlc, isApplied = change != null).encode()), now)
            // The one that is in use: brought back within its bounds, or the former one.
            if ((kept ?: OverlayValue.Cleared) != write.value) tell(field, kept ?: OverlayValue.Cleared, changedAt = null)
        }

        private fun tell(field: DeviceField, value: OverlayValue, changedAt: Long?) {
            if (now == null) return
            val name = field.encode()
            val dated = HlcStep.ofFormerWrite(changedAt, now)
            writes += OverlayField(record, name, value, if (told[name]?.let { dated <= it.hlc } == true) now else dated)
        }
    }

    /** The row of [key] with [value], or without one; [toldAs] says what the others are told of it. */
    private class Change(val key: String, val value: String?, val toldAs: (String) -> OverlayValue?) {
        operator fun component1() = key
        operator fun component2() = value
    }

    /** What [value] makes of the settings of this device, null when it cannot have it. */
    private fun changeFor(field: DeviceField, value: OverlayValue): Change? = when (field) {
        is DeviceField.Setting -> formOf(field)?.let { form ->
            when {
                value == OverlayValue.Cleared -> Change(field.key, null, form.told)
                form.isOfChannels && isFull(field.key) -> null
                else -> form.stored(value)?.let { Change(field.key, it, form.told) }
            }
        }
        is DeviceField.Own -> targetOf(field)?.let { target ->
            val read = ownRead(target, value)
            val isPossible = read == OverlayValue.Cleared || read == NO_SUBTITLES ||
                (target.setting.takes(value) && (value !is OverlayValue.Text || value.value.isWithin(MAX_OWN_TEXT_BYTES)))
            val text = if (value == OverlayValue.Cleared) null else OwnSettingStore.write(read)
            if (isPossible) Change(OwnSettingStore.keyOf(target), text) { ownTold(target, OwnSettingStore.read(it)) } else null
        }
        else -> null
    }

    /** Whether [key] would be one more than this device takes for the channels of one source. */
    private fun isFull(key: String): Boolean {
        val source = channelOf(key)?.sourceId ?: return false
        if (settings.selectByKey(key).executeAsOneOrNull() != null) return false
        val prefix = "${key.substringBefore('.')}.${Channel(source, "").encode()}"
        return settings.countBetween(prefix, DeviceSettingStore.afterAll(prefix)).executeAsOne() >= MAX_CHANNELS_OF_A_SOURCE
    }

    private fun formOf(field: DeviceField.Setting): DeviceSettingForm? {
        val form = forms[field.key.substringBefore('.')] ?: return null
        return form.takeIf { if (it.isOfChannels) channelOf(field.key) != null else field.key == it.key }
    }

    private fun targetOf(field: DeviceField.Own): SettingTarget? =
        OverlayRecord.decode(field.recordId)?.let { registry.targetOf(it, field.name) }?.takeIf { it.setting.isDetachable }

    private fun isKnown(field: DeviceField): Boolean = when (field) {
        is DeviceField.Setting -> formOf(field) != null
        is DeviceField.Own -> targetOf(field) != null
        else -> false
    }

    private fun isThere(field: DeviceField): Boolean =
        field.profiles.all { id -> database.profileQueries.selectAll().executeAsList().any { it.id == id } } &&
            field.sources.all { database.sourceQueries.selectById(it).executeAsOneOrNull() != null }

    /** What the device says of itself. */
    private fun about(): Map<DeviceField, OverlayValue> = buildMap {
        put(DeviceField.About("model"), OverlayValue.Text(card.model))
        put(DeviceField.About("app_version"), OverlayValue.Text(card.appVersion))
        put(DeviceField.About("settings"), OverlayValue.Text(card.settingsToJson()))
        settings.selectByKey(RenderLevelStore.LEVEL_KEY).executeAsOneOrNull()?.let { put(DeviceField.About(it.key), OverlayValue.Text(it.value_)) }
    }

    private companion object {
        /** What a device takes from the others: far more than anybody sets, so that none of them can fill it. */
        const val MAX_OWN_TEXT_BYTES = 1024
        const val MAX_CHANNELS_OF_A_SOURCE = 1_000L

        val NOTHING_CHOSEN = OverlayValue.Text("")

        /** As the profile and the device keep it; under `own/` the empty text is [NOTHING_CHOSEN], and this is told as [NO_SUBTITLES_TOLD], which is no language. */
        val NO_SUBTITLES = OverlayValue.Text("")
        val NO_SUBTITLES_TOLD = OverlayValue.Text("none")
    }
}
