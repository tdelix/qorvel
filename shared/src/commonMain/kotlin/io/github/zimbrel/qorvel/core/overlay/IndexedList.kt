package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.model.ListGrouping

/** What a source delivers as its published index tells it, for whoever does not ask the provider. Its secrets are not in it. */
class IndexedSource(val id: String, val createdAt: Long, val groups: List<IndexedGroup>, val channels: List<IndexedChannel>)

class IndexedGroup(val key: String, val name: String, val order: Long, val isAdult: Boolean)

/**
 * @property shownName the name the lists show, null when it is [name], the one delivered.
 * @property number that of the provider, null without one.
 * @property quality the mark of its quality, null without one.
 */
class IndexedChannel(
    val delivered: DeliveredChannel,
    val name: String,
    val shownName: String?,
    val number: Long?,
    val isAdult: Boolean,
    val quality: String?,
)

/** A line of the list as a profile sees it; the fields read as those of [EffectiveChannel], [quality] being null for a channel alone. */
class ListedChannel(
    val channel: Channel,
    val name: String,
    val number: Int,
    val place: CountryTheme,
    val isProviderNumber: Boolean,
    val qualities: List<Channel>,
    val quality: String?,
    val mark: String?,
    val logoUrl: String?,
)

/** [grouping] is null for the favourites and the groups of the user; [name] is null for what each screen names itself. */
class ListedGroup(val grouping: ListGrouping?, val container: OrderContainer, val name: String?, val channels: List<ListedChannel>)

/** The [groups] of every grouping, one grouping after the other, and the lists the profile made. */
class IndexedList(val groups: List<ListedGroup>, val playlists: List<EffectivePlaylist>)

/**
 * The list profile [profileId] has of [sources], as the app of a TV shows it. The adult channels are left out, as they are there until the PIN
 * is given: those the provider delivers as such, those of an adult group, and a line one of whose qualities is one.
 *
 * What a playlist holds that no source delivers is told missing, without a name: nothing here tells whether it was an adult one. A quality gone
 * from its line is so too, when the app would find by its name the one that is left.
 *
 * A child's profile is shown nothing of a source that a parent did not allow: its channels leave their number behind in a playlist, as the hidden ones do.
 *
 * With [sourceId], the list of that source alone, as the profile arranges it: [sources] are all of them still.
 */
fun OverlayState.listOf(profileId: String, sources: List<IndexedSource>, sourceId: String? = null): IndexedList = IndexedListReading(this, profileId, sources, sourceId).read()

/**
 * A channel that shows nowhere, though the profile did not hide it: [by] is what hides it, of its group, its country, its theme and that theme in that country. It shows once
 * none of these is hidden.
 */
class CoveredChannel(val channel: Channel, val name: String, val by: List<ListItem>) {
    // It is what the user watches.
    override fun toString() = "CoveredChannel(by=${by.size})"
}

/** Those of profile [profileId], in the order of the groups of the providers, by the lines they would make. The adult ones are left out, as they are of [listOf]. */
fun OverlayState.coveredOf(profileId: String, sources: List<IndexedSource>): List<CoveredChannel> = IndexedListReading(this, profileId, sources).covered()

/** In the order they were added, their identifiers parting equals. */
internal fun List<IndexedSource>.asAdded(): List<IndexedSource> = sortedWith(compareBy({ it.createdAt }, { it.id }))

/** What the lists are made of. */
internal fun IndexedSource.delivered() = DeliveredSource(id, createdAt, groups.associate { it.key to it.order }, channels.map { it.delivered }.sortedBy { it.order })

private class IndexedListReading(private val state: OverlayState, private val profileId: String, sources: List<IndexedSource>, sourceId: String? = null) {
    private val isClosed = state.closedTo(profileId)
    private val sources = sources.filter { (sourceId == null || it.id == sourceId) && !isClosed(it.id) }.asAdded()
    private val overlay = state.listOverlay(profileId, parts = sourceId?.let { state.partsOf(profileId, it) })
    private val simplifiesNames = state.layoutOf(profileId).simplifiesNames
    private val indexed = HashMap<Channel, IndexedChannel>()
    private val adultGroups = HashSet<ProviderGroup>()
    private val groupNames = HashMap<ProviderGroup, String>()

    private class Line(val arranged: ArrangedChannel, val indexed: IndexedChannel, val givenName: String?, val name: String)

    fun read(): IndexedList {
        val delivered = sources.map(::deliver)
        val arranged = ListArrangement(delivered, overlay).arrange(overlay)
        val lines = arranged.channels.filterNot { it.isAdult() }.map(::line)
        val shown = shown(lines)
        val groups = arranged.groups.map { group -> ListedGroup(group.grouping, group.container, nameOf(group.container), group.channels.mapNotNull { shown[it.channel] }) }
            .filter { it.channels.isNotEmpty() || it.container is PersonalGroup }
        return IndexedList(groups, playlists(arranged.channels, shown))
    }

    /** The list is arranged twice, but read and named once: it may be long. */
    fun covered(): List<CoveredChannel> {
        val hidden = overlay.hidden.filter { it !is Channel }.groupBy { it.asOther() }
        if (hidden.isEmpty()) return emptyList()
        val arrangement = ListArrangement(sources.map(::deliver), overlay)
        val shown = shownIn(arrangement.arrange(overlay))
        val every = arrangement.arrange(overlay.withEveryGroup())
        fun isCovered(line: ArrangedChannel) = !line.isAdult() && line.channel !in shown && line.qualities.none { it in shown }
        if (every.channels.none(::isCovered)) return emptyList()
        val named = shown(every.channels.filterNot { it.isAdult() }.map(::line))
        return every.groups.filter { it.grouping == ListGrouping.PROVIDER }.flatMap { group ->
            group.channels.filter(::isCovered).map { line ->
                val its = listOf(group.container as ListItem, line.place.country.item, line.place.theme.item, line.place.both.item)
                CoveredChannel(line.channel, named.getValue(line.channel).name, its.flatMap { hidden[it].orEmpty() })
            }
        }
    }

    /** Every channel that [arranged] shows somewhere, in a line of its own or not. */
    private fun shownIn(arranged: ArrangedList): Set<Channel> {
        val shown = HashSet<Channel>()
        arranged.groups.forEach { group -> group.channels.forEach { shown += it.qualities + it.channel } }
        val listed = arranged.channels.filter { line -> !line.isAdult() && (line.channel in overlay.inPlaylists || line.qualities.any { it in overlay.inPlaylists }) }
        playlists(arranged.channels, listed.map(::line).associate { it.arranged.channel to it.listed(it.name, mark = null) })
            .forEach { playlist -> playlist.channels.forEach { shown += it.members + it.channel } }
        return shown
    }

    private fun deliver(source: IndexedSource): DeliveredSource {
        source.groups.forEach {
            val group = ProviderGroup(source.id, it.key)
            groupNames[group] = it.name
            if (it.isAdult) adultGroups += group
        }
        source.channels.forEach { indexed[Channel(source.id, it.delivered.key)] = it }
        return source.delivered()
    }

    private fun ArrangedChannel.isAdult(): Boolean = isAdult(channel) || qualities.any(::isAdult)

    private fun isAdult(channel: Channel): Boolean = indexed.getValue(channel).let { it.isAdult || ProviderGroup(channel.sourceId, it.delivered.groupKey.orEmpty()) in adultGroups }

    private fun line(arranged: ArrangedChannel): Line {
        val its = indexed.getValue(arranged.channel)
        val given = overlay.channelCorrections[arranged.channel]?.name
        return Line(arranged, its, given, given ?: its.shownName?.takeIf { simplifiesNames } ?: its.name)
    }

    private fun shown(lines: List<Line>): Map<Channel, ListedChannel> {
        val shown = HashMap<Channel, ListedChannel>(lines.size * 2)
        lines.forEach { shown[it.arranged.channel] = it.listed(it.name, mark = null) }
        if (!simplifiesNames) return shown
        lines.filter { it.givenName == null }.groupBy { it.name.lowercase() }.values.forEach { same ->
            SameNames.part(
                same,
                groupOf = { line, grouping -> line.arranged.takeUnless { it.isOutOfGroups }?.containerIn(grouping) },
                nameOf = { it.name },
                deliveredNameOf = { it.indexed.name },
                quality = { it.indexed.quality },
            ) { line, name, mark -> shown[line.arranged.channel] = line.listed(name, mark) }
        }
        return shown
    }

    private fun Line.listed(name: String, mark: String?) = ListedChannel(
        arranged.channel, name, (indexed.number ?: (indexed.delivered.order + 1)).toInt(), arranged.place.both.container as CountryTheme,
        isProviderNumber = indexed.number != null, arranged.qualities, indexed.quality.takeIf { arranged.qualities.isNotEmpty() }, mark,
        overlay.channelCorrections[arranged.channel]?.logoUrl,
    )

    private fun nameOf(container: OrderContainer): String? = when (container) {
        is PersonalGroup -> overlay.personalGroups.firstOrNull { it.group == container }?.state?.name
        is ProviderGroup -> overlay.groupCorrections[container]?.name ?: groupNames[container]
        else -> null
    }

    /** [arranged] are the lines whether or not an adult one shows: what a number is does not depend on it. */
    private fun playlists(arranged: List<ArrangedChannel>, shown: Map<Channel, ListedChannel>): List<EffectivePlaylist> {
        val lists = state.playlistsOf(profileId)
        if (lists.isEmpty()) return emptyList()
        val leaders = HashMap<Channel, Channel>()
        arranged.forEach { line -> line.qualities.forEach { leaders[it] = line.channel } }
        return lists.map { (id, content) ->
            val channels = state.membersOf(profileId, id, content).groupBy { leaders[it] ?: it }.entries.mapIndexedNotNull { rank, (line, members) ->
                val number = content.firstNumber + rank
                val listed = shown[line]
                when {
                    listed != null -> PlaylistChannel(line, number, listed.name, members)
                    isClosed(line.sourceId) || line in indexed || line in overlay.hidden -> null
                    else -> PlaylistChannel(line, number, name = null, members, isMissing = true)
                }
            }
            EffectivePlaylist(id, content.name, channels, content.firstNumber)
        }
    }
}
