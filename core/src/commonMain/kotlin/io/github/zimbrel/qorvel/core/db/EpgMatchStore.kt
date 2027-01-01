package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.classify.AdultDetector
import io.github.zimbrel.qorvel.core.classify.ClassifyDictionaries
import io.github.zimbrel.qorvel.core.epg.GuideChannel
import io.github.zimbrel.qorvel.core.epg.GuideMatch
import io.github.zimbrel.qorvel.core.epg.GuideMatcher
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.GuideChannel as LinkedGuideChannel
import io.github.zimbrel.qorvel.core.settings.IS_LIST_PER_SOURCE
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes

/** A channel no linked guide carries for sure: the user is to choose its guide. */
data class UnmatchedChannel(val key: String, val name: String)

/**
 * What the user may have to say of the guides of the channels, of every source.
 *
 * @property unmatched those left without one, in the order of their sources.
 * @property chosen those the user gave one, with the names that one has, none when it is for adults and they are locked.
 */
data class GuideGaps(val unmatched: List<Channel>, val chosen: Map<Channel, List<String>>)

/** A channel of a guide, for the user to choose: what the guide calls it, and the [host] of the guide without its port, which may be unknown. */
data class GuideOffer(val channel: LinkedGuideChannel, val names: List<String>, val host: String?)

/**
 * The programmes to keep for a channel of a guide, against the window without replay of the times of the guide:
 * [past] more before it, [ahead] more after it, either of which the offset of a source may make negative.
 */
internal data class KeptWindow(val past: Duration, val ahead: Duration) {
    fun covers(other: KeptWindow): Boolean = past >= other.past && ahead >= other.ahead

    /** The window that covers both. */
    operator fun plus(other: KeptWindow) = KeptWindow(maxOf(past, other.past), maxOf(ahead, other.ahead))

    companion object {
        /** What a channel with [replayDays] of replay needs, shown [offset] later than its guide tells. */
        fun of(replayDays: Int, offset: Duration): KeptWindow =
            // Shown later, a programme is over later: more of the past is needed, and less of what comes.
            KeptWindow(past = replayDays.days + offset, ahead = -offset)
    }
}

/** Channel [xmltvId] of guide [guideId], as a source shows it. */
internal data class ShownChannel(val guideId: String, val xmltvId: String)

/** How [EpgMatchStore.putInPlace] ended. */
internal sealed interface GuideSwap {
    /** [wanted] is what the matches now kept call for, less maybe than what was kept. */
    class Done(val wanted: Map<String, KeptWindow>) : GuideSwap

    /** The guide was deleted or given another address meanwhile. Nothing was written. */
    data object Superseded : GuideSwap

    /** Matches need programmes the import did not keep; [wanted] is what to keep. Nothing was written. */
    class Incomplete(val wanted: Map<String, KeptWindow>) : GuideSwap
}

/**
 * The guide kept for each channel (table `epg_match`). Deleting a source or a guide, or unlinking
 * them, deletes their matches; nothing else changes them before the next [rematch], but the guide the user chooses ([GuideCorrections]).
 *
 * Matching a long list takes seconds on a box: it is done outside any transaction, one at a time, and only its
 * result is written in one. Hence one instance per database. Whoever changes a side of the matching (the
 * channels of a source, a link) calls [rematch] after its own write: it waits for a running one, whose result
 * it corrects.
 *
 * @param computing where [matchLeft] compares names, the longest of its work: another one than [ioContext] where that one is all the database has.
 */
class EpgMatchStore(private val database: QorvelDatabase, private val ioContext: CoroutineContext, private val computing: CoroutineContext = ioContext, private val isListPerSource: Boolean = IS_LIST_PER_SOURCE) {
    private val queries = database.epgMatchQueries
    private val guideChannels = database.epgChannelQueries
    private val links = database.sourceEpgQueries
    private val sources = database.sourceQueries
    private val guides = database.epgSourceQueries
    private val corrections = GuideCorrections(database)
    private val adults by lazy { AdultDetector(ClassifyDictionaries.bundled.adult) }

    /** Held from the reading of the channels to the writing of their matches; one index in memory at a time. */
    private val matching = Mutex()

    private class Matched(val channelKey: String, val match: GuideMatch, val replayDays: Int)

    /** What the channels of [sourceId] show of its guides, to be read before they are replaced ([rematch]). */
    internal suspend fun shownBy(sourceId: String): Map<ShownChannel, Int> = withContext(ioContext) { shown(sourceId) }

    /**
     * Matches every channel of [sourceId] again, with the channels of the guides linked to it. To be called
     * when either side changed: an import of the source or of one of its guides, a new link, a lost one. A guide that
     * lacks programmes of what the channels now show, more than [before], is due again. [before] is to be given after an
     * import of the source: without it, a replay made deeper goes unseen.
     */
    internal suspend fun rematch(sourceId: String, before: Map<ShownChannel, Int>? = null) = matching.withLock {
        withContext(ioContext) {
            val matched = match(sourceId, staged = null)
            database.transaction {
                replace(sourceId, matched, before)
                if (before != null) sources.updateMatched(sourceId)
            }
        }
    }

    /**
     * Matches the channels of [sourceId] again if they were not since its list was put in place: the app ended in between, or the match failed. Nothing is asked
     * of anyone here. What the previous list showed is no longer known in full, so that the guides are to be downloaded whole the next time.
     */
    internal suspend fun matchLeft(sourceId: String) = matching.withLock {
        val (before, sides) = withContext(ioContext) {
            val source = sources.selectById(sourceId).executeAsOneOrNull()
            if (source?.last_refreshed_at == null || source.last_checked_at != null) null else shown(sourceId) to sidesOf(sourceId, staged = null)
        } ?: return@withLock
        val matched = withContext(computing) { sides.match() }
        withContext(ioContext) {
            database.transaction {
                guides.forgetValidatorsOf(sourceId)
                replace(sourceId, matched, before)
                sources.updateMatched(sourceId)
            }
        }
    }

    /** Whether every list that uses guide [guideId] had its channels matched since it was put in place: else the guide may lack something. */
    internal suspend fun areMatched(guideId: String): Boolean =
        withContext(ioContext) { links.selectUnmatched(guideId).executeAsList().isEmpty() }

    /**
     * The channels of the guide of [staged] its sources would be matched to, with what to keep for each: all
     * that a channel matched to it may show, its replay and the offset of its source counted.
     */
    internal suspend fun wanted(staged: GuideImport): Map<String, KeptWindow> =
        matching.withLock { withContext(ioContext) { matchUsers(staged).wantedFrom(staged.guideId) } }

    /**
     * Runs [swap], which puts the content of [staged] in place unless the guide changed, and writes the matches
     * this content gives, in one transaction. Unless [anyway], gives up when the matches now call for more than
     * [kept], an earlier answer of [wanted]: the list or the offset of a source, or a link, changed since. Then, or when
     * another guide takes over a channel, the guide that lacks programmes is due again.
     */
    internal suspend fun putInPlace(staged: GuideImport, kept: Map<String, KeptWindow>, anyway: Boolean, swap: () -> Boolean): GuideSwap =
        matching.withLock {
            withContext<GuideSwap>(ioContext) {
                val matched = matchUsers(staged)
                database.transactionWithResult {
                    // In the transaction: an offset set after this is set on a guide already in place.
                    val wanted = matched.wantedFrom(staged.guideId)
                    val lacks = wanted.any { (xmltvId, window) -> kept[xmltvId]?.covers(window) != true }
                    if (lacks && !anyway) return@transactionWithResult GuideSwap.Incomplete(wanted)
                    if (!swap()) return@transactionWithResult GuideSwap.Superseded
                    matched.forEach { (sourceId, ofSource) -> replace(sourceId, ofSource, imported = staged.guideId) }
                    // A source linked since the matches were made has nothing in it.
                    val isLinkedSince = links.selectByGuide(staged.guideId).executeAsList().any { it.source_id !in matched }
                    if (lacks || isLinkedSince) guides.expire(staged.guideId)
                    GuideSwap.Done(wanted)
                }
            }
        }

    /** The matches of the channels of [sourceId], by channel key. */
    suspend fun matches(sourceId: String): Map<String, GuideMatch> = withContext(ioContext) {
        queries.selectBySource(sourceId).executeAsList()
            .associate { it.channel_key to GuideMatch(it.epg_source_id, it.xmltv_id, it.method, it.score.toInt()) }
    }

    /**
     * The channels of [sourceId] left without a guide, in the provider's order. Empty while no guide linked to
     * the source was imported: none was refused.
     */
    suspend fun toMatch(sourceId: String): List<UnmatchedChannel> =
        withContext(ioContext) { queries.selectUnmatched(sourceId, ::UnmatchedChannel).executeAsList() }

    /** [GuideGaps] now, then each time they change, but for those of the sources closed to profile [profileId], and without the names of the adult channels of the guides unless [showsAdults]. */
    fun gaps(profileId: String, showsAdults: Boolean): Flow<GuideGaps> = merge(
        queries.selectUnmatched("").changes(), queries.selectChosen().changes(),
        // What a parent answers has the lists of a child made again.
        database.effectiveListQueries.selectLists(profileId).changes(),
    ).conflate().map {
        val closed = database.transactionWithResult { database.closedSources(profileId, isListPerSource) }
        val unmatched = sources.selectAll().executeAsList().filter { it.id !in closed }.flatMap { source -> queries.selectUnmatched(source.id) { key, _ -> Channel(source.id, key) }.executeAsList() }
        // The list above is long and needs no transaction, which nothing could write during; what is for adults is read with the names it locks.
        val chosen = if (showsAdults) chosen(isLocked = false) else database.transactionWithResult { chosen(isLocked = true) }
        GuideGaps(unmatched, chosen.filterKeys { it.sourceId !in closed })
    }.distinctUntilChanged().flowOn(ioContext)

    /** The names of the guide the user chose for each channel, none when [isLocked] and they are for adults. */
    private fun chosen(isLocked: Boolean): Map<Channel, List<String>> {
        val rows = queries.selectChosen().executeAsList()
        val locked = if (isLocked && rows.isNotEmpty()) LockedChannels() else null
        return rows.associate {
            val names = it.display_names.lines()
            Channel(it.source_id, it.channel_key) to if (locked != null && locked.has(LinkedGuideChannel(it.epg_source_id, it.xmltv_id), names)) emptyList() else names
        }
    }

    /** What a channel of [sourceId] can be given: the channels of its guides, the adult ones left out unless [showsAdults]. */
    suspend fun offers(sourceId: String, showsAdults: Boolean): List<GuideOffer> = withContext(ioContext) {
        val hosts = guides.selectAll().executeAsList().associate { it.id to it.host?.let(SourceAddress::hostNameOf) }
        guideChannels.selectBySource(sourceId) { guideId, xmltvId, names -> GuideOffer(LinkedGuideChannel(guideId, xmltvId), names.lines(), hosts[guideId]) }
            .executeAsList().let { all -> if (showsAdults) all else LockedChannels().let { locked -> all.filterNot { locked.has(it.channel, it.names) } } }
    }

    /** What the guides have for adults: told by its names alone, or by the channels it is for, which the provider may tell by their group. */
    private inner class LockedChannels {
        private val ofAdults = queries.selectOfAdults().executeAsList().flatMapTo(HashSet()) {
            listOfNotNull(LinkedGuideChannel(it.epg_source_id, it.xmltv_id), it.found_epg_source_id?.let { id -> it.found_xmltv_id?.let { found -> LinkedGuideChannel(id, found) } })
        }

        fun has(channel: LinkedGuideChannel, names: List<String>) = channel in ofAdults || names.any(adults::isAdult) || adults.isAdult(channel.xmltvId)
    }

    /** The matches of every source that uses the guide of [staged], by source. */
    private fun matchUsers(staged: GuideImport): Map<String, List<Matched>> =
        links.selectByGuide(staged.guideId).executeAsList().associate { it.source_id to match(it.source_id, staged) }

    /** In a transaction: what is kept of the channels of guide [guideId] the lists show, as [wanted] for an import. */
    internal fun keptOf(guideId: String): Map<String, KeptWindow> = buildMap {
        queries.selectShownOf(guideId).executeAsList().forEach {
            widen(it.xmltv_id, replayDays(it.has_catchup != 0L, it.catchup_days), it.offset_minutes.minutes)
        }
    }

    /** The channels of the guides of a source, and its own. */
    private class Sides(val guides: List<GuideChannel>, val channels: List<SelectHints>)

    private fun match(sourceId: String, staged: GuideImport?): List<Matched> = sidesOf(sourceId, staged).match()

    /** The content of [staged], if any, stands for that of its guide. */
    private fun sidesOf(sourceId: String, staged: GuideImport?): Sides {
        val toChannel = { guideId: String, xmltvId: String, names: String -> GuideChannel(guideId, xmltvId, names.lines()) }
        val channels = if (staged == null) {
            guideChannels.selectBySource(sourceId, toChannel)
        } else {
            guideChannels.selectBySourceWithStaged(staged.guideId, staged.contentId, sourceId, toChannel)
        }.executeAsList()
        // No guide yet, the common case after the import of a source: its list is not even read.
        return Sides(channels, if (channels.isEmpty()) emptyList() else queries.selectHints(sourceId).executeAsList())
    }

    /** Without the database. */
    private fun Sides.match(): List<Matched> {
        if (channels.isEmpty()) return emptyList()
        val matcher = GuideMatcher(guides)
        return channels.mapNotNull { channel ->
            matcher.match(channel.tvg_id, channel.name, channel.group_name)?.let { match ->
                Matched(channel.key, match, replayDays(channel.has_catchup != 0L, channel.catchup_days))
            }
        }
    }

    /** What was found counts even under a guide the user chose: it shows at once when the choice is taken back. */
    private fun Map<String, List<Matched>>.wantedFrom(guideId: String): Map<String, KeptWindow> = buildMap {
        this@wantedFrom.forEach { (sourceId, ofSource) ->
            val offset = (sources.selectById(sourceId).executeAsOneOrNull()?.offset_minutes ?: 0L).minutes
            ofSource.filter { it.match.guideId == guideId }.forEach { matched ->
                widen(matched.match.xmltvId, matched.replayDays, offset)
            }
            corrections.of(sourceId).filterValues { it.guideId == guideId }.forEach { (channel, chosen) ->
                corrections.replayDaysOf(channel)?.let { widen(chosen.xmltvId, it, offset) }
            }
        }
    }

    /** Counts a channel matched to [xmltvId], shown [offset] later than its guide tells. */
    private fun MutableMap<String, KeptWindow>.widen(xmltvId: String, replayDays: Int, offset: Duration) {
        val window = KeptWindow.of(replayDays, offset)
        put(xmltvId, get(xmltvId)?.plus(window) ?: window)
    }

    private fun shown(sourceId: String): Map<ShownChannel, Int> = queries.selectShown(sourceId).executeAsList()
        .map { ShownChannel(it.epg_source_id, it.xmltv_id) to replayDays(it.has_catchup != 0L, it.catchup_days) }.deepest()

    /** The days of replay of each channel of a guide, the most when several channels show it. */
    private fun List<Pair<ShownChannel, Int>>.deepest(): Map<ShownChannel, Int> =
        buildMap { this@deepest.forEach { (channel, days) -> put(channel, maxOf(days, get(channel) ?: 0)) } }

    /**
     * In a transaction. A link lost since the channels were read, with its source or its guide maybe, gives no match.
     * The channels are to be classified again, even those whose match stays: their programmes may be others.
     * The guides that now have more to show than [before] are due again, but the one being [imported].
     */
    private fun replace(sourceId: String, matched: List<Matched>, before: Map<ShownChannel, Int>? = null, imported: String? = null) {
        val linked = links.selectBySource(sourceId).executeAsList().map { it.epg_source_id }.toSet()
        val kept = matched.filter { it.match.guideId in linked }
        val had = before ?: shown(sourceId)
        queries.deleteBySource(sourceId)
        kept.forEach { (key, match) ->
            queries.insert(sourceId, key, match.guideId, match.xmltvId, match.method, match.score.toLong())
        }
        val chosen = corrections.of(sourceId).filter { (channel, guideChannel) -> corrections.apply(channel, guideChannel) }
        database.askClassification(sourceId)
        val found = kept.map { ShownChannel(it.match.guideId, it.match.xmltvId) to it.replayDays }
        val has = (found + chosen.map { (channel, it) -> ShownChannel(it.guideId, it.xmltvId) to (corrections.replayDaysOf(channel) ?: 0) }).deepest()
        has.filter { (channel, days) -> days > (had[channel] ?: -1) }.keys.map { it.guideId }.distinct()
            .filter { it != imported }.forEach { guides.expire(it) }
    }

    private operator fun Matched.component1() = channelKey

    private operator fun Matched.component2() = match
}
