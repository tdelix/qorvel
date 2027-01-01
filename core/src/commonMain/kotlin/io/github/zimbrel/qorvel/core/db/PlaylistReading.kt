package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.classify.ClassifyDictionaries
import io.github.zimbrel.qorvel.core.epg.VariantNames
import io.github.zimbrel.qorvel.core.epg.variantLines
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelCorrections
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.EffectivePlaylist
import io.github.zimbrel.qorvel.core.overlay.GROUP_VARIANTS
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.PlaylistChannel
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.VARIANT_ALONE
import io.github.zimbrel.qorvel.core.overlay.membersOf
import io.github.zimbrel.qorvel.core.overlay.playlistsOf
import io.github.zimbrel.qorvel.core.overlay.toField
import io.github.zimbrel.qorvel.core.settings.layoutFieldHere
import kotlin.concurrent.Volatile

/**
 * Reads the lists that a profile made ([io.github.zimbrel.qorvel.core.overlay.ProfilePlaylists]) along with its list in place, which tells what shows
 * of their channels. [isAdult] tells it by a name, of a channel of which nothing else is left. To be called in the transaction that reads the list.
 */
internal class PlaylistReading(private val database: QorvelDatabase, private val isListPerSource: Boolean, private val isAdult: (String?) -> Boolean) {
    private val names by lazy { VariantNames(ClassifyDictionaries.bundled) }

    /** What was read of a source, by the names asked for, while it delivered the same ([Effective_list.delivered]). */
    private class Named(val delivered: String, val byName: Map<String, List<SelectByVariantNames>>)

    /** By source. Never changed but for another one: a list may be read while another is. */
    @Volatile
    private var named: Map<String, Named> = emptyMap()

    /** All that tells whether the list of a source would read the same now: its rows, what they were made for, and the names it is read with. */
    private data class ElsewhereState(val list: ListKey, val listId: Long, val madeFor: String?, val request: String, val shown: ListNames, val showsAdults: Boolean)

    /** The names of those of [asked] that show in the list of a source. */
    private class Elsewhere(val state: ElsewhereState, val asked: Set<Channel>, val names: Map<Channel, String>)

    /** By source, as [named]. */
    @Volatile
    private var elsewhere: Map<String, Elsewhere> = emptyMap()

    /**
     * Those of profile [profileId], its list of [sourceId] showing [channels], by the names [shown], its adult ones with [showsAdults] alone. What shows of the channels of the other
     * sources is told by their own lists.
     */
    fun read(profileId: String, sourceId: String, channels: Map<Channel, EffectiveChannel>, shown: ListNames, showsAdults: Boolean): List<EffectivePlaylist> {
        val lists = database.playlistsOf(profileId)
        if (lists.isEmpty()) return emptyList()
        val members = lists.mapValues { (id, content) -> database.membersOf(SharedRecord.Playlist(profileId, id), content) }
        val all = members.values.flatten().toSet()
        // Read whatever shows: what a number is does not depend on it.
        val ofLines = linesOf(profileId, all)
        fun lineOf(channel: Channel) = ofLines[channel] ?: channel
        val others = if (sourceId == ALL_SOURCES) emptyMap() else namesElsewhere(profileId, all.map(::lineOf).filter { it.sourceId != sourceId }, shown, showsAdults)
        val missing = missingNames(profileId, all.filter { lineOf(it).let { line -> line !in channels && line !in others } }, shown, showsAdults)
        return lists.map { (id, content) ->
            val lines = members.getValue(id).groupBy(::lineOf).entries.mapIndexedNotNull { rank, (line, its) ->
                val number = content.firstNumber + rank
                val name = channels[line]?.name ?: others[line]
                when {
                    name != null -> PlaylistChannel(line, number, name, its)
                    line in missing -> PlaylistChannel(line, number, missing[line], its, isMissing = true)
                    else -> null
                }
            }
            EffectivePlaylist(id, content.name, lines, content.firstNumber)
        }
    }

    /** The sources of the channels that the lists of profile [profileId] have. */
    fun sourcesOf(profileId: String): Set<String> =
        database.playlistsOf(profileId).flatMapTo(HashSet()) { (id, content) -> database.membersOf(SharedRecord.Playlist(profileId, id), content).map { it.sourceId } }

    /**
     * The name each of [lines], of other sources than the one whose list is read, shows by in the list of its own; one that does not show is not in it. That list is read whole, as its
     * names are told from one another, then only once it is another one.
     */
    private fun namesElsewhere(profileId: String, lines: List<Channel>, shown: ListNames, showsAdults: Boolean): Map<Channel, String> = buildMap {
        lines.groupBy { it.sourceId }.forEach { (sourceId, asked) ->
            // A name given in another source has nothing read again.
            val names = shown.ofChannelsOf(sourceId)
            val header = database.effectiveListQueries.selectList(profileId, sourceId).executeAsOneOrNull() ?: return@forEach
            val state = ElsewhereState(ListKey(profileId, sourceId), header.list_id ?: return@forEach, header.made_for, header.request, names, showsAdults)
            val known = elsewhere[sourceId]?.takeIf { it.state == state && it.asked.containsAll(asked) } ?: run {
                val channels = ListReading(database, profileId, sourceId, names, showsAdults).apply { readAll() }.channels
                Elsewhere(state, asked.toSet(), asked.mapNotNull { line -> channels[line]?.let { line to it.name } }.toMap()).also { elsewhere = elsewhere + (sourceId to it) }
            }
            putAll(known.names)
        }
    }

    /** The channels of the list [id] that [line] stands for, in their order; none when it has none of them. */
    fun membersOf(profileId: String, id: String, line: Channel): List<Channel> {
        val content = database.playlistsOf(profileId)[id] ?: return emptyList()
        val members = database.membersOf(SharedRecord.Playlist(profileId, id), content)
        val lines = linesOf(profileId, members.toSet() + line)
        return members.filter { (lines[it] ?: it) == (lines[line] ?: line) }
    }

    /** Those of [lines] that the playlist has already, by any of their qualities, as in [membersOf]: read together. */
    fun linesIn(profileId: String, id: String, lines: Collection<Channel>): Set<Channel> {
        val content = database.playlistsOf(profileId)[id] ?: return emptySet()
        val members = database.membersOf(SharedRecord.Playlist(profileId, id), content)
        val leaders = linesOf(profileId, members.toSet() + lines)
        val there = members.mapTo(HashSet()) { leaders[it] ?: it }
        return lines.filterTo(HashSet()) { (leaders[it] ?: it) in there }
    }

    /** The channel that leads the line each of [channels] is a quality of; those alone are not in it. */
    private fun linesOf(profileId: String, channels: Set<Channel>): Map<Channel, Channel> {
        val leaders = leadersOf(profileId, channels)
        val others = channels - leaders.keys
        if (others.isEmpty()) return leaders
        val gone = others - others.readAtOnce { sourceId, keys -> database.channelQueries.selectVariantFacts(sourceId, keys).executeAsList().associateBy { it.key } }.keys
        val left = if (gone.isEmpty()) emptyMap() else qualitiesLeft(profileId, gone)
        return leaders + leadersOf(profileId, left.values.toSet()).let { leading -> left.mapValues { (_, other) -> leading[other] ?: other } }
    }

    private fun leadersOf(profileId: String, channels: Set<Channel>): Map<Channel, Channel> = channels.readAtOnce { sourceId, keys ->
        database.effectiveListQueries.selectLeaders(profileId, sourceId, keys).executeAsList().associate { it.member_key to Channel(sourceId, it.channel_key) }
    }

    /**
     * For each of [gone], which their providers no longer deliver, the best of those delivered that would make one line with it: a provider that
     * takes away the quality that led a line, or gives it another key, leaves the channel there. By the name it last had; its country is no longer
     * known once it is erased, and then no two may have that name.
     */
    private fun qualitiesLeft(profileId: String, gone: Set<Channel>): Map<Channel, Channel> {
        if (!database.groupsVariants(profileId)) return emptyMap()
        val facts = gone.readAtOnce { sourceId, keys -> database.channelQueries.selectGoneFacts(sourceId, keys).executeAsList().associateBy { it.key } }
        val apart = database.aloneAmong(gone)
        val keys = (gone - apart).mapNotNull { channel ->
            val name = facts[channel]?.name ?: deliveredNameOf(channel) ?: return@mapNotNull null
            names.of(name, facts[channel]?.country).key?.let { channel to it }
        }.toMap()
        val delivered = keys.entries.groupBy({ it.key.sourceId }, { names.nameOf(it.value) }).mapValues { (sourceId, wanted) -> deliveredAs(wanted.toSet(), sourceId, profileId) }.let { found ->
            val alone = database.aloneAmong(found.flatMap { (sourceId, rows) -> rows.map { Channel(sourceId, it.key) } })
            found.mapValues { (sourceId, rows) -> rows.filter { Channel(sourceId, it.key) !in alone }.groupBy { names.nameOf(checkNotNull(it.variant_key)) } }
        }
        return keys.mapNotNull { (channel, key) ->
            val known = facts[channel]
            val same = delivered.getValue(channel.sourceId)[names.nameOf(key)].orEmpty().filter { known == null || it.variant_key == key }
            if (same.distinctBy { it.variant_key }.size != 1) return@mapNotNull null
            // It has none of their keys: it is gone.
            val line = variantLines(listOf(channel.key to known?.tvg_id) + same.map { it.key to it.tvg_id }, { key }, { it.second }).firstOrNull { it.first().first == channel.key } ?: return@mapNotNull null
            val best = same.filter { row -> line.any { it.first == row.key } }.minWith(compareBy({ it.variant_rank }, { it.sort_order }))
            channel to Channel(channel.sourceId, best.key)
        }.toMap()
    }

    /** The channels that [sourceId] delivers under [wanted], names of lines. All of its channels are gone through for a name, once as long as it delivers the same. */
    private fun deliveredAs(wanted: Set<String>, sourceId: String, profileId: String): List<SelectByVariantNames> {
        val headers = database.effectiveListQueries.selectLists(profileId).executeAsList()
        val now = headers.firstOrNull { it.source_id == sourceId || it.source_id == ALL_SOURCES }?.delivered.orEmpty()
        val before = named[sourceId]?.takeIf { it.delivered == now && now.isNotEmpty() }?.byName.orEmpty()
        val others = wanted - before.keys
        if (others.isEmpty()) return wanted.flatMap(before::getValue)
        val read = others.chunked(ChannelStore.KEYS_AT_ONCE).flatMap { database.channelQueries.selectByVariantNames(sourceId, it).executeAsList() }
            .groupBy { names.nameOf(checkNotNull(it.variant_key)) }
        val all = before + others.associateWith { read[it].orEmpty() }
        named = named + (sourceId to Named(now, all))
        return wanted.flatMap(all::getValue)
    }

    /**
     * The name of each of [channels] that is no longer delivered, those the profile hid, those of a source that is closed to it and those it may not see left out;
     * null for one that may not be named.
     */
    private fun missingNames(profileId: String, channels: List<Channel>, shown: ListNames, showsAdults: Boolean): Map<Channel, String?> {
        if (channels.isEmpty()) return emptyMap()
        val delivered = channels.readAtOnce { sourceId, keys -> database.channelQueries.selectVariantFacts(sourceId, keys).executeAsList().associateBy { it.key } }
        val hidden = database.overlaySetQueries.selectElements(OverlayRecord.Hidden(profileId).encode()).executeAsList().toSet()
        val closed = database.closedSources(profileId, isListPerSource)
        val gone = channels.filter { it !in delivered && it.encode() !in hidden && it.sourceId !in closed }
        val lastKnown = gone.readAtOnce { sourceId, keys -> database.channelQueries.selectLastKnownAmong(sourceId, keys).executeAsList().associateBy { it.key } }
        return buildMap {
            gone.forEach { channel ->
                val last = lastKnown[channel]
                val told = if (last == null) deliveredNameOf(channel) else null
                if (!showsAdults && (last?.is_adult ?: isAdult(told))) return@forEach
                // Nothing is left of its group, which may have told that it was an adult one.
                put(channel, if (last == null && !showsAdults) null else shown.names[channel] ?: last?.let { shown.nameOf(it.name, it.shown_name) } ?: told)
            }
        }
    }

    /** The name it had when a gesture was made of it. */
    private fun deliveredNameOf(channel: Channel): String? = ChannelCorrections.of(
        database.overlayFieldQueries.selectByRecord(OverlayRecord.ChannelMeta(channel).encode()).executeAsList().associate { it.field_ to it.toField() },
    ).deliveredName
}

/** Whether the qualities of a channel are one line in the lists of profile [profileId]. */
internal fun QorvelDatabase.groupsVariants(profileId: String): Boolean =
    layoutFieldHere(profileId, GROUP_VARIANTS)?.value != OverlayValue.Integer(0)

/** Those of [channels] that the user put on a line of their own. */
internal fun QorvelDatabase.aloneAmong(channels: Collection<Channel>): Set<Channel> {
    val records = channels.associateBy { OverlayRecord.ChannelMeta(it).encode() }
    return records.keys.chunked(ChannelStore.KEYS_AT_ONCE).flatMap { overlayFieldQueries.selectFieldAmong(it, VARIANT_ALONE).executeAsList() }
        .filter { it.toField().value == OverlayValue.Integer(1) }.mapTo(HashSet()) { records.getValue(it.record_id) }
}

/** What [read] gives of each by its key, a few hundred of one source at a time. */
internal inline fun <T : Any> Collection<Channel>.readAtOnce(read: (String, List<String>) -> Map<String, T>): Map<Channel, T> = buildMap {
    this@readAtOnce.groupBy({ it.sourceId }, { it.key }).forEach { (sourceId, keys) ->
        keys.distinct().chunked(ChannelStore.KEYS_AT_ONCE).forEach { some -> read(sourceId, some).forEach { (key, its) -> put(Channel(sourceId, key), its) } }
    }
}
