package io.github.zimbrel.qorvel.core.epg

import io.github.zimbrel.qorvel.core.classify.ClassifyDictionaries
import io.github.zimbrel.qorvel.core.classify.DetectedPlace

/** What a channel and its guide were matched on. */
enum class GuideMatchMethod {
    TVG_ID,
    NAME,

    /** The user chose it. */
    MANUAL,
}

/** Channel [xmltvId] of guide [guideId]. */
class GuideChannel(val guideId: String, val xmltvId: String, val displayNames: List<String>)

/** The channel of a guide kept for a channel of a list; [score] is out of 100. */
data class GuideMatch(val guideId: String, val xmltvId: String, val method: GuideMatchMethod, val score: Int)

/**
 * Finds the channel of [channels] that carries the programmes of a channel of a list: its
 * `tvg-id`, otherwise its name, otherwise none. A channel without a guide shows as such and the user can
 * correct it; the programmes of another channel would be believed.
 *
 * The names must be the same once normalized, a plural apart. No distance between letters is used: one letter
 * parts `ITV Channel` and `MTV Channel`, one word `TF1` and `TF1 Séries Films`.
 *
 * [channels] come guide by guide, the guides in their order of preference. Immutable once built, which reads
 * every name: build one for the whole list, off the main thread.
 */
class GuideMatcher(channels: List<GuideChannel>, dictionaries: ClassifyDictionaries = ClassifyDictionaries.bundled) {
    private val names = ChannelNames(dictionaries)

    private val byId: Map<String, List<GuideChannel>> = channels.groupBy { it.xmltvId.trim().lowercase() }

    private val named: List<NamedChannel> = channels.flatMap(::named)
    private val byKey: Map<String, List<NamedChannel>> = named.groupBy { it.name.key }
    private val byLooseKey: Map<String, List<NamedChannel>> = named.groupBy { it.name.looseKey }

    /** One display-name of a channel, and the place its identifier or any of its names gives. */
    private class NamedChannel(val channel: GuideChannel, val name: ComparedName, val place: DetectedPlace)

    private class Candidate(val named: NamedChannel, val score: Int)

    private fun named(channel: GuideChannel): List<NamedChannel> {
        val hints = listOf(names.placeOfId(channel.xmltvId)) + channel.displayNames.map(names::placeOfLabel)
        // A channel that contradicts itself confirms nothing.
        val place = names.agreed(hints) ?: return emptyList()
        return channel.displayNames.mapNotNull { names.compared(it) }.map { NamedChannel(channel, it, place) }
    }

    /** The match of the channel [name] of [group], the name of its group; null when none is sure enough. */
    fun match(tvgId: String?, name: String, group: String?): GuideMatch? =
        byTvgId(tvgId)?.let { GuideMatch(it.guideId, it.xmltvId, GuideMatchMethod.TVG_ID, MAX_SCORE) }
            ?: byName(tvgId, name, group)?.let { (named, score) ->
                GuideMatch(named.channel.guideId, named.channel.xmltvId, GuideMatchMethod.NAME, score)
            }

    /** Case ignored, unless the guide has several identifiers that differ by it alone. */
    private fun byTvgId(tvgId: String?): GuideChannel? {
        val wanted = tvgId?.trim().orEmpty()
        if (wanted.isEmpty()) return null
        return byId[wanted.lowercase()].orEmpty().groupBy { it.guideId }.values.firstNotNullOfOrNull { ofGuide ->
            ofGuide.singleOrNull() ?: ofGuide.singleOrNull { it.xmltvId.trim() == wanted }
        }
    }

    private fun byName(tvgId: String?, name: String, group: String?): Pair<NamedChannel, Int>? {
        val compared = names.compared(name) ?: return null
        // Both: the same words cut otherwise (`SPORTS1`, `Sports 1`) do not lose the same plurals.
        val sameName = (byKey[compared.key].orEmpty() + byLooseKey[compared.looseKey].orEmpty()).distinct()
        if (sameName.isEmpty()) return null
        val place = names.agreed(listOf(names.placeOfId(tvgId), names.placeOfLabel(group), names.placeOfLabel(name)))
            ?: return null

        val candidates = sameName.mapNotNull { named ->
            score(compared, place, named)?.takeIf { it >= THRESHOLD }?.let { Candidate(named, it) }
        }
        val best = candidates.maxOfOrNull { it.score } ?: return null
        // Those the best does not clearly beat: they must all be the same channel.
        val contenders = candidates.filter { it.score > best - MARGIN }
        if (names.disagree(contenders.map { it.named.place }.distinct())) return null
        val ofGuides = contenders.groupBy { it.named.channel.guideId }.values
            .map { ofGuide -> ofGuide.theOneFor(compared) ?: return null }
        return ofGuides.maxBy { it.score }.let { it.named to it.score }
    }

    /** Null when the two are other channels: another name, or opposed countries. */
    private fun score(wanted: ComparedName, place: DetectedPlace, named: NamedChannel): Int? {
        val relation = names.relation(place, named.place)
        if (relation == PlaceRelation.OPPOSED) return null
        return MAX_SCORE -
            (if (relation == PlaceRelation.SAME) 0 else DOUBT) -
            (if (wanted.key == named.name.key) 0 else DOUBT)
    }

    /** The only channel among these of one guide; of several qualities of one channel, that of [wanted] or the plain one. */
    private fun List<Candidate>.theOneFor(wanted: ComparedName): Candidate? {
        val channels = distinctBy { it.named.channel.xmltvId }
        if (channels.size == 1) return channels.single()
        if (distinctBy { it.named.name.key to it.named.place }.size > 1) return null
        fun only(qualities: Set<String>) =
            filter { it.named.name.qualities == qualities }.distinctBy { it.named.channel.xmltvId }
        return only(wanted.qualities).ifEmpty { only(emptySet()) }.singleOrNull()
    }

    private companion object {
        const val MAX_SCORE = 100

        /** Lost when no country confirms the name, and when a plural parts the names: one of them at most. */
        const val DOUBT = 5
        const val THRESHOLD = 95

        /** What the best candidate must lead the next one by. */
        const val MARGIN = 5
    }
}
