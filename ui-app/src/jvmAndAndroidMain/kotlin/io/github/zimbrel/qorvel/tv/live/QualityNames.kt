package io.github.zimbrel.qorvel.tv.live

import io.github.zimbrel.qorvel.core.epg.knownQuality
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.NumberedChannel
import io.github.zimbrel.qorvel.core.overlay.Variant

/** The [qualities] that can play for a line, its own then those of the same channel of other sources, by the names of these in [sources]: empty where there are none of these. */
data class OfferedQualities(val qualities: List<Variant> = emptyList(), val sources: Map<String, String> = emptyMap()) {
    /** The name of the source of [quality], null where all are of one. */
    fun sourceOf(quality: Variant): String? = sources[quality.channel.sourceId]
}

/** What can play for the line of [channel] in [shown], with the lines [standIns] of other sources that may take its place. */
fun offeredFor(channel: Channel, standIns: List<Channel>, shown: Map<Channel, EffectiveChannel>, sources: Map<String, String>): OfferedQualities {
    fun of(line: Channel): List<Variant> = shown[line]?.let { its -> its.variants.ifEmpty { listOf(Variant(line, its.name, its.number, its.isProviderNumber, its.knownQuality)) } }.orEmpty()
    val others = standIns.flatMap(::of)
    return if (others.isEmpty()) OfferedQualities(shown[channel]?.variants.orEmpty()) else OfferedQualities(of(channel) + others, sources)
}

/**
 * What to call each of [qualities] beside the others: its mark, [unmarked] without one, numbered in their order where several of its source have the same. One alone in its source
 * beside those of another one goes by its name when it has no mark.
 */
fun qualityNames(qualities: List<Variant>, unmarked: String): List<String> {
    val bySource = qualities.groupBy { it.channel.sourceId }
    val names = qualities.map { quality -> quality.quality ?: if (bySource.size > 1 && bySource.getValue(quality.channel.sourceId).size == 1) quality.name else unmarked }
    return names.mapIndexed { index, name ->
        fun isSame(at: Int) = names[at] == name && qualities[at].channel.sourceId == qualities[index].channel.sourceId
        if (names.indices.count(::isSame) == 1) name else "$name (${(0..index).count(::isSame)})"
    }
}

/**
 * The name of the channel found by a number, that of its quality when it is one of a line, with the mark that tells it from those of the
 * same name: the qualities of a line, a line alone like another of its group.
 */
fun Map<Channel, EffectiveChannel>.nameOf(found: NumberedChannel): String? {
    val details = this[found.channel] ?: return null
    val quality = found.variant?.let { variant -> details.variants.firstOrNull { it.channel == variant } }
        ?: return details.mark?.let { "${details.name}$MARK_SEPARATOR$it" } ?: details.name
    return quality.quality?.takeUnless { quality.name.endsWith(it) }?.let { "${quality.name}$MARK_SEPARATOR$it" } ?: quality.name
}

private const val MARK_SEPARATOR = " · "
