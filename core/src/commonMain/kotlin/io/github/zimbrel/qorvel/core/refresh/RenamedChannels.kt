package io.github.zimbrel.qorvel.core.refresh

import io.github.zimbrel.qorvel.core.classify.ClassifyDictionaries
import io.github.zimbrel.qorvel.core.classify.DetectedPlace
import io.github.zimbrel.qorvel.core.epg.ChannelNames
import io.github.zimbrel.qorvel.core.epg.ComparedName
import io.github.zimbrel.qorvel.core.epg.PlaceRelation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** What two channels have in common; never the value itself, which may hold credentials. [weight] is out of 100. */
enum class SameChannelReason(internal val weight: Int) {
    /** The same stream. */
    STREAM(90),

    /** The same name, its quality, its country, its punctuation and its plurals apart. */
    NAME(80),

    /** The same logo, which no other channel of the list has. */
    LOGO(60),
}

/**
 * Channel [goneKey] of a source, which its provider no longer gives, is probably the one it now gives as [newKey]. To be proposed to
 * the user, never applied alone: [score], out of 100, and [reasons] tell how sure it is.
 */
data class RenamedChannel(
    val goneKey: String,
    val goneName: String,
    val newKey: String,
    val newName: String,
    val score: Int,
    val reasons: Set<SameChannelReason>,
)

/** A channel that is gone, or a new one; [stream] and [logo] are in memory only. */
internal class ComparedChannel(
    val key: String,
    val name: String,
    val group: String? = null,
    val tvgId: String? = null,
    val logo: String? = null,
    val stream: String? = null,
) {
    // No address in a log.
    override fun toString() = "ComparedChannel(key=$key)"
}

/**
 * Finds which new channel of a source each channel that is gone became. One is found for a channel only when nothing else is as
 * likely, for either of the two: the user would have no better means to tell them apart.
 *
 * As for the guides, no distance between letters is used, and `TF1` is not `TF1 Séries Films`, even under one logo.
 */
internal class RenamedChannelFinder(dictionaries: ClassifyDictionaries = ClassifyDictionaries.bundled) {
    private val names = ChannelNames(dictionaries)

    /** [place] is null when the channel contradicts itself. */
    private class Side(val channel: ComparedChannel, val name: ComparedName?, val place: DetectedPlace?)

    private class Pair(val gone: Side, val new: Side, val score: Int, val reasons: Set<SameChannelReason>)

    /**
     * The surest first. A logo several channels of the list have is to be left out of [gone] and [new].
     *
     * @param refused the keys of those that are known not to be the same channel, by that of the one that is gone.
     */
    suspend fun find(gone: List<ComparedChannel>, new: List<ComparedChannel>, refused: Map<String, Set<String>> = emptyMap()): List<RenamedChannel> {
        if (gone.isEmpty() || new.isEmpty()) return emptyList()
        return surest(pairs(sides(gone), sides(new)).filterNot { it.new.channel.key in refused[it.gone.channel.key].orEmpty() }).map {
            RenamedChannel(it.gone.channel.key, it.gone.channel.name, it.new.channel.key, it.new.channel.name, it.score, it.reasons)
        }
    }

    private suspend fun sides(channels: List<ComparedChannel>): List<Side> = channels.mapIndexed { index, it ->
        if (index % HEARD_EVERY == 0) currentCoroutineContext().ensureActive()
        Side(it, names.compared(it.name), names.agreed(listOf(names.placeOfId(it.tvgId), names.placeOfLabel(it.group), names.placeOfLabel(it.name))))
    }

    /** Those that have something in common: each channel is compared to a few others only, however long the lists. */
    private fun pairs(gone: List<Side>, new: List<Side>): List<Pair> {
        val met = LinkedHashSet<kotlin.Pair<Side, Side>>()
        fun meet(by: (Side) -> String?) {
            val others = new.groupBy(by)
            gone.groupBy(by).forEach { (value, ofGone) ->
                val ofNew = others[value].orEmpty()
                // What many channels have tells none of them.
                if (value != null && ofGone.size <= MAX_ALIKE && ofNew.size <= MAX_ALIKE) ofGone.forEach { one -> ofNew.forEach { met += one to it } }
            }
        }
        meet { it.channel.stream }
        meet { it.name?.key }
        meet { it.name?.looseKey }
        meet { it.channel.logo }
        return met.mapNotNull { (one, other) -> compare(one, other) }
    }

    private fun compare(gone: Side, new: Side): Pair? {
        val isSameName = areNamedAlike(gone, new)
        val reasons = buildSet {
            if (gone.channel.stream != null && gone.channel.stream == new.channel.stream) add(SameChannelReason.STREAM)
            if (isSameName) add(SameChannelReason.NAME)
            if (gone.channel.logo != null && gone.channel.logo == new.channel.logo) add(SameChannelReason.LOGO)
        }
        val best = reasons.maxByOrNull { it.weight } ?: return null
        if (best == SameChannelReason.LOGO && !mayShareALogo(gone, new)) return null
        var score = best.weight + (reasons.size - 1) * OTHER_REASON
        if (isSameName && gone.name?.key != new.name?.key) score -= PLURAL
        if (isSameName && gone.name?.qualities == new.name?.qualities) score += SAME_QUALITY
        if (gone.channel.group != null && gone.channel.group == new.channel.group) score += SAME_GROUP
        if (gone.channel.name == new.channel.name) score += SAME_TEXT
        return Pair(gone, new, score, reasons)
    }

    private fun areNamedAlike(gone: Side, new: Side): Boolean {
        val (one, other) = (gone.name ?: return false) to (new.name ?: return false)
        return (one.key == other.key || one.looseKey == other.looseKey) && mayBeInOnePlace(gone, new)
    }

    private fun mayBeInOnePlace(gone: Side, new: Side): Boolean =
        names.relation(gone.place ?: return false, new.place ?: return false) != PlaceRelation.OPPOSED

    /**
     * Whether one logo is enough to take two names for one channel. The channels of a family often have that of the first of them, and
     * are told by what their names add to it: a number, or words.
     */
    private fun mayShareALogo(gone: Side, new: Side): Boolean {
        val (one, other) = (gone.name ?: return false).words to (new.name ?: return false).words
        fun List<String>.numbers() = filter { word -> word.any { it.isDigit() } }.toSet()
        return mayBeInOnePlace(gone, new) && one.first() != other.first() && one.numbers() == other.numbers() &&
            !one.containsAll(other) && !other.containsAll(one)
    }

    /** Each channel in one pair at most, its best; none when another is as good. */
    private fun surest(pairs: List<Pair>): List<Pair> {
        val settled = HashSet<Side>()
        return pairs.groupBy { it.score }.entries.sortedByDescending { it.key }.flatMap { (_, alike) ->
            val left = alike.filter { it.gone !in settled && it.new !in settled }
            val times = left.flatMap { listOf(it.gone, it.new) }.groupingBy { it }.eachCount()
            settled += times.keys
            left.filter { times[it.gone] == 1 && times[it.new] == 1 }
        }
    }

    private companion object {
        /** Beyond so many channels of one side with one name, stream or logo, it is not looked at. */
        const val MAX_ALIKE = 8
        const val HEARD_EVERY = 500

        const val OTHER_REASON = 3
        const val SAME_QUALITY = 2
        const val SAME_GROUP = 1
        const val SAME_TEXT = 1
        const val PLURAL = 5
    }
}
