package io.github.zimbrel.qorvel.core.device

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * The playlist each profile watched last, by its identifier, kept in `device_setting`: this device only, never synchronised. It may have been
 * deleted since. Every call blocks on the database.
 */
class LastPlaylistStore(private val settings: DeviceSettingStore) {
    /** That of the profile [profileId] now, then each time it changes; null for none. */
    fun follow(profileId: String): Flow<String?> = settings.follow(key(profileId)).map { it?.ifEmpty { null } }

    internal fun of(profileId: String): String? = settings.get(key(profileId))?.ifEmpty { null }

    fun save(profileId: String, playlist: String) = settings.put(key(profileId), playlist)

    fun clear(profileId: String) = settings.putAll(mapOf(key(profileId) to null))

    private fun key(profileId: String) = "last_playlist:$profileId"
}
