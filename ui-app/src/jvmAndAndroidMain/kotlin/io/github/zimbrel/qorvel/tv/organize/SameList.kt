package io.github.zimbrel.qorvel.tv.organize

import io.github.zimbrel.qorvel.core.epg.VariantProposal
import io.github.zimbrel.qorvel.core.epg.VariantReason
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelVariant
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel

/** What someone said several sources have in common, the [variants]. [sources] are their names, by their identifiers. */
class SameChannels(val variants: List<ChannelVariant>, val sources: Map<String, String>)

/**
 * [channel] of the source called [source]. [line] is where the list has it and [name] its name there, both null for one that is not in it: hidden, gone, or kept from the
 * profile, of which nothing more is told.
 */
data class SameMember(val channel: Channel, val source: String, val line: Channel?, val name: String?, val isAccepted: Boolean) {
    val label: String get() = "$name ($source)"
}

/** Channels of several sources that are one: [variant] is its identifier once someone said so, null while it is to confirm, for the reason of [isByGuide]. */
data class SameChannel(val members: List<SameMember>, val variant: String?, val isByGuide: Boolean = false) {
    val name: String get() = members.firstNotNullOf { it.name }
    val shown: List<SameMember> get() = members.filter { it.name != null }
}

/** What there is to answer first, then what was accepted, by the names the list gives them. [isSearching] until what there is to answer is known. */
class SameList(val items: List<SameChannel>, val isSearching: Boolean = false) {
    private val byLine: Map<Channel, SameChannel> = buildMap { items.forEach { its -> its.members.forEach { member -> member.line?.let { if (it !in this) put(it, its) } } } }

    /** How many are to be confirmed, null until it is known. */
    val asked: Int? = if (isSearching) null else items.count { it.variant == null }

    /** What there is to say of the line of [channel], a question coming before what is known. */
    fun of(channel: Channel): SameChannel? = byLine[channel]

    /** The other sources the line of [channel] may be of, or is, even where it does not show there: it can still be separated. Null without any. */
    fun othersOf(channel: Channel): String? = of(channel)?.let { same ->
        val others = same.members.filter { it.line != channel && (same.variant != null || it.name != null) }
        others.filter { same.variant != null || !it.isAccepted }.ifEmpty { others }.map { it.source }.distinct().joinToString(", ").ifEmpty { null }
    }
}

/** As a profile whose list has [lines] may be told of them and of the [proposals], null while they are looked for: what it does not show has no name here. */
fun SameChannels.shownIn(lines: Map<Channel, EffectiveChannel>, proposals: List<VariantProposal>?): SameList {
    if (sources.size < 2 || (variants.isEmpty() && proposals.isNullOrEmpty())) return SameList(emptyList(), isSearching = proposals == null)
    val lineOf = HashMap<Channel, Channel>()
    lines.forEach { (line, its) -> its.variants.forEach { lineOf[it.channel] = line } }
    fun members(channels: List<Channel>, accepted: (Channel) -> Boolean) = channels.mapNotNull { channel ->
        val line = channel.takeIf { it in lines } ?: lineOf[channel]
        sources[channel.sourceId]?.let { SameMember(channel, it, line, line?.let(lines::getValue)?.name, accepted(channel)) }
    }
    val asked = proposals.orEmpty()
        // Accepted since they were looked for.
        .filterNot { proposal -> variants.any { it.channels.containsAll(proposal.channels) } }
        .map { SameChannel(members(it.channels, it.accepted::contains), variant = null, isByGuide = it.reason == VariantReason.GUIDE) }
        .filter { its -> its.members.size > 1 && its.members.all { it.isAccepted || it.name != null } && its.shown.isNotEmpty() }
    val accepted = variants.map { SameChannel(members(it.channels) { true }, it.id) }.filter { it.members.size > 1 && it.shown.isNotEmpty() }
    return SameList(asked + accepted, isSearching = proposals == null)
}
