package io.github.zimbrel.qorvel.core.settings

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.overlay.OverlayPath
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.OverlayValue

/**
 * The shared settings of which this device keeps a value of its own: it wins here, and no other device is told of it. What the others
 * share goes on being received beside it, in the record of the setting, and is found as it is by [follow].
 *
 * Every call blocks on the database, as those of [settings].
 */
class OwnSettingStore(private val settings: DeviceSettingStore, private val registry: SettingRegistry = SettingRegistry.ALL) {

    fun isOwn(target: SettingTarget): Boolean = settings.get(target.key) != null

    /** The value of [target] on this device, [shared] being the one its record holds, `null` when it holds none. */
    fun valueOf(target: SettingTarget, shared: OverlayValue?): OverlayValue? {
        val kept = settings.get(target.key) ?: return shared
        return read(kept).takeIf { it != OverlayValue.Cleared }
    }

    /** From now on [target] is of this device, with the value it has: [shared] unless it was so already. */
    fun keep(target: SettingTarget, shared: OverlayValue?) {
        require(target.setting.isDetachable) { "${target.setting.key} is the same on every device" }
        if (!isOwn(target)) settings.put(target.key, write(shared ?: OverlayValue.Cleared))
    }

    /**
     * Changes the value of this device. False, and nothing written, when it has none of its own: the change then goes in the record, for every device. The value it
     * has already keeps its date: it would otherwise win over what another device wrote for this one meanwhile.
     */
    fun set(target: SettingTarget, value: OverlayValue): Boolean {
        if (!isOwn(target)) return false
        val changed = write(value)
        settings.put(target.key, changed)
        return true
    }

    /** From now on [target] is what the devices share; the value of this one is forgotten. */
    fun follow(target: SettingTarget) = settings.remove(target.key)

    /**
     * Whether the other devices are told of the [field] of record [recordId] when it is written here. What this one keeps for itself is not in that record, which
     * has what they share alone: a change of it that waits is told, though the setting is kept here since.
     */
    fun isPublished(recordId: String, field: String): Boolean {
        if (!registry.isPublishable(recordId, field)) return false
        val target = OverlayRecord.decode(recordId)?.let { registry.targetOf(it, field) }
        return target == null || !isOwn(target)
    }

    /** Forgets what is of profile [profileId], deleted. */
    internal fun forgetProfile(profileId: String) = ofProfiles().forEach { follow(SettingTarget(it, profileId)) }

    /**
     * Gives profile [keptId] the values of profile [goneId], merged into it, but where it has its own already: that nothing is chosen is one as well. They keep
     * their dates.
     */
    internal fun moveProfile(goneId: String, keptId: String) =
        ofProfiles().forEach { setting ->
            val (gone, kept) = listOf(goneId, keptId).map { SettingTarget(setting, it) }
            val taken = settings.get(gone.key) ?: return@forEach
            if (!isOwn(kept)) settings.put(kept.key, taken)
            follow(gone)
        }

    private fun ofProfiles(): List<Setting> = registry.settings.filter { it.isDetachable && it.default == SettingScope.PROFILE }

    private val SettingTarget.key: String get() = keyOf(this)

    internal companion object {
        const val PREFIX = "own_setting:"
        private const val TEXT = "text:"
        private const val INTEGER = "integer:"

        fun keyOf(target: SettingTarget): String = PREFIX + OverlayPath.encode(target.record.encode(), target.field)

        /** The setting [keyOf] gave [key] for, `null` when it is none that a device may have a value of its own of. */
        fun targetOf(key: String, registry: SettingRegistry): SettingTarget? {
            val parts = OverlayPath.decode(key.removePrefix(PREFIX))
            if (parts.size != 2) return null
            return OverlayRecord.decode(parts[0])?.let { registry.targetOf(it, parts[1]) }?.takeIf { it.setting.isDetachable && keyOf(it) == key }
        }

        fun write(value: OverlayValue): String = when (value) {
            is OverlayValue.Text -> "$TEXT${value.value}"
            is OverlayValue.Integer -> "$INTEGER${value.value}"
            OverlayValue.Cleared -> ""
            is OverlayValue.Sealed -> throw IllegalArgumentException("A secret is no setting of a device")
        }

        /** What [write] wrote; anything else is the default. */
        fun read(text: String): OverlayValue = when {
            text.startsWith(TEXT) -> OverlayValue.Text(text.removePrefix(TEXT))
            text.startsWith(INTEGER) -> text.removePrefix(INTEGER).toLongOrNull()?.let(OverlayValue::Integer) ?: OverlayValue.Cleared
            else -> OverlayValue.Cleared
        }
    }
}
