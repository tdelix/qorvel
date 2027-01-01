package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.epg.VariantRank
import io.github.zimbrel.qorvel.core.epg.variantLines
import io.github.zimbrel.qorvel.core.model.ListGrouping

/** What a source delivers: its channels in its order, and the rank of each of its groups by key. */
class DeliveredSource(val id: String, val createdAt: Long, val groups: Map<String, Long>, val channels: List<DeliveredChannel>)

/**
 * [country] and [theme] as they were detected. Those of a source with the same [variantKey] are qualities of one channel, unless their
 * [tvgId]s differ; [variantRank] as [VariantRank.of].
 */
class DeliveredChannel(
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
class ListOverlay(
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
    /** The channels of the lists the user made: they show even when their groups are hidden, as the favourites do. */
    val inPlaylists: Set<Channel> = emptySet(),
)

/** A group the user made, with its channels as [ListOverlay.favourites]. */
class PersonalList(val group: PersonalGroup, val state: PersonalGroupState, val members: Map<Channel, Hlc?>)

/**
 * A group the channels are put in, whether any of them shows or not, so that its default [position] does not depend on what is hidden.
 * Those of one [block] stay together, the blocks in their order: the themes of a country, wherever they are put. It lasts as long as the
 * [ListArrangement] that made it.
 */
class ArrangedContainer(val grouping: ListGrouping, val container: OrderContainer, val item: ListItem, val position: String, val block: String) {
    val key: String = container.encode()

    /** Every channel delivered there, in the default order. */
    val delivered = ArrayList<ArrangedChannel>()
    var isHidden = false

    /** Those that show in it, in the order the user has them. */
    var channels: List<ArrangedChannel> = emptyList()
}

/** The channels of one country and one theme. */
class ArrangedPlace(val country: ArrangedContainer, val theme: ArrangedContainer, val both: ArrangedContainer)

/** A delivered channel and what the list shows of it now; [rank] is its place among those of every source. It lasts as an [ArrangedContainer]. */
class ArrangedChannel(
    val channel: Channel,
    val delivered: DeliveredChannel,
    private val sourceCreatedAt: Long,
    val rank: Int,
    private val group: ArrangedContainer,
    val place: ArrangedPlace,
) {
    var isShown = false

    /** Whether the groups of the user alone show it, one of its own being hidden. */
    var isOutOfGroups = false

    /** The qualities the line of the channel stands for, in the order they are played, itself first; empty for one alone. */
    var qualities: List<Channel> = emptyList()

    /** Every quality of the channel its source delivers, itself included, whatever shows; null for one that has no other. */
    var family: List<ArrangedChannel>? = null

    val delivery: String get() = DefaultPosition.delivery(sourceCreatedAt, delivered.order)

    val isInHiddenGroup: Boolean get() = group.isHidden || place.country.isHidden || place.theme.isHidden || place.both.isHidden

    fun containerIn(grouping: ListGrouping): ArrangedContainer = when (grouping) {
        ListGrouping.PROVIDER -> group
        ListGrouping.COUNTRY -> place.country
        ListGrouping.THEME -> place.theme
        ListGrouping.COUNTRY_THEME -> place.both
    }
}

/**
 * [grouping] is null for the favourites and the personal groups, [defaultPlace] for them and for a group that shows no channel, there for
 * what it tells of those out of their groups. [isChanged]: its [channels] may be others, or in another order, than the last time.
 */
class ArrangedGroup(
    val grouping: ListGrouping?,
    val container: OrderContainer,
    val defaultPlace: String?,
    val channels: List<ArrangedChannel>,
    val isChanged: Boolean,
)

/**
 * The groups in their order, those of every grouping together, and the [channels] that show. [changed] are those that show, showed, or whose
 * qualities or groups are no longer as the last time: null when it was not arranged before, all of it being new.
 */
class ArrangedList(val groups: List<ArrangedGroup>, val channels: List<ArrangedChannel>, val changed: Collection<ArrangedChannel>?)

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
        inPlaylists,
    )
}

/** The same, the channels alone being hidden. */
internal fun ListOverlay.withEveryGroup() = ListOverlay(
    channelCorrections, groupCorrections, hidden.filterTo(HashSet()) { it is Channel }, favourites, personalGroups, positions, groupsVariants, alone, isLight, inPlaylists,
)

/** The theme or the theme of a country of no theme, as lists were made before [DefaultPosition.OTHER]. */
private fun Any.isLegacy(): Boolean = (this is Theme && code == null) || (this is CountryTheme && theme == null)

/** The same by its own name: nothing else tells a theme of no name, and that of a country, from [DefaultPosition.OTHER]. */
fun <T : Any> T.asOther(): T {
    @Suppress("UNCHECKED_CAST")
    return when {
        this is Theme && code == null -> Theme(DefaultPosition.OTHER) as T
        this is CountryTheme && theme == null -> CountryTheme(country, DefaultPosition.OTHER) as T
        else -> this
    }
}

/**
 * The list a profile has of [sources], which come in the order they were added, kept to be arranged again: [arrange] looks only at the
 * channels and the groups that what changed since touches, and gives what arranging all of it would. [holdsFor] tells when another one is to
 * be made, as the places of the channels are read once, with the corrections of [overlay].
 *
 * A hidden channel is left out of every group; those of a hidden group, country or theme stay in the favourites and in the personal
 * groups, where the user put them one by one, and there for the lists the user made. A group without any channel left goes too, unless the user made it.
 *
 * The qualities of a channel in one source are one line, that of the first one played among those that show and that the user did not
 * take apart: it is in the groups of that one alone, and in those of the user that have any of them. A group of the provider they all
 * left goes as an empty one does; nothing is hidden.
 *
 * What [arrange] gives holds until it is called again, which changes it: one at a time.
 */
class ListArrangement(val sources: List<DeliveredSource>, overlay: ListOverlay) {
    private var overlay = overlay.withOthers()
    private var isArranged = false
    private var picked: Set<Channel> = emptySet()

    /** What the places of the channels and the lines they may make are read with. */
    private val basis = Basis(this.overlay)

    private val channels = ArrayList<ArrangedChannel>(sources.sumOf { it.channels.size })
    private val byChannel = HashMap<Channel, ArrangedChannel>()

    private val containers = LinkedHashMap<ListItem, ArrangedContainer>()
    private val places = HashMap<String?, HashMap<String, ArrangedPlace>>()
    private val countryParts = HashMap<String?, String>()
    private val themeParts = HashMap<String, String>()

    init {
        sources.forEach(::read)
    }

    /** Those of each grouping in their default order. */
    private val byGrouping = containers.values.sortedBy { it.position }.groupBy { it.grouping }

    /** The channel of the line each other quality is in. */
    private val lineOf = HashMap<Channel, ArrangedChannel>()

    /** What tells the place of every channel, and which ones may make a line. */
    private data class Basis(
        val channels: Map<Channel, Pair<String?, String?>>,
        val groups: Map<ProviderGroup, Pair<String?, String?>>,
        val preferred: Map<String?, Int>,
        val groupsVariants: Boolean,
        val alone: Set<Channel>,
        val isLight: Boolean,
    ) {
        constructor(overlay: ListOverlay) : this(
            overlay.channelCorrections.placed { it.country.orNone() to it.theme.orNone() },
            overlay.groupCorrections.placed { it.country.orNone() to it.theme.orNone() },
            overlay.positions[OrderContainer.PreferredCountries].orEmpty().entries
                .filter { it.key is Country }.sortedBy { it.value }.withIndex().associate { (rank, entry) -> (entry.key as Country).code to rank },
            overlay.groupsVariants, overlay.alone, overlay.isLight,
        )

        private companion object {
            /** An empty code corrects nothing. */
            fun String?.orNone(): String? = this?.ifEmpty { null }

            inline fun <K, V> Map<K, V>.placed(place: (V) -> Pair<String?, String?>): Map<K, Pair<String?, String?>> = buildMap {
                this@placed.forEach { (key, corrections) -> place(corrections).let { if (it.first != null || it.second != null) put(key, it) } }
            }
        }
    }

    /** Whether [arrange] may be called with [overlay]: the channels are where they were, and may make the same lines. */
    fun holdsFor(overlay: ListOverlay): Boolean = Basis(overlay) == basis

    fun arrange(overlay: ListOverlay): ArrangedList {
        val next = overlay.withOthers()
        val shownGroups = next.personalGroups.filterNot { it.state.hidden }
        // What the user put in a group that shows.
        val nextPicked = HashSet(next.favourites.keys).also { picked -> shownGroups.forEach { picked += it.members.keys } }.also { it += next.inPlaylists }
        val was = this.overlay.takeIf { isArranged }
        val touched = touched(was, next, nextPicked)
        val moved = moved(was, next)
        this.overlay = next
        picked = nextPicked

        val changed = show(touched)
        val reordered = HashSet(moved)
        changed.forEach { channel -> ListGrouping.entries.forEach { reordered += channel.containerIn(it) } }
        reordered.forEach { container ->
            container.channels = container.delivered.filter { it.isShown && !it.isOutOfGroups }
                .ordered(container.container, { it.channel }, { DefaultPosition.channel(it.delivery) })
        }

        val groups = ArrayList<ArrangedGroup>()
        groups.addUserGroups(shownGroups)
        ListGrouping.entries.forEach { groups.addGroups(it, reordered) }
        isArranged = true
        return ArrangedList(groups, channels.filter { it.isShown }, changed.takeIf { was != null })
    }

    // --- what is read once

    private fun read(source: DeliveredSource) {
        val lineThemes = if (basis.groupsVariants) lineThemes(source) else emptyMap()
        val families = HashMap<String, ArrayList<ArrangedChannel>>()
        source.channels.forEach { delivered ->
            val item = Channel(source.id, delivered.key)
            // Every channel without a group goes to one called by no name, which a provider may deliver too.
            val providerGroup = ProviderGroup(source.id, delivered.groupKey.orEmpty())
            val group = containers.getOrPut(providerGroup) { providerGroup(source, providerGroup, delivered) }
            val place = place(item, providerGroup, delivered.country, lineThemes[delivered.key] ?: delivered.theme) { DefaultPosition.delivery(source.createdAt, delivered.order) }
            val channel = ArrangedChannel(item, delivered, source.createdAt, channels.size, group, place)
            channels += channel
            byChannel[item] = channel
            ListGrouping.entries.forEach { channel.containerIn(it).delivered += channel }
            if (basis.groupsVariants && delivered.variantKey != null && item !in basis.alone) families.getOrPut(delivered.variantKey) { ArrayList(2) } += channel
        }
        families.values.forEach { family -> if (family.size > 1) family.forEach { it.family = family } }
    }

    /**
     * The theme a channel of no theme takes from its line: that of the first quality played that has one. Its line is the one it would
     * make with every quality of the source, the first one played standing for them all, whatever shows.
     */
    private fun lineThemes(source: DeliveredSource): Map<String, String> {
        val candidates = source.channels.filter { it.variantKey != null && Channel(source.id, it.key) !in basis.alone }
        if (candidates.none { it.theme == null }) return emptyMap()
        val themes = HashMap<String, String>()
        variantLines(candidates, { it.variantKey }, { it.tvgId }).forEach { line ->
            if (line.none { it.theme == null }) return@forEach
            val theme = line.sortedWith(played { it }).firstNotNullOfOrNull { it.theme } ?: return@forEach
            line.filter { it.theme == null }.forEach { themes[it.key] = theme }
        }
        return themes
    }

    /** The order the qualities of a line are played in; that they are delivered in parts what the names rank the same. */
    private inline fun <T> played(crossinline delivered: (T) -> DeliveredChannel): Comparator<T> =
        compareBy<T> { VariantRank.playOrder(delivered(it).variantRank, basis.isLight) }.thenBy { delivered(it).order }

    private fun providerGroup(source: DeliveredSource, group: ProviderGroup, first: DeliveredChannel): ArrangedContainer {
        val position = DefaultPosition.providerGroup(source.createdAt, source.groups[group.key], first.order, isNone = group.key.isEmpty())
        return ArrangedContainer(ListGrouping.PROVIDER, group, group, position, block = "")
    }

    /** The correction of the channel, then that of its group, then what was detected. */
    private inline fun place(item: Channel, group: ProviderGroup, country: String?, theme: String?, delivery: () -> String): ArrangedPlace {
        val ofChannel = basis.channels[item]
        val ofGroup = basis.groups[group]
        val itsCountry = ofChannel?.first ?: ofGroup?.first ?: country?.ifEmpty { null }
        val itsTheme = ofChannel?.second ?: ofGroup?.second ?: theme?.ifEmpty { null } ?: DefaultPosition.OTHER
        return places.getOrPut(itsCountry) { HashMap() }.getOrPut(itsTheme) { newPlace(itsCountry, itsTheme, delivery()) }
    }

    private fun newPlace(country: String?, theme: String, delivery: String): ArrangedPlace {
        val countryPart = countryParts.getOrPut(country) { DefaultPosition.detected(country != null, delivery, basis.preferred[country]) }
        val themePart = themeParts.getOrPut(theme) { DefaultPosition.theme(theme, delivery) }
        fun <T> container(grouping: ListGrouping, item: T, part: String, block: String = "") where T : ListItem, T : OrderContainer =
            containers.getOrPut(item) { ArrangedContainer(grouping, item, item, DefaultPosition.group(part), block) }
        return ArrangedPlace(
            container(ListGrouping.COUNTRY, Country(country), countryPart),
            container(ListGrouping.THEME, Theme(theme), themePart),
            container(ListGrouping.COUNTRY_THEME, CountryTheme(country, theme), themePart, block = countryPart),
        )
    }

    // --- what is looked at again

    /** Notes which groups are hidden, and gives the channels that may show otherwise than with [was]: all of them without one. */
    private fun touched(was: ListOverlay?, next: ListOverlay, nextPicked: Set<Channel>): Collection<ArrangedChannel> {
        if (was == null) {
            containers.values.forEach { it.isHidden = it.item in next.hidden }
            return channels
        }
        val touched = LinkedHashSet<ArrangedChannel>()
        (was.hidden differingFrom next.hidden).forEach { item ->
            if (item is Channel) {
                byChannel[item]?.let(touched::add)
            } else {
                containers[item]?.let {
                    it.isHidden = item in next.hidden
                    touched += it.delivered
                }
            }
        }
        (picked differingFrom nextPicked).forEach { item -> byChannel[item]?.let(touched::add) }
        // Any of them may be the first one played.
        touched.toList().forEach { channel -> channel.family?.let(touched::addAll) }
        return touched
    }

    private infix fun <T> Set<T>.differingFrom(other: Set<T>): List<T> = filter { it !in other } + other.filter { it !in this }

    /** The groups whose channels were given other positions; those of the user are always looked at. */
    private fun moved(was: ListOverlay?, next: ListOverlay): List<ArrangedContainer> = when (was) {
        null -> containers.values.toList()
        else -> (was.positions.keys + next.positions.keys).mapNotNull { container ->
            (container as? ListItem)?.let(containers::get)?.takeIf { was.positions[container] != next.positions[container] }
        }
    }

    /** Has each of [touched], with every quality of theirs, show as it is to; gives those that changed. */
    private fun show(touched: Collection<ArrangedChannel>): List<ArrangedChannel> {
        val lines = HashMap<ArrangedChannel, List<Channel>>()
        touched.forEach { channel ->
            val family = channel.family ?: return@forEach
            // Once for them all.
            if (channel !== family.first()) return@forEach
            family.forEach { lineOf.remove(it.channel) }
            line(family.filter { it.channel !in overlay.hidden && !it.isInHiddenGroup }, lines)
        }
        return touched.filter { channel ->
            val isOutOfGroups = channel.isInHiddenGroup
            val isShown = channel.channel !in overlay.hidden && (!isOutOfGroups || channel.channel in picked) && channel.channel !in lineOf
            val qualities = lines[channel].orEmpty()
            val isChanged = isShown != channel.isShown || (isShown && (isOutOfGroups != channel.isOutOfGroups || qualities != channel.qualities))
            channel.isShown = isShown
            channel.isOutOfGroups = isOutOfGroups
            channel.qualities = qualities
            isChanged
        }
    }

    /**
     * Makes one line of the qualities of a channel among those that show in their groups and were not taken apart. Two identifiers of a
     * guide that differ tell two channels: those that have none then make a line of their own.
     */
    private fun line(qualities: List<ArrangedChannel>, lines: MutableMap<ArrangedChannel, List<Channel>>) {
        variantLines(qualities, { it.delivered.variantKey }, { it.delivered.tvgId }).forEach { line ->
            val played = line.sortedWith(played { it.delivered })
            lines[played.first()] = played.map { it.channel }
            played.drop(1).forEach { lineOf[it.channel] = played.first() }
        }
    }

    // --- the groups

    private fun MutableList<ArrangedGroup>.addUserGroups(shownGroups: List<PersonalList>) {
        val favourites = members(OrderContainer.Favourites, overlay.favourites)
        if (favourites.isNotEmpty()) addUserGroup(OrderContainer.Favourites, favourites)
        // One whose position cannot be read comes last.
        shownGroups.sortedWith(compareBy(nullsLast<OrderPosition>()) { list: PersonalList -> list.state.position }.thenBy { it.group.id })
            .forEach { addUserGroup(it.group, members(it.group, it.members)) }
    }

    private fun MutableList<ArrangedGroup>.addUserGroup(container: OrderContainer, channels: List<ArrangedChannel>) {
        this += ArrangedGroup(grouping = null, container, defaultPlace = null, channels, isChanged = true)
    }

    private fun members(container: OrderContainer, added: Map<Channel, Hlc?>): List<ArrangedChannel> {
        val default = added.keys.mapNotNull { channel -> (lineOf[channel] ?: byChannel[channel])?.takeIf { it.isShown } }.distinct()
            .mapNotNull { line -> added.placeOfLine(line.channel, line.qualities, line.delivery)?.let { it to line } }.sortedBy { it.first }
        return default.ordered(container, { it.second.channel }, { it.first }).map { it.second }
    }

    private fun MutableList<ArrangedGroup>.addGroups(grouping: ListGrouping, reordered: Set<ArrangedContainer>) {
        val shown = byGrouping[grouping].orEmpty().filter { it.channels.isNotEmpty() }
            .ordered(OrderContainer.Groups, { it.item }, { it.position }).sortedBy { it.block }
        shown.forEach { this += ArrangedGroup(grouping, it.container, it.position, it.channels, isChanged = it in reordered) }
        if (grouping != ListGrouping.COUNTRY_THEME) return
        // In the list for what it tells of its channels alone: it does not show, hence has no place.
        picked.mapNotNull(byChannel::get).filter { it.isShown && it.isOutOfGroups }.sortedBy { it.rank }.map { it.place.both }.distinct()
            .forEach { if (it.channels.isEmpty()) this += ArrangedGroup(grouping, it.container, defaultPlace = null, emptyList(), isChanged = false) }
    }

    /** These, which come in their default order, as the user put them in [container]. */
    private inline fun <T> List<T>.ordered(container: OrderContainer, item: (T) -> ListItem, default: (T) -> String): List<T> {
        val given = overlay.positions[container].orEmpty()
        // No position is made unless the user moved something here, which spares a text per channel.
        if (given.isEmpty()) return this
        // Stable: two of them at one position, as two devices may put them, stay in the default order.
        return map { it to (given.ofLine(item(it), qualitiesOf(item(it))) ?: OrderPosition(default(it), "")) }.sortedBy { it.second }.map { it.first }
    }

    private fun qualitiesOf(item: ListItem): List<Channel> = (item as? Channel)?.let(byChannel::get)?.qualities.orEmpty()
}
