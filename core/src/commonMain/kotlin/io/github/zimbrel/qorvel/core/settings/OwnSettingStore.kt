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

    /** Changes the value of this device. False, and nothing written, when it has none of its own: the change then goes in the record, for every device. */
    fun set(target: SettingTarget, value: OverlayValue): Boolean = isOwn(target).also { if (it) settings.put(target.key, write(value)) }

    /** From now on [target] is what the devices share; the value of this one is forgotten. */
    fun follow(target: SettingTarget) = settings.remove(target.key)

    /** Whether the other devices are told of the [field] of record [recordId] when it is written here. */
    fun isPublished(recordId: String, field: String): Boolean {
        if (!registry.isPublishable(recordId, field)) return false
        val target = OverlayRecord.decode(recordId)?.let { registry.targetOf(it, field) }
        return target == null || !isOwn(target)
    }

    /** Forgets what is of profile [profileId], deleted. */
    internal fun forgetProfile(profileId: String) =
        registry.settings.filter { it.isDetachable && it.default == SettingScope.PROFILE }.forEach { follow(SettingTarget(it, profileId)) }

    private val SettingTarget.key: String get() = "own_setting:" + OverlayPath.encode(record.encode(), field)

    private fun write(value: OverlayValue): String = when (value) {
        is OverlayValue.Text -> "$TEXT${value.value}"
        is OverlayValue.Integer -> "$INTEGER${value.value}"
        OverlayValue.Cleared -> ""
        is OverlayValue.Sealed -> throw IllegalArgumentException("A secret is no setting of a device")
    }

    /** What [write] wrote; anything else is the default. */
    private fun read(text: String): OverlayValue = when {
        text.startsWith(TEXT) -> OverlayValue.Text(text.removePrefix(TEXT))
        text.startsWith(INTEGER) -> text.removePrefix(INTEGER).toLongOrNull()?.let(OverlayValue::Integer) ?: OverlayValue.Cleared
        else -> OverlayValue.Cleared
    }

    private companion object {
        const val TEXT = "text:"
        const val INTEGER = "integer:"
    }
}
