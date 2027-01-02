package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.ProviderItem
import io.github.zimbrel.qorvel.core.overlay.isRefused
import io.github.zimbrel.qorvel.core.overlay.organizedItems
import io.github.zimbrel.qorvel.core.overlay.refusedFor
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.refresh.ComparedChannel
import io.github.zimbrel.qorvel.core.refresh.RenamedChannel
import io.github.zimbrel.qorvel.core.refresh.RenamedChannelFinder
import io.github.zimbrel.qorvel.core.refresh.SameChannelReason
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.settings.IS_LIST_PER_SOURCE
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * [gone], a channel or a group its source no longer has, is probably what it now gives as [new], for these [reasons]. For a group,
 * [SameChannelReason.STREAM] tells that most of its channels went there.
 */
data class RenameProposal(val gone: ProviderItem, val goneName: String, val new: ProviderItem, val newName: String, val reasons: Set<SameChannelReason>)

/**
 * What the sources lost and that someone organised, with what it probably became: to be proposed, never applied alone. Nothing organised
 * is nothing to take over, and a provider may rename thousands of channels.
 */
class RenameProposalStore(private val database: QorvelDatabase, vault: SecretVault, private val ioContext: CoroutineContext, private val isListPerSource: Boolean = IS_LIST_PER_SOURCE) {
    private val proposals = database.renameProposalQueries
    private val channels = database.channelQueries
    private val turnover = ChannelTurnover(database)
    private val renamed = RenamedChannelStore(database, vault, ioContext)
    private val finder by lazy { RenamedChannelFinder() }

    private class Found(val gone: ProviderItem, val new: ProviderItem, val pair: RenamedChannel)

    /**
     * Looks for those of the sources whose list changed since the last time. It may take a while: not while something plays. Stopped half
     * way, it starts again at the next call.
     */
    suspend fun computeDue(): Unit = withContext(ioContext) {
        for (source in database.sourceQueries.selectAll().executeAsList()) {
            val due = turnover.proposalsDue(source.id) ?: continue
            val found = find(source.id)
            database.transaction {
                // Another refresh overtook it: what it found is of the former list.
                if (turnover.proposalsDue(source.id) != due) return@transaction
                proposals.deleteBySource(source.id)
                found.filterNot { database.isRefused(it.gone, it.new) }.forEach {
                    val reasons = it.pair.reasons.joinToString(",") { reason -> reason.name }
                    proposals.insert(source.id, it.gone.encode(), it.new.encode(), it.pair.goneName, it.pair.newName, reasons, it.pair.score.toLong(), due)
                }
                turnover.proposalsFound(source.id)
            }
        }
    }

    private suspend fun find(sourceId: String): List<Found> {
        val (organized, groups, refused) = database.transactionWithResult {
            val moves = database.groupTurnoverQueries.selectBySource(sourceId).executeAsList().associateBy { it.key }
            // Those that are there were not renamed.
            val left = database.organizedItems(sourceId).filterTo(HashSet()) { item ->
                when (item) {
                    is Channel -> channels.selectOrder(sourceId, item.key).executeAsOneOrNull() == null
                    is ProviderGroup -> moves[item.key]?.gone_name != null
                }
            }
            Triple(left, moves, left.associateWith { database.refusedFor(it) }.filterValues { it.isNotEmpty() })
        }
        if (organized.isEmpty()) return emptyList()
        val areGroupsLost = organized.any { it is ProviderGroup }
        val pairs = if (areGroupsLost && groups.values.none { it.gone_name != null && it.moved_to == null } && organized.none { it is Channel }) emptyList() else renamed.find(sourceId, refused.keysOf<Channel>())
        val ofChannels = pairs.map { Found(Channel(sourceId, it.goneKey), Channel(sourceId, it.newKey), it) }
        val ofGroups = if (!areGroupsLost) emptyList() else renamedGroups(sourceId, groups, pairs, refused.keysOf<ProviderGroup>()).map { Found(ProviderGroup(sourceId, it.goneKey), ProviderGroup(sourceId, it.newKey), it) }
        return (ofChannels + ofGroups).filter { it.gone in organized }
    }

    /**
     * As for the channels, the group most of the channels of another one went to standing for a stream in common: the channels that kept
     * their key, or else those of [pairs], whose key comes from the name of the group.
     */
    private suspend fun renamedGroups(sourceId: String, moves: Map<String, Group_turnover>, pairs: List<RenamedChannel>, refused: Map<String, Set<String>>): List<RenamedChannel> {
        val names = database.providerGroupQueries.selectAdults(sourceId).executeAsList().associate { it.key to it.name }
        val groupOf = if (pairs.isEmpty()) emptyMap() else channels.selectGroupKeys(sourceId).executeAsList().associate { it.key to it.group_key }
        val byPairs = pairs.groupBy { groupOf[it.goneKey] }.mapValues { (_, its) ->
            its.mapNotNull { groupOf[it.newKey] }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.takeIf { it.value * 2 > its.size }?.key
        }
        return finder.find(
            gone = moves.values.mapNotNull { row -> row.gone_name?.let { ComparedChannel(row.key, it, stream = row.moved_to ?: byPairs[row.key]) } },
            new = moves.values.filter { it.gone_name == null }.mapNotNull { row -> names[row.key]?.let { ComparedChannel(row.key, it, stream = row.key) } },
            refused,
        )
    }

    private inline fun <reified T : ProviderItem> Map<ProviderItem, Set<ProviderItem>>.keysOf(): Map<String, Set<String>> =
        filterKeys { it is T }.entries.associate { (gone, others) -> gone.key to others.mapTo(HashSet()) { it.key } }

    /**
     * What there is to propose to profile [profileId], the surest first, then each time it changes. What is for adults for the [pass] of the
     * PIN alone, and never to a child: even the names are not to be read. Nor is anything of a source that is closed to a child.
     */
    fun follow(profileId: String, pass: PinPass? = null): Flow<List<RenameProposal>> = merge(
        proposals.selectAll().changes(),
        // What is organised, which may no longer be, then the sources, whose address may change.
        database.overlayFieldQueries.selectByRecord("").changes(),
        database.overlaySetQueries.selectElements("").changes(),
        database.sourceQueries.selectAll().changes(),
        // What is adult.
        database.effectiveListQueries.selectLists(profileId).changes(),
    ).conflate().map { shown(profileId, pass) }.distinctUntilChanged().flowOn(ioContext)

    private fun shown(profileId: String, pass: PinPass?): List<RenameProposal> = database.transactionWithResult {
        val showsAdults = database.showsAdults(profileId, pass)
        val organized = HashMap<String, Set<ProviderItem>>()
        val closed = database.closedSources(profileId, isListPerSource)
        proposals.selectAll().executeAsList().filter { it.source_id !in closed }.mapNotNull { row ->
            val gone = ListItem.decode(row.gone) as? ProviderItem ?: return@mapNotNull null
            val new = ListItem.decode(row.became) as? ProviderItem ?: return@mapNotNull null
            if (gone !in organized.getOrPut(row.source_id) { database.organizedItems(row.source_id) } || database.isOfFormerList(row.source_id)) return@mapNotNull null
            if (!showsAdults && (isAdult(gone) || isAdult(new))) return@mapNotNull null
            RenameProposal(gone, row.gone_name, new, row.new_name, row.reasons.split(",").mapNotNullTo(LinkedHashSet()) { name -> SameChannelReason.entries.firstOrNull { it.name == name } })
        }
    }

    /** One of which nothing is known is taken for one. */
    private fun isAdult(item: ProviderItem): Boolean = when (item) {
        is Channel -> proposals.selectIsAdultChannel(item.sourceId, item.key).executeAsOneOrNull() ?: true
        is ProviderGroup -> proposals.selectIsAdultGroup(source_id = item.sourceId, key = item.key).executeAsOne()
    }
}

/** The list in place was read with an address or secrets the source no longer has. */
private fun QorvelDatabase.isOfFormerList(sourceId: String): Boolean = channelQueries.selectIsFormer(sourceId).executeAsOneOrNull() == true

/** What [gone] is proposed as, null when it is not or no longer. In a transaction of the caller. */
internal fun QorvelDatabase.proposedFor(gone: ProviderItem): ProviderItem? =
    if (isOfFormerList(gone.sourceId)) null else renameProposalQueries.selectOne(gone.sourceId, gone.encode()).executeAsOneOrNull()?.let { ListItem.decode(it) as? ProviderItem }
