package io.github.zimbrel.qorvel.core.device

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore

/**
 * Whether a channel may open with its first requests one after the other, without the pause between two, kept in `device_setting` (this
 * device only, never synchronised). Off until chosen, and when the value is unreadable. Every call blocks on the database.
 */
class FasterZapStore(private val settings: DeviceSettingStore) {
    fun load(): Boolean = settings.get(SETTING_KEY) == ON

    fun save(isFaster: Boolean) = settings.put(SETTING_KEY, if (isFaster) ON else OFF)

    companion object {
        const val SETTING_KEY = "faster_zaps"
        private const val ON = "true"
        private const val OFF = "false"
    }
}
