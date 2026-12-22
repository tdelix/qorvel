package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelCorrections
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.EffectivePlaylist
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.PlaylistChannel
import io.github.zimbrel.qorvel.core.overlay.membersOf
import io.github.zimbrel.qorvel.core.overlay.playlistsOf
import io.github.zimbrel.qorvel.core.overlay.toField

/**
 * Reads the lists that a profile made ([io.github.zimbrel.qorvel.core.overlay.ProfilePlaylists]) along with its list in place, which tells what shows
 * of their channels. [isAdult] tells it by a name, of a channel of which nothing else is left. To be called in the transaction that reads the list.
 */
internal class PlaylistReading(private val database: QorvelDatabase, private val isAdult: (String?) -> Boolean) {

    /** Those of profile [profileId], its list showing [channels], by the names [shown], its adult ones with [showsAdults] alone. */
    fun read(profileId: String, channels: Map<Channel, EffectiveChannel>, shown: ListNames, showsAdults: Boolean): List<EffectivePlaylist> {
        val lists = database.playlistsOf(profileId)
        if (lists.isEmpty()) return emptyList()
        val members = lists.mapValues { (id, content) -> database.membersOf(OverlayRecord.Playlist(profileId, id), content) }
        val all = members.values.flatten().toSet()
        // Read whatever shows: what a number is does not depend on it.
        val leaders = all.readAtOnce { sourceId, keys ->
            database.effectiveListQueries.selectLeaders(profileId, sourceId, keys).executeAsList().associate { it.member_key to Channel(sourceId, it.channel_key) }
        }
        fun lineOf(channel: Channel) = leaders[channel] ?: channel
        val missing = missingNames(profileId, all.filter { lineOf(it) !in channels }, shown, showsAdults)
        return lists.map { (id, content) ->
            val lines = members.getValue(id).groupBy(::lineOf).entries.mapIndexedNotNull { rank, (line, its) ->
                val number = content.firstNumber + rank
                val name = channels[line]?.name
                when {
                    name != null -> PlaylistChannel(line, number, name, its)
                    line in missing -> PlaylistChannel(line, number, missing[line], its, isMissing = true)
                    else -> null
                }
            }
            EffectivePlaylist(id, content.name, lines.mapIndexed { at, it -> it.copy(number = content.firstNumber + at) })
        }
    }

    /** The name of each of [channels] that is no longer delivered, those the profile hid and those it may not see left out. */
    private fun missingNames(profileId: String, channels: List<Channel>, shown: ListNames, showsAdults: Boolean): Map<Channel, String?> {
        if (channels.isEmpty()) return emptyMap()
        val delivered = channels.readAtOnce { sourceId, keys -> database.channelQueries.selectVariantFacts(sourceId, keys).executeAsList().associateBy { it.key } }
        val hidden = database.overlaySetQueries.selectElements(OverlayRecord.Hidden(profileId).encode()).executeAsList().toSet()
        val gone = channels.filter { it !in delivered && it.encode() !in hidden }
        val lastKnown = gone.readAtOnce { sourceId, keys -> database.channelQueries.selectLastKnownAmong(sourceId, keys).executeAsList().associateBy { it.key } }
        return buildMap {
            gone.forEach { channel ->
                val last = lastKnown[channel]
                val told = if (last == null) deliveredNameOf(channel) else null
                if (!showsAdults && (last?.is_adult ?: isAdult(told))) return@forEach
                put(channel, shown.names[channel] ?: last?.let { shown.nameOf(it.name, it.shown_name) } ?: told)
            }
        }
    }

    /** The name it had when a gesture was made of it. */
    private fun deliveredNameOf(channel: Channel): String? = ChannelCorrections.of(
        database.overlayFieldQueries.selectByRecord(OverlayRecord.ChannelMeta(channel).encode()).executeAsList().associate { it.field_ to it.toField() },
    ).deliveredName
}

/** What [read] gives of each by its key, a few hundred of one source at a time. */
internal inline fun <T : Any> Collection<Channel>.readAtOnce(read: (String, List<String>) -> Map<String, T>): Map<Channel, T> = buildMap {
    this@readAtOnce.groupBy({ it.sourceId }, { it.key }).forEach { (sourceId, keys) ->
        keys.distinct().chunked(ChannelStore.KEYS_AT_ONCE).forEach { some -> read(sourceId, some).forEach { (key, its) -> put(Channel(sourceId, key), its) } }
    }
}
