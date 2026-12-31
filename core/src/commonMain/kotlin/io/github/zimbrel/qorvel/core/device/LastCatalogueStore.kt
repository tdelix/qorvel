package io.github.zimbrel.qorvel.core.device

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.overlay.TitleKind

/**
 * The catalogue the viewer chose last where the movies and the series share an entry of the menu, kept in `device_setting` (this device only,
 * never synchronised); the movies until one is chosen, and for an unreadable value. Every call blocks on the database.
 */
class LastCatalogueStore(private val settings: DeviceSettingStore) {
    fun load(): TitleKind = if (settings.get(SETTING_KEY) == SERIES) TitleKind.SERIES else TitleKind.MOVIES

    fun save(kind: TitleKind) = settings.put(SETTING_KEY, if (kind == TitleKind.SERIES) SERIES else MOVIES)

    companion object {
        const val SETTING_KEY = "last_catalogue"
        private const val MOVIES = "movies"
        private const val SERIES = "series"
    }
}
