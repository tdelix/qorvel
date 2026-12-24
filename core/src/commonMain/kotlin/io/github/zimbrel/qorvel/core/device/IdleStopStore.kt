package io.github.zimbrel.qorvel.core.device

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore

/**
 * After how many hours of play with nobody at the remote playback stops, kept in `device_setting` (this device only, never
 * synchronised); null for never, which is also what an unreadable value gives. Every call blocks on the database.
 */
class IdleStopStore(private val settings: DeviceSettingStore) {
    fun load(): Int? = settings.get(SETTING_KEY)?.toIntOrNull()?.takeIf { it in HOURS }

    fun save(hours: Int?) = settings.put(SETTING_KEY, hours?.takeIf { it in HOURS }?.toString().orEmpty())

    companion object {
        const val SETTING_KEY = "idle_stop_hours"

        /** The delays offered. */
        val HOURS = 1..4
    }
}
