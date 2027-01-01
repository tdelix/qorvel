package io.github.zimbrel.qorvel.core.movies

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * The sort each profile chose, for the movies and for the series apart, kept in `device_setting`: this device only, never synchronised. Every
 * call blocks on the database.
 */
class TitleSortStore(private val settings: DeviceSettingStore) {
    /** That of [profileId] for [kind] now, then each time it changes; null for none, or for one that cannot be read. */
    fun follow(profileId: String, kind: TitleKind): Flow<TitleSort?> = settings.follow(key(profileId, kind)).map { it?.let(TitleSort::decode) }

    fun save(profileId: String, kind: TitleKind, sort: TitleSort) = settings.put(key(profileId, kind), sort.encode())

    /** Forgets those of [profileId]. */
    fun clear(profileId: String) = settings.putAll(TitleKind.entries.associate { key(profileId, it) to null })

    /** Never to be renamed. */
    private fun key(profileId: String, kind: TitleKind) = when (kind) {
        TitleKind.MOVIES -> "movies_sort:$profileId"
        TitleKind.SERIES -> "series_sort:$profileId"
    }
}
