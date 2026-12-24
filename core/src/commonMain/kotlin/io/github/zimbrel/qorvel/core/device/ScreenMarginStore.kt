package io.github.zimbrel.qorvel.core.device

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore

/**
 * How much of each side of the screen is left empty, in percent of its width and of its height, kept in `device_setting` (this device
 * only, never synchronised). None when the value is unreadable. Every call blocks on the database, as those of [settings].
 */
class ScreenMarginStore(private val settings: DeviceSettingStore) {
    fun load(): Int = settings.get(SETTING_KEY)?.toIntOrNull()?.coerceIn(RANGE) ?: RANGE.first

    fun save(percent: Int) = settings.put(SETTING_KEY, percent.coerceIn(RANGE).toString())

    companion object {
        const val SETTING_KEY = "screen_margin"

        /** Beyond it, the smallest texts could no longer be read from a sofa. */
        val RANGE = 0..5
    }
}
