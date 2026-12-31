package io.github.zimbrel.qorvel.core.device

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore

/**
 * Whether playback goes on in a small window when the app is left, kept in `device_setting` (this device only, never
 * synchronised); on until it is turned off, which is also what an unreadable value gives. Every call blocks on the database.
 */
class SmallWindowStore(private val settings: DeviceSettingStore) {
    fun load(): Boolean = settings.get(SETTING_KEY)?.toBooleanStrictOrNull() ?: true

    fun save(on: Boolean) = settings.put(SETTING_KEY, on.toString())

    companion object {
        const val SETTING_KEY = "small_window"
    }
}
