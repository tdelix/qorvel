package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.epg.VariantRank
import io.github.zimbrel.qorvel.core.epg.variantLines
import io.github.zimbrel.qorvel.core.model.ListGrouping

/** What a source delivers: its channels in its order, and the rank of each of its groups by key. */
internal class DeliveredSource(val id: String, val createdAt: Long, val groups: Map<String, Long>, val channels: List<DeliveredChannel>)

/**
 * [country] and [theme] as they were detected. Those of a source with the same [variantKey] are qualities of one channel, unless their
 * [tvgId]s differ; [variantRank] as [VariantRank.of].
 */
internal class DeliveredChannel(
    val key: String,
    val groupKey: String?,
    val order: Long,
    val country: String?,
    val theme: String?,
    val tvgId: String? = null,
    val variantKey: String? = null,
    val variantRank: Int = 0,
)

/** What the user made of the lists: the corrections of the household, the rest of one profile. */
internal class ListOverlay(
    val channelCorrections: Map<Channel, ChannelCorrections>,
    val groupCorrections: Map<ProviderGroup, GroupCorrections>,
    val hidden: Set<ListItem>,
    /** With the time of their addition, null when it cannot be read. */
    val favourites: Map<Channel, Hlc?>,
    val personalGroups: List<PersonalList>,
    val positions: Map<OrderContainer, Map<ListItem, OrderPosition>>,
    /** Whether the qualities of a channel show as one line. */
    val groupsVariants: Boolean = true,
    /** The channels the user took out of their line, each to have its own. */
    val alone: Set<Channel> = emptySet(),
    /** Whether the device plays at the light level, which plays heavy qualities last. */
    val isLight: Boolean = false,
)

/** A group the user made, with its channels as [ListOverlay.favourites]. */
internal class PersonalList(val group: PersonalGroup, val state: PersonalGroupState, val members: Map<Channel, Hlc?>)

/**
 * [grouping] is null for the favourites and the personal groups, [defaultPlace] for them and for a group that shows no channel. [id] stands for the group in
 * [ArrangedChannel.groups].
 */
internal class ArrangedGroup(val id: Int, val grouping: ListGrouping?, val container: OrderContainer, val defaultPlace: String?)

/**
 * A channel that shows: for each [ListGrouping], by ordinal, the group it is in and its rank there. One that only the groups of the
 * user show has the rank [NOWHERE] in all of them, its group being that of its country and its theme.
 */
internal class ArrangedChannel(val channel: Channel, val delivery: String) {
    val groups = IntArray(ListGrouping.entries.size)
    val ranks = IntArray(ListGrouping.entries.size) { NOWHERE }

    companion object {
        const val NOWHERE = -1
    }
}

/**
 * The groups in their order, those of every grouping together; [members] are the channels of those without a grouping, by [ArrangedGroup.id].
 * [variants] are the qualities of each channel that stands for several, in the order they are played, itself first.
 */
internal class ArrangedList(
    val groups: List<ArrangedGroup>,
    val channels: List<ArrangedChannel>,
    val members: Map<Int, List<ArrangedChannel>>,
    val variants: Map<Channel, List<Channel>> = emptyMap(),
)

/**
 * The list the profile of [overlay] has of [sources], which come in the order they were added. A hidden channel is left out of every
 * group; those of a hidden group, country or theme stay in the favourites and in the personal groups, where the user put them one by
 * one. A group without any channel left goes too, unless the user made it.
 *
 * The qualities of a channel in one source are one line, that of the first one played among those that show and that the user did not
 * take apart: it is in the groups of that one alone, and in those of the user that have any of them. A group of the provider they all
 * left goes as an empty one does; nothing is hidden.
 */
internal fun arrangeList(sources: List<DeliveredSource>, overlay: ListOverlay): ArrangedList = ListArrangement(overlay.withOthers()).arrange(sources)

/**
 * A channel of no theme is in the theme [DefaultPosition.OTHER], once a container of its own: what the user did there (hidden, moved)
 * is read on that theme, of the same country. Where both were, what the user did on the theme counts for the positions, and either
 * hides.
 */
private fun ListOverlay.withOthers(): ListOverlay {
    val isLegacy = hidden.any { it.isLegacy() } || positions.any { (container, given) -> container.isLegacy() || given.keys.any { it.isLegacy() } }
    if (!isLegacy) return this
    val moved = HashMap<OrderContainer, HashMap<ListItem, OrderPosition>>()
    // The legacy ones first: those of the theme replace them.
    positions.entries.sortedBy { (container, given) -> !container.isLegacy() && given.keys.none { it.isLegacy() } }.forEach { (container, given) ->
        val into = moved.getOrPut(container.asOther()) { HashMap() }
        given.entries.sortedBy { !it.key.isLegacy() }.forEach { (item, position) -> into[item.asOther()] = position }
    }
    return ListOverlay(
        channelCorrections, groupCorrections, hidden.mapTo(HashSet()) { it.asOther() }, favourites, personalGroups, moved, groupsVariants, alone, isLight,
    )
}

/** The theme or the theme of a country of no theme, as lists were made before [DefaultPosition.OTHER]. */
private fun Any.isLegacy(): Boolean = (this is Theme && code == null) || (this is CountryTheme && theme == null)

private fun <T : Any> T.asOther(): T {
    @Suppress("UNCHECKED_CAST")
    return when {
        this is Theme && code == null -> Theme(DefaultPosition.OTHER) as T
        this is CountryTheme && theme == null -> CountryTheme(country, DefaultPosition.OTHER) as T
        else -> this
    }
}

private class ListArrangement(private val overlay: ListOverlay) {
    /**
     * A group being filled; it is there even for hidden channels alone, so that its default [position] does not depend on them. Those of one [block]
     * stay together, the blocks in their order: the themes of a country, wherever they are put.
     */
    private class Filled(val grouping: ListGrouping, val container: OrderContainer, val item: ListItem, val isHidden: Boolean, val position: String, val block: String) {
        val channels = ArrayList<ArrangedChannel>()

        /** The one this becomes in the list, null until it does. */
        var id: Int? = null
    }

    /** The channels of one country and one theme. */
    private class Place(val country: Filled, val theme: Filled, val both: Filled) {
        val isHidden = country.isHidden || theme.isHidden || both.isHidden
    }

    private val shownGroups = overlay.personalGroups.filterNot { it.state.hidden }

    /** What the user put in a group that shows. */
    private val picked = HashSet(overlay.favourites.keys).also { picked -> shownGroups.forEach { picked += it.members.keys } }

    /** The picked channels that are hidden with a group, and where they are from. */
    private val outOfGroups = ArrayList<Pair<ArrangedChannel, Filled>>()

    private val filled = ArrayList<Filled>()
    private val countries = HashMap<String?, Filled>()
    private val themes = HashMap<String, Filled>()
    private val places = HashMap<String?, HashMap<String, Place>>()
    private val countryParts = HashMap<String?, String>()
    private val themeParts = HashMap<String, String>()
    private val preferred: Map<String?, Int> = overlay.positions[OrderContainer.PreferredCountries].orEmpty().entries
        .filter { it.key is Country }.sortedBy { it.value }.withIndex().associate { (rank, entry) -> (entry.key as Country).code to rank }

    private val groups = ArrayList<ArrangedGroup>()
    private val members = HashMap<Int, List<ArrangedChannel>>()

    /** The qualities of a line, its own channel first, by that channel. */
    private val variants = HashMap<Channel, List<Channel>>()

    /** The channel of the line each other quality is in. */
    private val lineOf = HashMap<Channel, Channel>()

    fun arrange(sources: List<DeliveredSource>): ArrangedList {
        val shown = sources.flatMap(::shownOf)
        addUserGroups(shown)
        ListGrouping.entries.forEach { grouping -> addGroups(filled.filter { it.grouping == grouping && it.channels.isNotEmpty() }) }
        outOfGroups.forEach { (channel, place) -> channel.groups.fill(place.id ?: addEmpty(place)) }
        return ArrangedList(groups, shown, members, variants)
    }

    /** A delivered channel, where it goes. */
    private data class Read(val channel: DeliveredChannel, val item: Channel, val delivery: String, val group: Filled, val place: Place, val isOutOfGroups: Boolean)

    private fun shownOf(source: DeliveredSource): List<ArrangedChannel> {
        val groups = HashMap<String, Filled>()
        val lineThemes = if (overlay.groupsVariants) lineThemes(source) else emptyMap()
        val read = source.channels.map { delivered ->
            val channel = lineThemes[delivered.key]?.let { delivered.withTheme(it) } ?: delivered
            val delivery = DefaultPosition.delivery(source.createdAt, channel.order)
            // Every channel without a group goes to one called by no name, which a provider may deliver too.
            val group = groups.getOrPut(channel.groupKey.orEmpty()) { providerGroup(source, channel) }
            val item = Channel(source.id, channel.key)
            val place = place(item, group.item as ProviderGroup, channel, delivery)
            Read(channel, item, delivery, group, place, isOutOfGroups = group.isHidden || place.isHidden)
        }
        if (overlay.groupsVariants) groupVariants(read)
        val shown = ArrayList<ArrangedChannel>(read.size)
        read.forEach { (channel, item, delivery, group, place, isOutOfGroups) ->
            if (item in overlay.hidden || (isOutOfGroups && item !in picked) || item in lineOf) return@forEach
            val arranged = ArrangedChannel(item, delivery)
            shown += arranged
            if (isOutOfGroups) {
                outOfGroups += arranged to place.both
                return@forEach
            }
            group.channels += arranged
            place.country.channels += arranged
            place.theme.channels += arranged
            place.both.channels += arranged
        }
        return shown
    }

    /**
     * The theme a channel of no theme takes from its line: that of the first quality played that has one. Its line is the one it would
     * make with every quality of the source, the first one played standing for them all, whatever shows.
     */
    private fun lineThemes(source: DeliveredSource): Map<String, String> {
        val candidates = source.channels.filter { it.variantKey != null && Channel(source.id, it.key) !in overlay.alone }
        if (candidates.none { it.theme == null }) return emptyMap()
        val themes = HashMap<String, String>()
        variantLines(candidates, { it.variantKey }, { it.tvgId }).forEach { line ->
            if (line.none { it.theme == null }) return@forEach
            val played = line.sortedWith(compareBy<DeliveredChannel> { VariantRank.playOrder(it.variantRank, overlay.isLight) }.thenBy { it.order })
            val theme = played.firstNotNullOfOrNull { it.theme } ?: return@forEach
            line.filter { it.theme == null }.forEach { themes[it.key] = theme }
        }
        return themes
    }

    private fun DeliveredChannel.withTheme(theme: String) =
        DeliveredChannel(key, groupKey, order, country, theme, tvgId, variantKey, variantRank)

    /**
     * Makes one line of the qualities of each channel among [read], of those that show in their groups and were not taken apart. Two
     * identifiers of a guide that differ tell two channels: those that have none then make a line of their own.
     */
    private fun groupVariants(read: List<Read>) {
        val lines = read.filter { it.channel.variantKey != null && it.item !in overlay.hidden && !it.isOutOfGroups && it.item !in overlay.alone }
        variantLines(lines, { it.channel.variantKey }, { it.channel.tvgId }).forEach(::line)
    }

    /** The order they are delivered in parts what the names rank the same. */
    private fun line(qualities: List<Read>) {
        val played = qualities.sortedWith(compareBy<Read> { VariantRank.playOrder(it.channel.variantRank, overlay.isLight) }.thenBy { it.channel.order })
        val first = played.first().item
        variants[first] = played.map { it.item }
        played.drop(1).forEach { lineOf[it.item] = first }
    }

    private fun providerGroup(source: DeliveredSource, first: DeliveredChannel): Filled {
        val key = first.groupKey.orEmpty()
        val position = DefaultPosition.providerGroup(source.createdAt, source.groups[key], first.order, isNone = key.isEmpty())
        val group = ProviderGroup(source.id, key)
        return fill(ListGrouping.PROVIDER, group, group, position)
    }

    /** The correction of the channel, then that of its group, then what was detected; an empty code corrects nothing. */
    private fun place(item: Channel, group: ProviderGroup, channel: DeliveredChannel, delivery: String): Place {
        val ofChannel = overlay.channelCorrections[item]
        val ofGroup = overlay.groupCorrections[group]
        val country = ofChannel?.country.orNone() ?: ofGroup?.country.orNone() ?: channel.country.orNone()
        val theme = ofChannel?.theme.orNone() ?: ofGroup?.theme.orNone() ?: channel.theme.orNone() ?: DefaultPosition.OTHER
        return places.getOrPut(country) { HashMap() }.getOrPut(theme) { newPlace(country, theme, delivery) }
    }

    private fun String?.orNone(): String? = this?.ifEmpty { null }

    private fun newPlace(country: String?, theme: String, delivery: String): Place {
        val countryPart = countryParts.getOrPut(country) { DefaultPosition.detected(country != null, delivery, preferred[country]) }
        val themePart = themeParts.getOrPut(theme) { DefaultPosition.theme(theme, delivery) }
        return Place(
            countries.getOrPut(country) { Country(country).let { fill(ListGrouping.COUNTRY, it, it, DefaultPosition.group(countryPart)) } },
            themes.getOrPut(theme) { Theme(theme).let { fill(ListGrouping.THEME, it, it, DefaultPosition.group(themePart)) } },
            CountryTheme(country, theme).let { fill(ListGrouping.COUNTRY_THEME, it, it, DefaultPosition.group(themePart), block = countryPart) },
        )
    }

    private fun fill(grouping: ListGrouping, container: OrderContainer, item: ListItem, position: String, block: String = "") =
        Filled(grouping, container, item, item in overlay.hidden, position, block).also(filled::add)

    private fun addUserGroups(shown: List<ArrangedChannel>) {
        val found = if (picked.isEmpty()) emptyMap() else HashMap<Channel, ArrangedChannel>().also { found ->
            val byChannel = shown.associateBy { it.channel }
            picked.forEach { channel -> byChannel[lineOf[channel] ?: channel]?.let { found[channel] = it } }
        }

        val favourites = members(OrderContainer.Favourites, overlay.favourites, found)
        if (favourites.isNotEmpty()) addUserGroup(OrderContainer.Favourites, favourites)
        // One whose position cannot be read comes last.
        shownGroups.sortedWith(compareBy(nullsLast<OrderPosition>()) { list: PersonalList -> list.state.position }.thenBy { it.group.id })
            .forEach { addUserGroup(it.group, members(it.group, it.members, found)) }
    }

    private fun addUserGroup(container: OrderContainer, channels: List<ArrangedChannel>) {
        members[groups.size] = channels
        groups += ArrangedGroup(groups.size, grouping = null, container, defaultPlace = null)
    }

    private fun members(container: OrderContainer, added: Map<Channel, Hlc?>, found: Map<Channel, ArrangedChannel>): List<ArrangedChannel> {
        // A line whose qualities were added one after the other is where the first one was.
        val default = added.mapNotNull { (channel, at) -> found[channel]?.let { DefaultPosition.added(at, it.delivery) to it } }
            .sortedBy { it.first }.distinctBy { it.second }
        return default.ordered(container, { it.second.channel }, { it.first }).map { it.second }
    }

    private fun addGroups(filled: List<Filled>) {
        filled.sortedBy { it.position }.ordered(OrderContainer.Groups, { it.item }, { it.position }).sortedBy { it.block }.forEach { group ->
            val id = groups.size
            group.id = id
            val ordinal = group.grouping.ordinal
            group.channels.ordered(group.container, { it.channel }, { DefaultPosition.channel(it.delivery) }).forEachIndexed { rank, channel ->
                channel.groups[ordinal] = id
                channel.ranks[ordinal] = rank
            }
            groups += ArrangedGroup(id, group.grouping, group.container, group.position)
        }
    }

    /** [group] in the list for what it tells of its channels alone: it does not show, hence has no place. */
    private fun addEmpty(group: Filled): Int = groups.size.also { id ->
        group.id = id
        groups += ArrangedGroup(id, group.grouping, group.container, defaultPlace = null)
    }

    /** These, which come in their default order, as the user put them in [container]. */
    private inline fun <T> List<T>.ordered(container: OrderContainer, item: (T) -> ListItem, default: (T) -> String): List<T> {
        val given = overlay.positions[container].orEmpty()
        // No position is made unless the user moved something here, which spares a text per channel.
        if (given.isEmpty()) return this
        // Stable: two of them at one position, as two devices may put them, stay in the default order.
        return map { it to (given.of(item(it)) ?: OrderPosition(default(it), "")) }.sortedBy { it.second }.map { it.first }
    }

    /** That of a line is the one given to its channel, else to the first of its other qualities that has one. */
    private fun Map<ListItem, OrderPosition>.of(item: ListItem): OrderPosition? {
        get(item)?.let { return it }
        return (item as? Channel)?.let(variants::get)?.firstNotNullOfOrNull { get(it) }
    }
}
