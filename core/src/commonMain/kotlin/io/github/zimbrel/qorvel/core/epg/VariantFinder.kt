package io.github.zimbrel.qorvel.core.epg

import io.github.zimbrel.qorvel.core.overlay.Channel

/** Why channels of several sources are taken for one: their name without its quality marks, or, where several have it, the identifier of their guide too. */
enum class VariantReason { NAME, GUIDE }

/**
 * [channels], one for each source, in the order they would be played, are probably one: for someone to say, never applied alone. [accepted] are those of them that already
 * stand for one another, first, and none for a new variant.
 */
data class VariantProposal(val channels: List<Channel>, val reason: VariantReason, val accepted: List<Channel> = emptyList())

/** A line of a source, by its best quality [channel]: its [name] without its marks, null when it has no letter, and its [rank] as [VariantRank.of]. */
internal data class ComparedLine(val channel: Channel, val name: String?, val country: String?, val tvgId: String?, val rank: Int)

/**
 * Finds the lines of several sources that are one channel. The same name is, in the same country, or in one that a single one of them tells. The same identifier of the guide alone
 * is not: many providers give that of a national channel to its regional ones. It tells which one it is where the name leaves a doubt, in several countries or on two lines of a
 * source; what nothing tells is left out.
 */
internal object VariantFinder {

    /**
     * @param lines those of every source, one source after the other in the order they are preferred.
     * @param accepted the variants there are: one may be proposed another line, two are never made one.
     * @param areApart what was said not to be one.
     */
    fun find(lines: List<ComparedLine>, accepted: List<List<Channel>>, areApart: (Channel, Channel) -> Boolean): List<VariantProposal> {
        val found = lines.associateTo(HashMap()) { it.channel to Cluster(it) }
        val variants = accepted.map { variant -> variant.mapNotNull(found::get) }.filter { it.isNotEmpty() }
        variants.forEachIndexed { index, its ->
            // Said by someone: nothing here has a say in it.
            its.drop(1).forEach { its.first().take(it, reason = null) }
            its.forEach { it.root().variant = index }
        }

        fun join(same: List<ComparedLine>, reason: VariantReason) = same.forEachIndexed { index, one ->
            same.subList(index + 1, same.size).forEach { other ->
                val (a, b) = found.getValue(one.channel).root() to found.getValue(other.channel).root()
                if (a !== b && a.mayTake(b, areApart)) a.take(b, reason)
            }
        }

        lines.filter { it.name != null }.groupBy { it.name }.values.forEach { named -> named.byCountry().flatMap(::oneOfEachSource).forEach { join(it, VariantReason.NAME) } }
        lines.filter { it.name != null && it.tvgId != null }.groupBy { it.name to it.tvgId }.values.forEach { guided -> if (guided.isOneOfEachSource()) join(guided, VariantReason.GUIDE) }

        return lines.mapNotNull { line ->
            val cluster = found.getValue(line.channel)
            if (cluster.root() !== cluster || cluster.reason == null) null else cluster.proposal(accepted)
        }
    }

    /** One country is that of the lines that tell none; of several, nothing tells which. */
    private fun List<ComparedLine>.byCountry(): List<List<ComparedLine>> {
        val countries = mapNotNullTo(LinkedHashSet()) { it.country }
        return if (countries.size < 2) listOf(this) else countries.map { country -> filter { it.country == country } }
    }

    private fun oneOfEachSource(named: List<ComparedLine>): List<List<ComparedLine>> = when {
        named.isOneOfEachSource() -> listOf(named)
        else -> named.filter { it.tvgId != null }.groupBy { it.tvgId }.values.filter { it.isOneOfEachSource() }
    }

    private fun List<ComparedLine>.isOneOfEachSource() = size > 1 && distinctBy { it.channel.sourceId }.size == size

    /** Lines taken for one, in the one that holds them all. */
    private class Cluster(line: ComparedLine) {
        private var parent: Cluster? = null
        private val lines = mutableListOf(line)
        var reason: VariantReason? = null
            private set
        var variant: Int? = null

        tailrec fun root(): Cluster {
            val holder = parent ?: return this
            return holder.root()
        }

        fun mayTake(other: Cluster, areApart: (Channel, Channel) -> Boolean): Boolean {
            if (variant != null && other.variant != null) return false
            val all = lines + other.lines
            if (all.distinctBy { it.channel.sourceId }.size < all.size || all.mapNotNullTo(HashSet()) { it.country }.size > 1) return false
            return lines.none { one -> other.lines.any { areApart(one.channel, it.channel) } }
        }

        /** @param why null for what someone said. */
        fun take(other: Cluster, reason: VariantReason?) {
            val holder = root()
            val taken = other.root()
            if (taken === holder) return
            taken.parent = holder
            holder.lines += taken.lines
            holder.variant = holder.variant ?: taken.variant
            // The name says more than the guide.
            holder.reason = listOfNotNull(holder.reason, taken.reason, reason).minOrNull()
        }

        fun proposal(accepted: List<List<Channel>>): VariantProposal {
            val known = lines.mapTo(HashSet()) { it.channel }
            val first = accepted.firstOrNull { variant -> variant.any { it in known } }.orEmpty().filter { it in known }
            val others = lines.filter { it.channel !in first }.sortedBy { it.rank }.map { it.channel }
            return VariantProposal(first + others, checkNotNull(reason), first)
        }
    }
}
