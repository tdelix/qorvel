package io.github.zimbrel.qorvel.core.device

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ListItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * The channels each profile took out of those it watched last, until it watches them again, kept in `device_setting`: this device only, as
 * the history, which keeps them. Every call blocks on the database.
 */
class RecentRemovals(private val settings: DeviceSettingStore) {
    /** Those of the profile [profileId] now, then each time they change. */
    fun follow(profileId: String): Flow<Set<Channel>> = settings.followAll(prefix(profileId)).map { it.channels(profileId) }

    fun of(profileId: String): Set<Channel> = settings.startingWith(prefix(profileId)).channels(profileId)

    fun add(profileId: String, channels: Collection<Channel>) = settings.putAll(channels.associate { prefix(profileId) + it.encode() to "" })

    /** [channels] are among those watched last again. */
    fun remove(profileId: String, channels: Collection<Channel>) = settings.putAll(channels.associate { prefix(profileId) + it.encode() to null })

    fun clear(profileId: String) = settings.putAll(settings.startingWith(prefix(profileId)).mapValues { null })

    /** The source [sourceId] is gone: so are its channels, in every profile. */
    fun clearOfSource(sourceId: String) = settings.putAll(settings.startingWith(PREFIX).filterKeys { channelOf(it.removePrefix(PREFIX).substringAfter(':'))?.sourceId == sourceId }.mapValues { null })

    /** When each of those of the profile [profileId] was taken out. */
    internal fun datesOf(profileId: String): Map<Channel, Long> =
        settings.datesOf(prefix(profileId)).entries.mapNotNull { (key, at) -> channelOf(key.removePrefix(prefix(profileId)))?.let { it to at } }.toMap()

    /** As [add], as if at [atMillis]. */
    internal fun addDated(profileId: String, channel: Channel, atMillis: Long) = settings.putDated(prefix(profileId) + channel.encode(), "", atMillis)

    private fun Map<String, String>.channels(profileId: String): Set<Channel> = keys.mapNotNullTo(LinkedHashSet()) { channelOf(it.removePrefix(prefix(profileId))) }

    private fun channelOf(encoded: String): Channel? = ListItem.decode(encoded) as? Channel

    private companion object {
        const val PREFIX = "recent_removed:"

        fun prefix(profileId: String) = "$PREFIX$profileId:"
    }
}
