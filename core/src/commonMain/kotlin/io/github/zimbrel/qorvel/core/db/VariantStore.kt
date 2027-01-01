package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.epg.ComparedLine
import io.github.zimbrel.qorvel.core.epg.VariantFinder
import io.github.zimbrel.qorvel.core.epg.VariantProposal
import io.github.zimbrel.qorvel.core.epg.variantLines
import io.github.zimbrel.qorvel.core.overlay.ApartPairs
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelVariant
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.apartPairs
import io.github.zimbrel.qorvel.core.overlay.variants
import io.github.zimbrel.qorvel.core.profile.PinPass
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * The channels of several sources that stand for one another: those someone accepted, and those there are to propose. The [lists] are what a profile is shown: nothing that it
 * hid, nor what is kept from it, is ever proposed.
 */
class VariantStore(private val database: QorvelDatabase, private val lists: EffectiveListStore, private val ioContext: CoroutineContext) {

    /** Those that were accepted, at once then each time they change. */
    fun follow(): Flow<List<ChannelVariant>> =
        overlayChanges().conflate().map { database.transactionWithResult { database.variants() } }.distinctUntilChanged().flowOn(ioContext)

    /**
     * What may play in place of each channel that has another source, as [StandIns.all] tells, for profile [profileId] and what its list shows now; with its adult
     * channels for the [pass] of its PIN. The list itself is not kept.
     */
    fun followStandIns(profileId: String, pass: PinPass? = null): Flow<FoundStandIns> =
        merge(overlayChanges(), database.effectiveListQueries.selectLists(profileId).changes()).conflate().map {
            val variants = database.transactionWithResult { database.variants() }
            // Without any, the list is not read.
            if (variants.isEmpty()) return@map FoundStandIns(emptyMap())
            val awaited = lists.awaited(profileId)
            val shown = lists.lines(profileId, pass).orEmpty()
            FoundStandIns(StandIns(variants, shown).all(), variants.filter { one -> one.channels.any { it.sourceId in awaited } }.flatMapTo(HashSet()) { it.channels }.withTheirLines(shown))
        }.distinctUntilChanged().flowOn(ioContext)

    /**
     * What there is to propose to profile [profileId], in the order of its list; with its adult channels for the [pass] of its PIN. Looked for at each call, from what the
     * device holds: no provider is asked.
     */
    suspend fun proposals(profileId: String, pass: PinPass? = null): List<VariantProposal> = withContext(ioContext) {
        val sources = database.sourceQueries.selectAll().executeAsList()
        if (sources.size < 2) return@withContext emptyList()
        val shown = lists.lines(profileId, pass) ?: return@withContext emptyList()
        val placed = HashMap<Channel, EffectiveChannel>()
        shown.forEach { (channel, its) -> if (!its.isAlone) (its.variants.map { it.channel } + channel).forEach { placed[it] = its } }
        ensureActive()
        val delivered = HashSet<Channel>()
        val (accepted, apart) = database.transactionWithResult { database.variants() to database.apartPairs() }
        val chosen = accepted.flatMapTo(HashSet()) { it.channels }
        val qualities = HashMap<Channel, List<Channel>>()
        val lines = sources.flatMap { source ->
            ensureActive()
            val rows = database.channelQueries.selectToList(source.id).executeAsList()
            rows.mapTo(delivered) { Channel(source.id, it.key) }
            val seen = rows.filter { Channel(source.id, it.key) in placed }
            // Whether the profile shows them as one line or not.
            val several = variantLines(seen, { it.variant_key }, { it.tvg_id })
            val taken = several.flatMapTo(HashSet()) { line -> line.map { it.key } }
            (several + seen.filter { it.key !in taken }.map(::listOf)).map { line ->
                val best = line.minWith(compareBy({ it.variant_rank }, { it.sort_order }))
                val its = line.map { Channel(source.id, it.key) }
                // The one that was accepted, which a better one may have come before since.
                val channel = its.firstOrNull { it in chosen } ?: Channel(source.id, best.key)
                qualities[channel] = its
                ComparedLine(
                    channel,
                    name = best.variant_key?.substringAfter(' ')?.ifEmpty { null },
                    // As it was corrected.
                    country = placed.getValue(channel).place.country?.ifEmpty { null },
                    tvgId = line.firstNotNullOfOrNull { row -> row.tvg_id?.trim()?.lowercase()?.ifEmpty { null } },
                    rank = best.variant_rank.toInt(),
                )
            }
        }
        fun areApart(one: Channel, other: Channel) = qualities.getValue(one).any { a -> qualities.getValue(other).any { b -> apart.holds(a, b) } }
        VariantFinder.find(lines, accepted.map { it.channels }, ::areApart).mapNotNull { it.without(accepted, delivered) }
    }

    /**
     * The [proposals], as long as a screen shows them: at once where they were looked for before, less what was answered since, then looked for again once what they are made
     * from, answers and list in place, has not changed for [SEARCH_CALM]. Nothing is looked for again while it is the same.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun followProposals(profileId: String, pass: PinPass? = null): Flow<List<VariantProposal>> =
        merge(overlayChanges(), database.effectiveListQueries.selectLists(profileId).changes()).transformLatest {
            val basis = basis(profileId, pass)
            val last = found?.takeIf { it.basis.isAsWellFor(basis) }
            if (last != null) emit(last.proposals.filterNot(basis::isAnswered))
            if (last?.basis == basis) return@transformLatest
            delay(if (last == null) FIRST_CALM else SEARCH_CALM)
            val proposals = proposals(profileId, pass)
            // Something changed while they were looked for, a channel hidden or a list replaced: this is about to be started again.
            if (basis(profileId, pass) != basis) return@transformLatest
            found = Found(basis, proposals)
            emit(proposals)
        }.distinctUntilChanged().flowOn(ioContext)

    /** What was last looked for, for the next screen that shows it. */
    @Volatile
    private var found: Found? = null

    private class Found(val basis: Basis, val proposals: List<VariantProposal>)

    /** All that proposals are made from: another one, and they may be others. [lists] are those in place, by source, each with the request it answers and what is delivered. */
    private data class Basis(
        val profileId: String, val showsAdults: Boolean, val lists: List<Triple<String, String?, String>>, val accepted: List<ChannelVariant>, val apart: ApartPairs,
    ) {
        fun isAsWellFor(other: Basis) = profileId == other.profileId && showsAdults == other.showsAdults

        fun isAnswered(proposal: VariantProposal): Boolean = accepted.any { it.channels.containsAll(proposal.channels) } ||
            proposal.channels.indices.any { at -> (0 until at).any { apart.holds(proposal.channels[at], proposal.channels[it]) } }
    }

    private fun basis(profileId: String, pass: PinPass?): Basis = database.transactionWithResult {
        val lists = database.effectiveListQueries.selectLists(profileId).executeAsList().map { Triple(it.source_id, it.made_for, it.delivered) }
        Basis(profileId, database.showsAdults(profileId, pass), lists, database.variants(), database.apartPairs())
    }

    private fun overlayChanges() = merge(database.overlayFieldQueries.selectByRecord("").changes(), database.overlaySetQueries.selectElements("").changes())

    /** Less what a source already has another channel for, which the profile hid: accepting it would take the place of that one. */
    private fun VariantProposal.without(variants: List<ChannelVariant>, delivered: Set<Channel>): VariantProposal? {
        val known = this.accepted.firstOrNull()?.let { one -> variants.firstOrNull { one in it.channels } } ?: return this
        val held = known.channels.filter { it in delivered }.mapTo(HashSet()) { it.sourceId }
        val left = channels.filter { it in this.accepted || it.sourceId !in held }
        return if (left.size == this.accepted.size) null else copy(channels = left)
    }

    private companion object {
        /** Several answers, or channels hidden, one after the other are looked at once. */
        val SEARCH_CALM = 1.seconds

        /** Each table says so as it starts being followed. */
        val FIRST_CALM = 50.milliseconds
    }
}

/** What may play in place of each channel, as [StandIns.all], and those it may miss some of: a channel said to be the same is in a list still to come. */
data class FoundStandIns(val byChannel: Map<Channel, List<Channel>>, val awaited: Set<Channel> = emptySet())

/** These with all the qualities of their lines in [shown]. */
private fun Set<Channel>.withTheirLines(shown: Map<Channel, EffectiveChannel>): Set<Channel> {
    if (isEmpty()) return this
    val lines = HashSet(this)
    shown.forEach { (line, its) -> if (line in this || its.variants.any { it.channel in this }) { lines += line; its.variants.mapTo(lines) { it.channel } } }
    return lines
}

/**
 * The lines that may play in place of each other: those of the channels of several sources someone said are the same one, in the order they are played. [shown] is the list of
 * the profile, and the whole rule: what it hid, what is for adults while they are locked and what is kept from a child are not in it, so none of them ever plays by itself.
 * Whether one hidden by hand could is to be told here, and nowhere else.
 *
 * Made at once for all of them: it may go through the whole of [shown], so not on the thread of the screens; [of] never does.
 */
class StandIns(private val variants: List<ChannelVariant>, private val shown: Map<Channel, EffectiveChannel>) {
    private val byLine: Map<Channel, List<Channel>> = buildMap<Channel, LinkedHashSet<Channel>> {
        val members = variants.flatMapTo(HashSet()) { it.channels }
        val lineOf = HashMap<Channel, Channel>()
        members.forEach { if (it in shown) lineOf[it] = it }
        // Those that are a quality of a line, or are not shown at all.
        if (lineOf.size < members.size) shown.forEach { (line, its) -> its.variants.forEach { if (it.channel in members) lineOf.getOrPut(it.channel) { line } } }
        variants.forEach { variant ->
            val lines = variant.channels.mapNotNull { lineOf[it] }.distinct()
            // By every quality of the line too: what plays is known by the one that was at its head as it was asked for.
            variant.channels.flatMapTo(LinkedHashSet()) { member -> lineOf[member]?.let(shown::get)?.variants.orEmpty().map { it.channel } + listOfNotNull(lineOf[member], member) }.forEach { channel ->
                getOrPut(channel) { LinkedHashSet() } += lines.filter { it.sourceId != channel.sourceId }
            }
        }
    }.mapValues { (_, lines) -> lines.toList() }

    /** Those of [line], given by any of its qualities; none for one that has none. */
    fun of(line: Channel): List<Channel> = byLine[line].orEmpty()

    /** Those of every channel that has any, each with all its qualities, in the order they are tried. */
    fun all(): Map<Channel, List<Channel>> =
        byLine.filterValues { it.isNotEmpty() }.mapValues { (_, lines) -> lines.flatMap { line -> listOf(line) + shown[line]?.variants.orEmpty().map { it.channel } }.distinct() }

    /** Whether they are those of [variants] in [shown], the very same ones. */
    fun areOf(variants: List<ChannelVariant>, shown: Map<Channel, EffectiveChannel>): Boolean = this.variants === variants && this.shown === shown
}
