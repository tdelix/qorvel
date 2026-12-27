package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.classify.ShownNames
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.EffectiveGroup
import io.github.zimbrel.qorvel.core.overlay.EffectiveList
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.Variant
import kotlin.time.ComparableTimeMark

/** What is read along with a list, and changes without another one being made. The [logos] stay encrypted, only to be compared. */
internal data class ListNames(
    val names: Map<Channel, String>,
    val logos: Map<Channel, OverlayValue>,
    val groupNames: Map<OrderContainer, String>,
    val alone: Set<Channel> = emptySet(),
    /** Whether the names shown are those without country prefix nor quality marks, rather than those delivered. */
    val simplifiesNames: Boolean = true,
    /** Whether the screens are to show the numbers: nothing read depends on it, but the lists tell it. */
    val showsNumbers: Boolean,
) {
    fun nameOf(delivered: String, simplified: String?): String = if (simplifiesNames) simplified ?: delivered else delivered

    /** The address of a logo may hold credentials. */
    override fun toString() = "ListNames(${names.size} names, ${logos.size} logos, ${groupNames.size} names of groups)"
}

/**
 * The list in place of profile [profileId] as it reads with the names [shown], its adult channels with [showsAdults] alone: read whole by
 * [readAll], then only where it changed by [readAgain], which gives what reading all of it would as long as the providers deliver the same.
 * To be called in a transaction. The lists it gives are never changed.
 */
internal class ListReading(private val database: QorvelDatabase, private val profileId: String, val shown: ListNames, val showsAdults: Boolean) {
    private val lists = database.effectiveListQueries

    /**
     * A channel with its group and its rank in each grouping, in the order of [ListGrouping]; [alone] is what it shows by itself, before the
     * others of the same name are looked at, and [delivery] null when its name is the user's.
     */
    private class Line(val channel: Channel, val groups: LongArray, val ranks: LongArray, var alone: EffectiveChannel, val delivery: Delivery?)

    /** What the provider delivers of a channel shown by the name it makes of it: its name, and the mark of its quality. */
    private class Delivery(val name: String, val quality: String?)

    /** A quality of the line of [channel]. */
    private class Quality(val channel: Channel, val variant: Variant, val isAdult: Boolean, val hasGuide: Boolean)

    private class Group(val id: Long, val grouping: ListGrouping?, val container: OrderContainer)

    private var groups: List<Group> = emptyList()
    private val places = HashMap<Long, CountryTheme>()
    private val containers = HashMap<String, OrderContainer?>()
    private val sourceIds = HashMap<String, String>()
    private val providerNames = HashMap<String, Map<String, String>>()

    private val lines = HashMap<Channel, Line>()

    /** Those of [lines] each group shows, in their order once [ordered]. */
    private val ofGroup = HashMap<Long, MutableList<Line>>()

    /** The groups made from [ofGroup] as it is. */
    private val ordered = HashMap<Long, EffectiveGroup>()

    /** Those whose name the user did not give, by that name: names that differ by their case only read the same. */
    private val sameName = HashMap<String, MutableList<Line>>()

    var channels: Map<Channel, EffectiveChannel> = emptyMap()
        private set

    fun readAll() {
        readGroups()
        val read = lists.selectChannels(profileId, if (showsAdults) 1L else 0L, ::line).executeAsList()
        val added = add(read, lists.selectVariants(profileId, ::quality).executeAsList())
        val channels = HashMap<Channel, EffectiveChannel>(added.size * 2)
        added.forEach { channels[it.channel] = it.alone }
        sameName.values.forEach { channels.part(it) }
        this.channels = channels
    }

    /** Reads the groups, and those of the channels that are [touched]: the others have the same rows, or neither had nor have any. */
    fun readAgain(touched: Set<Channel>) {
        readGroups()
        if (touched.isEmpty()) return
        val removed = remove(touched)
        val read = ArrayList<Line>()
        val qualities = ArrayList<Quality>()
        touched.groupBy({ it.sourceId }, { it.key }).forEach { (sourceId, ofSource) ->
            ofSource.chunked(ChannelStore.KEYS_AT_ONCE).forEach { keys ->
                read += lists.selectChannelsAmong(profileId, sourceId, keys, if (showsAdults) 1L else 0L, ::line).executeAsList()
                qualities += lists.selectVariantsAmong(profileId, sourceId, keys, ::quality).executeAsList()
            }
        }
        val added = add(read, qualities)
        val channels = HashMap(channels)
        removed.forEach { channels.remove(it.channel) }
        added.forEach { channels[it.channel] = it.alone }
        // Those of a name that has one more, or one less, may be told apart otherwise.
        (removed + added).mapNotNullTo(HashSet()) { it.sharedName() }.forEach { name ->
            sameName[name]?.let { same ->
                same.forEach { channels[it.channel] = it.alone }
                channels.part(same)
            }
        }
        this.channels = channels
    }

    /** Whether a line takes its programmes from another of its qualities than when it was read, by the guides matched since. */
    fun isGuidedOtherwise(): Boolean {
        val matched = lists.selectMatchedQualities(profileId, ::channel).executeAsList().toHashSet()
        return lines.values.any { line -> line.alone.variants.isNotEmpty() && guideFrom(line.alone.variants, matched) != line.alone.guideFrom }
    }

    /** The first of [variants] that has a guide, null when it is the one that leads the line. */
    private fun guideFrom(variants: List<Variant>, matched: Set<Channel>): Channel? =
        variants.firstOrNull { it.channel in matched }?.channel.takeIf { it != variants.first().channel }

    /** @param playlists reads the lists the profile made, null to leave them out. */
    fun lists(groupings: List<ListGrouping>, isCurrent: Boolean, readAt: ComparableTimeMark, playlists: PlaylistReading? = null): Map<ListGrouping, EffectiveList> {
        val made = playlists?.read(profileId, channels, shown, showsAdults).orEmpty()
        val ofUser = lists.selectMembers(profileId).executeAsList().groupBy({ it.group_id }, { Channel(it.source_id, it.channel_key) })
        return groupings.associateWith { grouping ->
            EffectiveList(
                groups.mapNotNull { group ->
                    when (group.grouping) {
                        null -> EffectiveGroup(group.container, name(group.container), ofUser[group.id].orEmpty().filter { it in channels })
                            // Emptied since the list was made, as what it never had.
                            .takeIf { it.channels.isNotEmpty() || group.container is PersonalGroup }
                        grouping -> ordered(group)
                        else -> null
                    }
                },
                channels,
                isCurrent,
                readAt,
                shown.showsNumbers,
                made,
            )
        }
    }

    /** Null for a group no channel shows in. */
    private fun ordered(group: Group): EffectiveGroup? {
        ordered[group.id]?.let { if (it.container == group.container) return it }
        val at = group.grouping!!.ordinal
        val its = ofGroup[group.id]?.takeIf { it.isNotEmpty() } ?: return null
        return EffectiveGroup(group.container, name(group.container), its.sortedBy { it.ranks[at] }.map { it.channel }).also { ordered[group.id] = it }
    }

    private fun name(container: OrderContainer): String? = shown.groupNames[container] ?: (container as? ProviderGroup)?.let { group ->
        providerNames.getOrPut(group.sourceId) { database.providerGroupQueries.selectBySource(group.sourceId).executeAsList().associate { it.key to it.name } }[group.key]
    }

    private fun readGroups() {
        places.clear()
        groups = lists.selectGroups(profileId).executeAsList().mapNotNull { row ->
            val container = containers.getOrPut(row.key) { OrderContainer.decode(row.key) } ?: return@mapNotNull null
            if (container is CountryTheme) places[row.id] = container
            Group(row.id, row.grouping, container)
        }
    }

    private fun line(
        source: String, key: String, provider: Long, inProvider: Long, country: Long, inCountry: Long, theme: Long, inTheme: Long, both: Long, inBoth: Long,
        name: String, shownName: String?, quality: String?, number: Long?, order: Long, catchup: Long, days: Long?,
    ): Line {
        val channel = channel(source, key)
        val given = shown.names[channel]
        val listed = given ?: shown.nameOf(name, shownName)
        return Line(
            channel, longArrayOf(provider, country, theme, both), longArrayOf(inProvider, inCountry, inTheme, inBoth),
            EffectiveChannel(
                listed, (number ?: (order + 1)).toInt(), places[both] ?: NOWHERE, catchup != 0L, days?.toInt(),
                isProviderNumber = number != null, isAlone = channel in shown.alone, deliveredName = name.takeIf { it != listed },
            ),
            if (given == null && shown.simplifiesNames) Delivery(name, quality) else null,
        )
    }

    private fun quality(
        source: String, line: String, key: String, name: String, shownName: String?, number: Long?, order: Long, mark: String?, isAdult: Boolean, hasGuide: Boolean,
    ): Quality {
        val quality = channel(source, key)
        val variant = Variant(quality, shown.names[quality] ?: shown.nameOf(name, shownName), (number ?: (order + 1)).toInt(), isProviderNumber = number != null, mark)
        return Quality(channel(source, line), variant, isAdult, hasGuide)
    }

    /** The same few sources come back on every row. */
    private fun channel(source: String, key: String) = Channel(sourceIds.getOrPut(source) { source }, key)

    /**
     * Adds the lines [read], each with its [qualities], which come line by line, those that went left out; those one of whose qualities is
     * adult are left out unless [showsAdults]. Gives those added.
     */
    private fun add(read: List<Line>, qualities: List<Quality>): List<Line> {
        val byLine = qualities.groupBy { it.channel }
        val added = if (byLine.isEmpty()) read else read.filter { line ->
            val its = byLine[line.channel] ?: return@filter true
            if (!showsAdults && its.any { it.isAdult }) return@filter false
            if (its.size > 1) {
                val matched = its.filter { it.hasGuide }.mapTo(HashSet()) { it.variant.channel }
                val variants = its.map { it.variant }
                line.alone = line.alone.copy(variants = variants, guideFrom = guideFrom(variants, matched))
            }
            true
        }
        added.forEach { line ->
            lines[line.channel] = line
            line.eachGroup { id ->
                ofGroup.getOrPut(id) { ArrayList() } += line
                ordered.remove(id)
            }
            line.sharedName()?.let { sameName.getOrPut(it) { ArrayList(1) } += line }
        }
        return added
    }

    private fun remove(touched: Set<Channel>): List<Line> {
        val removed = touched.mapNotNull(lines::remove)
        val gone = removed.toHashSet()
        val left = HashSet<Long>()
        removed.forEach { line -> line.eachGroup(left::add) }
        left.forEach { id ->
            ofGroup[id]?.removeAll { it in gone }
            ordered.remove(id)
        }
        removed.forEach { line -> line.sharedName()?.let { sameName[it]?.remove(line) } }
        return removed
    }

    /** The groups that show it; none for one that only those of the user do. */
    private inline fun Line.eachGroup(action: (Long) -> Unit) = groups.forEachIndexed { at, id -> if (ranks[at] >= 0) action(id) }

    private fun Line.sharedName(): String? = if (delivery == null) null else alone.name.lowercase()

    /**
     * Gives back what tells apart the lines [same], shown by the same name, in one group of the provider, of a country or of a country
     * and theme: the mark of their quality when that differs, the code of their country prefix when that does (`Beta · ARG`); nothing
     * when they are alike in all (the number does). A line keeps all it needs in any of them, wherever it is shown.
     */
    private fun MutableMap<Channel, EffectiveChannel>.part(same: List<Line>) {
        if (same.size < 2) return
        val byQuality = HashSet<Line>()
        val byCode = HashMap<Line, String>()
        PARTED_IN.forEach { grouping ->
            val at = grouping.ordinal
            same.filter { it.ranks[at] >= 0 }.groupBy { it.groups[at] }.values.forEach { together ->
                if (together.size < 2) return@forEach
                if (together.mapTo(HashSet()) { it.quality() }.size > 1) byQuality += together
                val codes = together.map { ShownNames.prefixCode(it.delivery!!.name) }
                if (codes.toSet().size > 1) together.forEachIndexed { index, line -> codes[index]?.let { byCode[line] = it } }
            }
        }
        (byQuality + byCode.keys).forEach { line ->
            val code = byCode[line]
            this[line.channel] = line.alone.copy(
                name = if (code == null) line.alone.name else "${line.alone.name}$CODE_SEPARATOR$code",
                mark = if (line in byQuality) line.quality() else null,
            )
        }
    }

    private fun Line.quality(): String? = alone.quality ?: delivery!!.quality

    private companion object {
        /** Between a name and the code of the country prefix that tells it from another of the same name. */
        const val CODE_SEPARATOR = " · "

        /** The groupings where two lines of the same name stand side by side; a theme mixes countries, the code would say little. */
        val PARTED_IN = listOf(ListGrouping.PROVIDER, ListGrouping.COUNTRY, ListGrouping.COUNTRY_THEME)

        val NOWHERE = CountryTheme(null, null)
    }
}
