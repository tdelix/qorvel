package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.model.ListGrouping

/** One thing to write in the record [recordId], at the clock value of its gesture. */
sealed interface RecordChange {
    val recordId: String

    data class Field(override val recordId: String, val field: String, val value: OverlayValue) : RecordChange {
        // It may be what the user watches.
        override fun toString() = "Field"
    }

    /** [element] is in the set from now on, or no longer. */
    data class Element(override val recordId: String, val element: String, val isIn: Boolean) : RecordChange {
        override fun toString() = "Element(isIn=$isIn)"
    }
}

/** What a gesture writes, and what takes it back: only what it changed. Both are empty when there was nothing left to change. */
class ListGesture(val changes: List<RecordChange>, val undo: List<RecordChange>)

/**
 * The gestures of profile [profileId] over its list, for whoever has the published indexes rather than the database of the app: what is to be written, as
 * the app writes it. It holds for the [state] and the [sources] it is given: another one is to be made once they changed.
 *
 * A line is known by the channel that leads it. It stands for all its qualities where it is hidden, taken out and renamed, and enters the
 * favourites and the groups by that one alone. A gesture is null, and there is nothing to write, when a channel, a group or a neighbour it is about is no longer there.
 *
 * With [sourceId], they are made on the list of that source alone: what is of every source is then said of that one ([SourceGestures]). [sources] are all of them still.
 */
class ListGestures(private val state: OverlayState, private val profileId: String, sources: List<IndexedSource>, private val sourceId: String? = null) {
    private val sources = sources.asAdded()
    private val parts = sourceId?.let { state.partsOf(profileId, it) }
    private val here = parts?.let { SourceGestures(profileId, it, state.isChild(profileId)) }
    private val overlay = state.listOverlay(profileId, parts = parts)
    private val hidden = OverlayRecord.Hidden(profileId)
    private val hiddenCategories = OverlayRecord.HiddenCategories(profileId)
    private val favourites = OverlayRecord.Favourites(profileId)

    private class Known(val channel: IndexedChannel, val delivery: String)

    private val known: Map<Channel, Known> = buildMap {
        sources.forEach { source -> source.channels.forEach { put(Channel(source.id, it.delivered.key), Known(it, DefaultPosition.delivery(source.createdAt, it.delivered.order))) } }
    }
    private val groupNames: Map<ProviderGroup, String> = buildMap { sources.forEach { source -> source.groups.forEach { put(ProviderGroup(source.id, it.key), it.name) } } }

    /** With the adult channels: they have their places, whether or not they show. */
    private val list by lazy { ListArrangement(this.sources.filter { sourceId == null || it.id == sourceId }.map { it.delivered() }, overlay).arrange(overlay) }

    /** The qualities of each line that has several, by the channel that leads it. */
    private val lines by lazy { list.channels.filter { it.qualities.isNotEmpty() }.associate { it.channel to it.qualities } }

    /** Hides the channels, the groups of a provider, the countries and the themes of [items] at once. */
    fun hide(items: Collection<ListItem>): ListGesture? {
        val channels = deliveredLines(items.filterIsInstance<Channel>()) ?: return null
        val groups = items.filterIsInstance<ProviderGroup>().map { delivered(it) ?: return null }
        val detected = items.filterIsInstance<DetectedGroup>()
        val all = channels.map { it.item } + groups.map { it.item } + if (here == null) detected else emptyList()
        if (here != null && (all.isNotEmpty() || detected.isNotEmpty())) {
            // Nothing is hidden from a child everywhere for a source that is gone.
            if (sources.none { it.id == sourceId }) return null
            val own = here.hide(detected, standing) { group -> showing(group) }
            return ListGesture(hidden.having(all) + own.changes + described(channels + groups), hidden.lacking(all.filter { it !in overlay.hidden }) + own.undo)
        }
        if (all.isEmpty()) return null
        return ListGesture(hidden.having(all) + described(channels + groups), hidden.lacking(all.filter { it !in overlay.hidden }))
    }

    private val standing get() = state.latestAdditions(hidden)

    /** The other sources whose list shows [group] now. */
    private fun showing(group: DetectedGroup): List<String> =
        shownElsewhere.filterValues { groups -> group.asOther() in groups }.keys.toList()

    /** The groups that the list of each other source shows, the adult channels left out. */
    private val shownElsewhere: Map<String, Set<OrderContainer>> by lazy {
        sources.map { it.id }.filter { it != sourceId }.associateWith { other -> state.listOf(profileId, sources, other).groups.filter { it.channels.isNotEmpty() }.mapTo(HashSet()) { it.container } }
    }

    /** Shows [items] again; a channel, with the other hidden qualities of the line they would make, when it is the best of them. */
    fun show(items: Collection<ListItem>): ListGesture {
        val lines = overlay.hiddenLines { known[it]?.channel?.delivered }
        val (categories, others) = items.flatMapTo(LinkedHashSet()) { lines[it] ?: listOf(it) }.partition { it is TitleCategory }
        val notShown = state.elementsOf(hiddenCategories.encode())
        val own = here?.show(others.filterIsInstance<DetectedGroup>(), standing) ?: NOTHING
        val shown = others.filter { it in overlay.hidden && (here == null || it !is DetectedGroup) }
        val shownCategories = categories.filter { it.encode() in notShown }
        return ListGesture(hidden.lacking(shown) + hiddenCategories.lacking(shownCategories) + own.changes, hidden.having(shown) + hiddenCategories.having(shownCategories) + own.undo)
    }

    /** Adds the lines of [channels] that are not there yet, in this order, after all the others. */
    fun addFavourites(channels: List<Channel>): ListGesture? = absent(channels, overlay.favourites.keys)?.let { addedLast(it, overlay.favourites, favourites, OrderContainer.Favourites) }

    fun removeFavourites(channels: Collection<Channel>): ListGesture = taken(channels, overlay.favourites.keys, favourites, OrderContainer.Favourites)

    /** Adds to [group] the lines of [channels] that are not in it yet, as they are delivered, after all the others. */
    fun addToGroup(group: PersonalGroup, channels: List<Channel>): ListGesture? {
        val its = personal(group) ?: return null
        val added = absent(channels, its.members.keys)?.sortedBy { known.getValue(it.item).delivery } ?: return null
        return addedLast(added, its.members, meta(group), group)
    }

    fun removeFromGroup(group: PersonalGroup, channels: Collection<Channel>): ListGesture? {
        val taken = taken(channels, personal(group)?.members?.keys ?: return null, meta(group), group)
        val emptied = here?.emptiedOf(kept(group), linesOf(channels)) ?: return taken
        return ListGesture(taken.changes + emptied.changes, taken.undo + emptied.undo)
    }

    private fun kept(group: PersonalGroup) = OwnGroup(group, state.fieldsOf(meta(group).encode()), state.additions(meta(group)).keys.filterIsInstanceTo(HashSet()))

    /** Makes [group], whose identifier is a new one, called [name], after every other one and with the lines of [channels]. */
    fun createGroup(group: PersonalGroup, name: String, channels: List<Channel>): ListGesture? {
        requireName(name)
        val members = absent(channels, emptySet())?.asPlaced() ?: return null
        // After the deleted ones too, which may come back to theirs.
        val prefix = OverlayRecord.groupsPrefix(profileId)
        val last = state.fields.filter { it.recordId.startsWith(prefix) }.groupBy { it.recordId }.values.mapNotNull { its -> SourceParts.lastPlaceOf(its.associateBy { it.field }) }.maxOrNull()
        val besides = if (members.isEmpty()) here?.madeEmpty(group).orEmpty() else emptyList()
        return ListGesture(
            listOf(named(meta(group), name), meta(group).with(POSITION, FractionalIndex.between(last, null))) + besides + meta(group).having(members.map { it.item }) + described(members),
            listOf(named(meta(group), null)),
        )
    }

    /** One that was deleted meanwhile stays so: a name would bring it back. */
    fun renameGroup(group: PersonalGroup, name: String): ListGesture? {
        requireName(name)
        return personal(group)?.let { here?.rename(kept(group), name) ?: ListGesture(listOf(named(meta(group), name)), listOf(named(meta(group), it.state.name))) }
    }

    /** Its channels stay, for its name alone to bring it back with them; one that is in the list of another source goes on there. */
    fun deleteGroup(group: PersonalGroup): ListGesture? {
        val its = personal(group) ?: return null
        if (here == null) return ListGesture(listOf(named(meta(group), null)), listOf(named(meta(group), its.state.name)))
        return here.delete(kept(group), its.members.keys.filter { it.sourceId == sourceId }.mapNotNull { channel -> positionOf(group, channel)?.let { channel to it } }.toMap())
    }

    /** Gives [group] of a provider the name [name] for the whole household; null, blank or the one delivered goes back to that one. */
    fun renameProviderGroup(group: ProviderGroup, name: String?): ListGesture? {
        val delivered = delivered(group) ?: return null
        val record = OverlayRecord.GroupMeta(group)
        return ListGesture(described(listOf(delivered)) + named(record, given(name, delivered)), listOf(named(record, overlay.groupCorrections[group]?.name)))
    }

    /** As [renameProviderGroup], for every quality of the line of [channel]. */
    fun renameChannel(channel: Channel, name: String?): ListGesture? {
        val qualities = deliveredLines(listOf(channel)) ?: return null
        val given = given(name, qualities.first { it.item == channel })
        return ListGesture(
            described(qualities) + qualities.map { named(OverlayRecord.ChannelMeta(it.item), given) },
            qualities.map { named(OverlayRecord.ChannelMeta(it.item), overlay.channelCorrections[it.item]?.name) },
        )
    }

    /** Has [channels] come one after the other between [after] and [before] in [container], null at its ends. */
    fun moveChannels(container: OrderContainer, channels: List<Channel>, after: Channel?, before: Channel?): ListGesture? {
        require(container is ListItem || container is PersonalGroup || container == OrderContainer.Favourites) { "Not a group of channels" }
        if (channels.any { it !in known }) return null
        return moved(container, channels, after, before)
    }

    /** Has [groups], all of the user or all of one grouping, come one after the other between [after] and [before], null at the ends. It throws for others: the favourites do not move. */
    fun moveGroups(groups: List<OrderContainer>, after: OrderContainer?, before: OrderContainer?): ListGesture? {
        val all = groups + listOfNotNull(after, before)
        if (all.all { it is PersonalGroup }) return moveOwnGroups(groups.map { it as PersonalGroup }, after as PersonalGroup?, before as PersonalGroup?)
        require(all.all { it is ListItem && it::class == all.first()::class }) { "Groups that do not move among themselves" }
        if (groups.any { positionOf(OrderContainer.Groups, it as ListItem) == null }) return null
        if (here != null) {
            val places = placesBetween(OrderContainer.Groups, groups.map { it as ListItem }, after as ListItem?, before as ListItem?) ?: return null
            return here.place(places, state.fieldsOf(OverlayRecord.Order(profileId, OrderContainer.Groups).encode()))
        }
        return moved(OrderContainer.Groups, groups.map { it as ListItem }, after as ListItem?, before as ListItem?)
    }

    private fun moveOwnGroups(groups: List<PersonalGroup>, after: PersonalGroup?, before: PersonalGroup?): ListGesture? {
        if (groups.isEmpty()) return null
        val places = overlay.personalGroups.associate { it.group to it.state.position }
        if (groups.any { it !in places }) return null
        // In the order of the list: those whose position cannot be read come last.
        val order = overlay.personalGroups.sortedWith(compareBy(nullsLast<OrderPosition>()) { list: PersonalList -> list.state.position }.thenBy { it.group.id }).map { it.group } - groups.toSet()
        if (listOfNotNull(after, before).any { it !in order }) return null
        val next = if (before == null) emptyList() else order.dropWhile { it != before }
        val keys = FractionalIndex.placesAfter(after?.let { places[it]?.key }, groups.size) { rank -> next.getOrNull(rank)?.let { places[it]?.key } } ?: return null
        val written = (groups + next).zip(keys)
        if (here != null) return written.toMap().let { its -> here.placeGroups(its, its.keys.associateWith(::kept)) }
        return ListGesture(
            written.map { (group, key) -> meta(group).with(POSITION, key) },
            written.mapNotNull { (group, _) -> places[group]?.key?.let { meta(group).with(POSITION, it) } },
        )
    }

    /** The other qualities of a line lose the positions they had kept: a device that has one of them lead it would leave the line there. */
    private fun moved(container: OrderContainer, items: List<ListItem>, after: ListItem?, before: ListItem?): ListGesture? {
        if (items.isEmpty()) return null
        val own = placesBetween(container, items, after, before) ?: return null
        val places = own + clearedOf(container, own.keys)
        return ListGesture(placed(container, places), placed(container, former(container, places.keys)))
    }

    /** Takes those of the lines of [channels] that are in [present] out of [record]; they come back to where they were, which the time of their addition told of those never moved. */
    private fun taken(channels: Collection<Channel>, present: Set<Channel>, record: OverlayRecord, container: OrderContainer): ListGesture {
        val removed = linesOf(channels).filter { it in present }
        val places = removed.mapNotNull { channel -> positionOf(container, channel)?.let { channel to it } }.toMap()
        return ListGesture(record.lacking(removed), record.having(removed) + placed(container, places))
    }

    /**
     * Adds [added] to [record], one after the other after every position the user ever gave in [container], that of what is hidden or was taken out
     * included, and after what is [present] without one. The other qualities of a line lose the positions they had kept, which would be its own.
     */
    private fun addedLast(added: List<Delivered<Channel>>, present: Map<Channel, Hlc?>, record: OverlayRecord, container: OrderContainer): ListGesture {
        if (added.isEmpty()) return NOTHING
        val items = added.map { it.item }
        val given = overlay.positions[container].orEmpty()
        val byDefault = if (present.isEmpty()) null else DefaultPosition.lastAdded(present.values.filterNotNull().maxOrNull())
        val last = listOfNotNull(given.values.maxOfOrNull { it.key }, byDefault).maxOrNull()
        val places = items.zip(FractionalIndex.spread(last, null, items.size)).toMap() + clearedOf(container, items)
        return ListGesture(record.having(items) + described(added) + placed(container, places), record.lacking(items) + placed(container, former(container, places.keys)))
    }

    // --- the places

    /** What takes back the positions given in [container] to the other qualities of the lines among [items]. */
    private fun clearedOf(container: OrderContainer, items: Collection<ListItem>): Map<ListItem, String?> {
        val given = overlay.positions[container].orEmpty()
        return (linesOf(items.filterIsInstance<Channel>()) - items.toSet()).filter { it in given }.associateWith { null }
    }

    /**
     * What to write for [items] to come between [after] and [before] in [container]: their positions, and those of the next ones when they leave no room, which
     * is rare. Null when one of the two is no longer there, or when they are the other way round.
     */
    private fun placesBetween(container: OrderContainer, items: List<ListItem>, after: ListItem?, before: ListItem?): Map<ListItem, String>? {
        val low = after?.let { positionOf(container, it) ?: return null }
        val high = before?.let { positionOf(container, it) ?: return null }
        val isCrowded = low != null && high != null && high <= low
        val next = if (isCrowded) itemsOf(container, before).dropWhile { it != before } - items.toSet() else emptyList()
        val keys = FractionalIndex.placesAfter(low, items.size) { rank -> if (rank == 0) high else next.getOrNull(rank)?.let { positionOf(container, it) } } ?: return null
        // Those in the way, before first: one keeps its position when it leaves the list, where nothing tells what comes after it.
        val pushed = keys.size - items.size
        if (next.size < pushed) return null
        return (items + next.take(pushed)).zip(keys).toMap()
    }

    /** The position [item] was given, as long as it is not taken back, or the one it has by default; a line is where any of its qualities is. */
    private fun positionOf(container: OrderContainer, item: ListItem): String? {
        val qualities = lines[item].orEmpty()
        return overlay.positions[container].orEmpty().ofLine(item, qualities)?.key ?: when {
            container == OrderContainer.Groups -> list.groups.firstOrNull { it.container == item }?.defaultPlace
            item is Channel -> known[item]?.delivery?.let { delivery ->
                when (container) {
                    OrderContainer.Favourites -> overlay.favourites.placeOfLine(item, qualities, delivery)
                    is PersonalGroup -> personal(container)?.members?.placeOfLine(item, qualities, delivery)
                    else -> DefaultPosition.channel(delivery)
                }
            }
            else -> null
        }
    }

    /** What [container] shows, in its order; in [OrderContainer.Groups], the groups that move among themselves, [sample] being one. */
    private fun itemsOf(container: OrderContainer, sample: ListItem?): List<ListItem> {
        if (container != OrderContainer.Groups) return list.groups.firstOrNull { it.container == container }?.channels.orEmpty().map { it.channel }
        val grouping = when (sample) {
            is Country -> ListGrouping.COUNTRY
            is Theme -> ListGrouping.THEME
            is CountryTheme -> ListGrouping.COUNTRY_THEME
            else -> ListGrouping.PROVIDER
        }
        return list.groups.filter { it.grouping == grouping && it.defaultPlace != null }.map { it.container as ListItem }
            .filter { (it as? CountryTheme)?.country == (sample as? CountryTheme)?.country }
    }

    private fun former(container: OrderContainer, items: Collection<ListItem>): Map<ListItem, String?> =
        overlay.positions[container].orEmpty().let { given -> items.associateWith { given[it]?.key } }

    // --- the lines

    /** [channels] and the other qualities of their lines, each once. */
    private fun linesOf(channels: Collection<Channel>): List<Channel> = channels.flatMapTo(LinkedHashSet()) { lines[it] ?: listOf(it) }.toList()

    private fun deliveredLines(channels: Collection<Channel>): List<Delivered<Channel>>? = linesOf(channels).map { delivered(it) ?: return null }

    /** Those of [channels] whose line has no quality in [present], as the list shows them; null when one of them is gone. */
    private fun absent(channels: Collection<Channel>, present: Set<Channel>): List<Delivered<Channel>>? =
        channels.distinct().map { delivered(it) ?: return null }.filter { its -> (lines[its.item] ?: listOf(its.item)).none { it in present } }

    /**
     * As the app places those it adds at once without a position: each source together, in the order they come, its channels as delivered. Whoever gives each
     * change a clock value of its own, one after the other, has the same order.
     */
    private fun List<Delivered<Channel>>.asPlaced(): List<Delivered<Channel>> = groupBy { it.item.sourceId }.values.flatMap { its -> its.sortedBy { known.getValue(it.item).delivery } }

    /** Without its logo, which no index tells: what a device kept of it stays. */
    private fun delivered(channel: Channel): Delivered<Channel>? = known[channel]?.let { Delivered(channel, it.channel.name, isLogoKnown = false) }

    private fun delivered(group: ProviderGroup): Delivered<ProviderGroup>? = groupNames[group]?.let { Delivered(group, it) }

    private fun personal(group: PersonalGroup): PersonalList? = overlay.personalGroups.firstOrNull { it.group == group }

    // --- the changes

    private fun meta(group: PersonalGroup) = OverlayRecord.PersonalGroupMeta(profileId, group)

    private fun described(items: Collection<Delivered<*>>): List<RecordChange> =
        items.flatMap { delivered -> delivered.summary().let { (record, values) -> values.map { (field, value) -> RecordChange.Field(record.encode(), field, value) } } }

    private fun placed(container: OrderContainer, positions: Map<out ListItem, String?>): List<RecordChange> =
        OverlayRecord.Order(profileId, container).let { order -> positions.map { (item, position) -> order.with(item.encode(), position) } }

    private fun named(record: OverlayRecord, name: String?): RecordChange = record.with(NAME, name)

    private fun OverlayRecord.with(field: String, text: String?): RecordChange = RecordChange.Field(encode(), field, text.orCleared())

    private fun OverlayRecord.having(items: Collection<ListItem>): List<RecordChange> = encode().let { id -> items.map { RecordChange.Element(id, it.encode(), isIn = true) } }

    private fun OverlayRecord.lacking(items: Collection<ListItem>): List<RecordChange> = encode().let { id -> items.map { RecordChange.Element(id, it.encode(), isIn = false) } }

    /** What the provider gives, typed again, is no correction: it changes with the provider. */
    private fun given(name: String?, delivered: Delivered<*>): String? = name?.takeIf { it.isNotBlank() && it != delivered.name }

    private fun requireName(name: String) = require(name.isNotBlank()) { "An empty name" }

    private companion object {
        val NOTHING = ListGesture(emptyList(), emptyList())
    }
}
