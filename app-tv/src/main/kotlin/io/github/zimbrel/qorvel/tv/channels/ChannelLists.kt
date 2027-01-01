package io.github.zimbrel.qorvel.tv.channels

import androidx.compose.runtime.Immutable
import io.github.zimbrel.qorvel.core.db.ChannelsOfSources
import io.github.zimbrel.qorvel.core.db.HiddenItem
import io.github.zimbrel.qorvel.core.db.SourceLists
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.model.grouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.EffectiveGroup
import io.github.zimbrel.qorvel.core.overlay.EffectiveList
import io.github.zimbrel.qorvel.core.overlay.EffectivePlaylist
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.RecentChannels
import io.github.zimbrel.qorvel.core.search.ChannelSearch
import kotlin.time.ComparableTimeMark
import kotlin.time.TimeSource

/**
 * The channels of a profile as the screens read them, in every ranking: ready to show, so that a key or a frame has nothing left to
 * sort. To be made off the main thread.
 *
 * @property channels what each channel that shows says of itself.
 * @property delivered the groups as their providers deliver them.
 * @property isCurrent false when the list is about to be made again: it may miss channels.
 * @property showsNumbers whether the profile wants the numbers of the channels shown.
 * @property readAt what was written before that moment is in it, as long as [isCurrent].
 */
@Immutable
class ChannelLists(
    val channels: Map<Channel, EffectiveChannel>,
    private val rankings: Map<ChannelRanking, RankedList>,
    val isCurrent: Boolean,
    val showsNumbers: Boolean,
    val readAt: ComparableTimeMark = TimeSource.Monotonic.markNow(),
    internal val delivered: List<EffectiveGroup> = emptyList(),
    /** The lists these were made from by adding a group: their search is the same. */
    private val made: ChannelLists? = null,
    /** The lists the profile made, each with its own numbers; they are in no ranking. */
    val playlists: List<EffectivePlaylist> = emptyList(),
    /** The source they are of, null when they are of all of them. */
    val sourceId: String? = null,
    /** Those of the other sources that the profile may be shown, by source: nothing of them shows, they are for what is looked for elsewhere. */
    val others: Map<String, ChannelLists> = emptyMap(),
    /** The sources whose list is still to come, or about to be made again: what is not found in them may be there later. None where there is one list of them all. */
    private val awaited: Set<String> = emptySet(),
) {
    /** What each channel that the profile may be shown says of itself, whatever its source: for what plays, and what is looked for wherever it is. */
    val everywhere: Map<Channel, EffectiveChannel> = made?.everywhere?.takeIf { made.others === others } ?: if (sourceId == null || others.isEmpty()) channels else ChannelsOfSources.of(mapOf(sourceId to channels) + others.mapValues { it.value.channels })

    /** The line [channel] is a quality of, whatever its source, as [lineOf]. */
    fun lineAnywhere(channel: Channel): Channel? = lineOf(channel) ?: others[channel.sourceId]?.lineOf(channel)

    /** Whether [channel] shows nowhere, but may once all the lists are there. */
    fun awaits(channel: Channel): Boolean = isAwaited(channel) && lineAnywhere(channel) == null

    /** Whether the list that has [channel], or would, is still to come or about to be made again: it may have been hidden since. */
    fun isAwaited(channel: Channel): Boolean = channel.sourceId in awaited

    /** Whether the profile may be shown what is of [source], whose list is there or still to come. */
    fun mayShow(source: String): Boolean = sourceId == null || source == sourceId || source in others || source in awaited

    /** These, then those of the other sources. */
    val ofEverySource: List<ChannelLists> get() = listOf(this) + others.values

    /** What the zap goes round in [ranking]: its groups, then the playlists. */
    fun zapped(ranking: ChannelRanking): List<ChannelGroup<Channel>> = if (played.isEmpty()) of(ranking).groups else of(ranking).groups + played

    /**
     * The groups of [ranking] as the list of the channels shows them, the playlists first. Where they are among the groups is said here alone: every other
     * screen reads [of], which has none.
     */
    fun shown(ranking: ChannelRanking): RankedList = if (playlists.isEmpty()) of(ranking) else withPlaylists.getValue(ranking)

    private val withPlaylists: Map<ChannelRanking, RankedList> by lazy {
        val first = playlists.map { EffectiveGroup(OrderContainer.OfPlaylist(it.id), it.name, it.channels.map { line -> line.channel }) }
        rankings.mapValues { (_, ranked) -> ranked.after(first, playlistGroups) }
    }

    private val played = playlists.map { ChannelGroup(it.key, IndexedItems(it.playable), playlist = true) }

    /** The playlists as groups, whole, for the menus: with what cannot be played now. */
    val playlistGroups: List<ChannelGroup<Channel>> = playlists.map { list ->
        ChannelGroup(list.key, IndexedItems(list.channels.map { it.channel }), playlist = true, missing = list.channels.filter { it.isMissing }.mapTo(HashSet()) { it.channel })
    }

    /** The playlist with that [key], null for a group that is none, or for one that is gone. */
    fun playlistOf(key: String): EffectivePlaylist? = playlists.firstOrNull { it.key == key }

    /** The playlist that alone shows [channel], the first one there is, null for one that a group shows too: a channel that is found is watched there. */
    fun onlyPlaylistOf(channel: Channel): EffectivePlaylist? {
        val at = played.indexOfFirst { channel in it.channels }
        return if (at < 0 || of(ChannelRanking.COUNTRY).groups.homeOf(channel) != null) null else playlists[at]
    }

    fun of(ranking: ChannelRanking): RankedList = rankings.getValue(ranking)

    /** The line that [channel] is a quality of, by the one that leads it; null when none is shown. */
    fun lineOf(channel: Channel): Channel? = channel.takeIf { it in channels } ?: leads[channel]

    private val leads: Map<Channel, Channel> by lazy { buildMap { channels.forEach { (lead, its) -> its.variants.forEach { put(it.channel, lead) } } } }

    /** Finds them by their names. Made the first time it is asked for, which is to be off the main thread. */
    val search: ChannelSearch by lazy { made?.search ?: ChannelSearch(EffectiveList(of(ChannelRanking.COUNTRY).effective, channels, isCurrent, readAt, showsNumbers, playlists)) }

    /**
     * The channels that go with [hidden], what the profile hides, when these lists were made before: those of a group, of a country or of a
     * theme but where the user put them one by one, and the lines whose qualities are all hidden. None once the lists are made again.
     */
    fun goneWith(hidden: List<HiddenItem>): Set<Channel> {
        if (hidden.isEmpty()) return emptySet()
        val items = hidden.associateBy { it.item }
        val gone = HashSet<Channel>()
        (delivered + rankings.values.flatMap { it.effective }).forEach { if ((it.container as? ListItem) in items) gone += it.channels }
        if (gone.isNotEmpty()) {
            of(ChannelRanking.COUNTRY).effective.forEach { if (it.container == OrderContainer.Favourites || it.container is PersonalGroup) gone -= it.channels.toSet() }
            playlists.forEach { gone -= it.playable.toSet() }
        }
        // One of the qualities of a line, when they are hidden together, is there for them all.
        channels.forEach { (channel, its) ->
            val count = if (its.variants.isEmpty()) items[channel]?.qualities ?: 0 else its.variants.sumOf { items[it.channel]?.qualities ?: 0 }
            if (count > 0 && count >= its.variants.size) gone += channel
        }
        return gone
    }

    /**
     * These lists with the channels of [latest], the last watched first, that they show as a group of their own right after the favourites;
     * themselves when they show none. The other groups are not copied. Read as they were: what was written since is no more in them.
     */
    fun withRecent(latest: List<Channel>): ChannelLists {
        val recent = RecentChannels.group(latest, channels) ?: return this
        val group = ChannelGroup(recent.key, IndexedItems(recent.channels), recent = true)
        return ChannelLists(channels, rankings.mapValues { (_, ranked) -> ranked.with(recent, group) }, isCurrent, showsNumbers, readAt, delivered, made = this, playlists, sourceId, others, awaited)
    }

    /** These lists, which are of [sourceId], with [others] and what is [awaited]. Nothing of them is made again. */
    internal fun among(sourceId: String, others: Map<String, ChannelLists>, awaited: Set<String> = emptySet()) =
        ChannelLists(channels, rankings, isCurrent, showsNumbers, readAt, delivered, made = this, playlists, sourceId, others, awaited)

    companion object {
        fun of(lists: Map<ListGrouping, EffectiveList>): ChannelLists {
            val delivered = lists.getValue(ListGrouping.PROVIDER)
            return ChannelLists(
                delivered.channels,
                rankings = ChannelRanking.entries.associateWith { RankedList(lists.getValue(it.grouping).groups) },
                delivered.isCurrent,
                delivered.showsNumbers,
                delivered.readAt,
                delivered.groups.filter { it.container is ProviderGroup },
                playlists = delivered.playlists,
            )
        }
    }
}

/** Makes the lists of each source for the screens, each one once for what was read of it: another one may be shown with nothing to sort again. */
class ListsBySource {
    private var made: Map<String, Pair<Map<ListGrouping, EffectiveList>, ChannelLists>> = emptyMap()

    /** Those of the source to show, with those of the others; null without one, or as long as its list is not there. */
    fun of(read: SourceLists): ChannelLists? {
        made = buildMap {
            read.lists.forEach { (source, list) -> if (list != null) put(source, made[source]?.takeIf { it.first === list } ?: (list to ChannelLists.of(list))) }
        }
        val shown = read.shown.sourceId ?: return null
        return made[shown]?.second?.among(shown, made.filterKeys { it != shown }.mapValues { it.value.second }, read.awaited)
    }
}

/** The groups of one ranking, as the reducer and the columns of the list take them. */
@Immutable
class RankedList private constructor(internal val effective: List<EffectiveGroup>, val groups: List<ChannelGroup<Channel>>) {
    constructor(effective: List<EffectiveGroup>) : this(
        effective,
        effective.map {
            ChannelGroup(
                it.key, IndexedItems(it.channels), favourites = it.container is OrderContainer.Favourites, personal = it.container is PersonalGroup,
                country = (it.container as? CountryTheme)?.let { place -> Country(place.country) }, recent = it.container == OrderContainer.Recent,
            )
        },
    )

    /** The same list with its groups and their channels in the order of [groups], which are its own. */
    internal fun inOrderOf(groups: List<ChannelGroup<Channel>>): RankedList {
        val byKey = effective.associateBy { it.key }
        return RankedList(groups.map { group -> byKey.getValue(group.key).copy(channels = group.channels) }, groups)
    }

    /** The same list with [recent], whose line is [group], right after the favourites. */
    internal fun with(recent: EffectiveGroup, group: ChannelGroup<Channel>): RankedList {
        val at = if (groups.firstOrNull()?.favourites == true) 1 else 0
        return RankedList(effective.inserted(at, recent), groups.inserted(at, group))
    }

    /** The same list after [first], whose lines are [lines]. */
    internal fun after(first: List<EffectiveGroup>, lines: List<ChannelGroup<Channel>>): RankedList = RankedList(first + effective, lines + groups)

    /** The column of the channels of the group at [group], which shows alone. */
    fun lines(group: Int): ChannelLines = ChannelLines(this, group)

    /** What the group at [index] stands for. */
    fun container(index: Int): OrderContainer = effective[index].container

    /** The name the provider or the user gave the group at [index], null for what the app names itself. */
    fun name(index: Int): String? = effective[index].name

    /** The same for the group with that [key]. */
    fun nameOf(key: String): String? = effective.firstOrNull { it.key == key }?.name

    /** The first channel of [sourceId] in the order shown, with the key of its group; that of the list when it has none. Never among those watched last. */
    fun firstOf(sourceId: String): Pair<String, Channel>? {
        groups.forEach { group -> if (!group.recent) group.channels.firstOrNull { it.sourceId == sourceId }?.let { return group.key to it } }
        return groups.firstOrNull { !it.recent && it.channels.isNotEmpty() }?.let { it.key to it.channels.first() }
    }

    /** The groups with the countries folded, as the remote goes from one to the other. */
    val lines: List<GroupLine> by lazy { groups.groupLines() }

    /** The column of the groups with every country folded, its themes and channels counted once for the list. */
    private val folded: List<GroupEntry> by lazy {
        lines.map { line ->
            when (line) {
                is GroupLine.Alone -> GroupEntry.Group(line.group, isUnderCountry = false)
                GroupLine.NewPlaylist -> GroupEntry.NewPlaylist
                is GroupLine.OfCountry -> GroupEntry.Country(line.country.code, line.themes, line.themes.sumOf { groups[it].channels.size }, isOpen = false)
            }
        }
    }

    /** [entries] with the line that makes a playlist, where there is a group. */
    fun entriesToMakeOne(open: Country?): List<GroupEntry> = entries(open).let { if (it.isEmpty()) it else it.inserted(groups.newPlaylistAt(), GroupEntry.NewPlaylist) }

    /** The column of the groups, [open] showing its themes under it, the other countries folded: those of every country would not fit. */
    fun entries(open: Country?): List<GroupEntry> {
        val at = open?.let { country -> lines.indexOfFirst { it is GroupLine.OfCountry && it.country == country } }?.takeIf { it >= 0 } ?: return folded
        val country = folded[at] as GroupEntry.Country
        return folded.subList(0, at) + country.copy(isOpen = true) + country.themes.map { GroupEntry.Group(it, isUnderCountry = true) } +
            folded.subList(at + 1, folded.size)
    }
}

/** A line of the column of the groups. */
@Immutable
sealed interface GroupEntry {
    /** What makes a playlist. */
    data object NewPlaylist : GroupEntry

    /** The group at [index] of the ranking. */
    data class Group(val index: Int, val isUnderCountry: Boolean) : GroupEntry

    /** A country, its [themes] the groups at those indexes, with [channels] in all of them; once [isOpen], above its themes, which the remote goes through. */
    data class Country(val code: String?, val themes: List<Int>, val channels: Int, val isOpen: Boolean) : GroupEntry
}

private fun <T> List<T>.inserted(at: Int, item: T): List<T> = ArrayList<T>(size + 1).also {
    it.addAll(subList(0, at))
    it.add(item)
    it.addAll(subList(at, size))
}
