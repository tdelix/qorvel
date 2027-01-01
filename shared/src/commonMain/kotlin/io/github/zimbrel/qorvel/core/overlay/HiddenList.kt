package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.classify.AdultDetector
import io.github.zimbrel.qorvel.core.epg.variantLines

/**
 * What a profile hid, as it is listed.
 *
 * @property name what it is called, or was last; null for a country and for a theme, which each screen names, for a channel that may have been an
 *   adult one, and for what nobody kept the name of.
 * @property isGone a channel its source no longer delivers.
 * @property qualities how many qualities of one channel [item] stands for: showing it again shows them all.
 */
data class HiddenItem(val item: ListItem, val name: String? = null, val isGone: Boolean = false, val qualities: Int = 1) {
    // It is what the user watches.
    override fun toString() = "HiddenItem(isGone=$isGone, qualities=$qualities)"
}

/**
 * What profile [profileId] hid of [sources], which are those whose index can be read, as the app lists it: the channels, the groups, the countries,
 * the themes, the categories of the movies, those of the series, each in the order they were hidden. The categories are left out for a profile that is
 * shown neither movies nor series.
 *
 * Nothing is told of a source that is closed to a child's profile.
 *
 * What is adult is left out, as it is there until the PIN is given: [adults] tells it of what no source delivers any more, by its last known name.
 */
fun OverlayState.hiddenOf(profileId: String, sources: List<IndexedSource>, adults: AdultDetector): List<HiddenItem> = HiddenListReading(this, profileId, sources, adults).read()

private class HiddenListReading(private val state: OverlayState, private val profileId: String, sources: List<IndexedSource>, private val adults: AdultDetector) {
    private val overlay = state.listOverlay(profileId)
    private val simplifiesNames = state.layoutOf(profileId).simplifiesNames
    private val channels: Map<Channel, IndexedChannel> = buildMap { sources.forEach { source -> source.channels.forEach { put(Channel(source.id, it.delivered.key), it) } } }
    private val groups: Map<ProviderGroup, IndexedGroup> = buildMap { sources.forEach { source -> source.groups.forEach { put(ProviderGroup(source.id, it.key), it) } } }

    /** A source whose list is empty, or cannot be read, says nothing of its channels. */
    private val withList = sources.filter { it.channels.isNotEmpty() }.mapTo(HashSet()) { it.id }

    fun read(): List<HiddenItem> {
        val categories = if (showsMovies()) state.additions(OverlayRecord.HiddenCategories(profileId)) else emptyMap()
        val lines = overlay.hiddenLines { channels[it]?.delivered }
        val isClosed = state.closedTo(profileId)
        val others = lines.values.flatMapTo(HashSet<ListItem>()) { it.drop(1) }
        return (state.additions(OverlayRecord.Hidden(profileId)) + categories).entries.filter { it.key !in others && (it.key as? ProviderItem)?.sourceId?.let(isClosed) != true }
            .sortedWith(compareBy({ it.key.kind() }, { it.value })).mapNotNull { listed(it.key, lines[it.key].orEmpty()) }
    }

    private fun showsMovies(): Boolean = state.profiles()[profileId]?.let { !it.isChild && it.ratingCap == null } == true

    private fun listed(item: ListItem, qualities: List<Channel>): HiddenItem? = when (item) {
        is Channel -> listed(item, qualities)
        is ProviderGroup -> {
            val corrected = overlay.groupCorrections[item]
            val known = groups[item]
            HiddenItem(item, corrected?.name ?: known?.name ?: corrected?.deliveredName).takeUnless { known?.isAdult ?: adults.isAdult(corrected?.deliveredName) }
        }
        is TitleCategory -> state.nameDelivered(OverlayRecord.CategoryMeta(item)).let { name -> HiddenItem(item, name).takeUnless { adults.isAdult(name) } }
        // Nobody hides one, and none is of one source alone here.
        is Title, is InSource -> null
        else -> HiddenItem(item)
    }

    private fun listed(channel: Channel, qualities: List<Channel>): HiddenItem? {
        val corrected = overlay.channelCorrections[channel]
        // Nothing is left of its group, which may have told that it was an adult one: its name is not read either.
        val known = channels[channel] ?: return HiddenItem(channel, isGone = channel.sourceId in withList).takeUnless { adults.isAdult(corrected?.deliveredName) }
        if (isAdult(channel) || qualities.any(::isAdult)) return null
        return HiddenItem(channel, corrected?.name ?: known.shownName?.takeIf { simplifiesNames } ?: known.name, qualities = maxOf(qualities.size, 1))
    }

    private fun isAdult(channel: Channel): Boolean = channels.getValue(channel).let { it.isAdult || groups[ProviderGroup(channel.sourceId, it.delivered.groupKey.orEmpty())]?.isAdult == true }

    private fun ListItem.kind(): Int = when (this) {
        is Channel -> 0
        is ProviderGroup, is CountryTheme -> 1
        is Country -> 2
        is Theme -> 3
        is TitleCategory -> 4 + kind.ordinal
        is Title -> 6 + kind.ordinal
        is InSource -> error("Not among those of every source")
    }
}

/** The lines the hidden channels would make, by the best quality of each, as [ListArrangement] makes them of those that show; [deliveredOf] tells those still there. */
internal fun ListOverlay.hiddenLines(deliveredOf: (Channel) -> DeliveredChannel?): Map<ListItem, List<Channel>> {
    if (!groupsVariants) return emptyMap()
    val read = hidden.filterIsInstance<Channel>().filter { it !in alone }.mapNotNull { channel -> deliveredOf(channel)?.let { channel to it } }
    return variantLines(read, { (channel, its) -> its.variantKey?.let { "${channel.sourceId} $it" } }, { it.second.tvgId }).associate { line ->
        val played = line.sortedWith(compareBy({ it.second.variantRank }, { it.second.order })).map { it.first }
        played.first() to played
    }
}
