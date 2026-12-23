package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.classify.AdultDetector
import io.github.zimbrel.qorvel.core.classify.AdultDictionary
import io.github.zimbrel.qorvel.core.classify.ClassifyDictionaries
import io.github.zimbrel.qorvel.core.classify.ShownNames
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.ArrangedChannel
import io.github.zimbrel.qorvel.core.overlay.ArrangedList
import io.github.zimbrel.qorvel.core.overlay.Channel as ChannelItem
import io.github.zimbrel.qorvel.core.overlay.ChannelCorrections
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.DefaultPosition
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.DeliveredChannel
import io.github.zimbrel.qorvel.core.overlay.DeliveredSource
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.EffectiveGroup
import io.github.zimbrel.qorvel.core.overlay.EffectiveList
import io.github.zimbrel.qorvel.core.overlay.FractionalIndex
import io.github.zimbrel.qorvel.core.overlay.GROUP_VARIANTS
import io.github.zimbrel.qorvel.core.overlay.SIMPLE_NAMES
import io.github.zimbrel.qorvel.core.overlay.GroupCorrections
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.LOGO
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.ListOverlay
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.OrderPosition
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.OverlaySecrets
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.core.overlay.PersonalGroupState
import io.github.zimbrel.qorvel.core.overlay.PersonalList
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.core.overlay.VARIANT_ALONE
import io.github.zimbrel.qorvel.core.overlay.Variant
import io.github.zimbrel.qorvel.core.epg.variantLines
import io.github.zimbrel.qorvel.core.overlay.arrangeList
import io.github.zimbrel.qorvel.core.overlay.fieldsByRecord
import io.github.zimbrel.qorvel.core.overlay.positionsOf
import io.github.zimbrel.qorvel.core.overlay.toField
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.secret.decryptOrNull
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.ComparableTimeMark
import kotlin.time.TimeSource

/**
 * The channels of every source as each profile organises them, made once and kept for the screens to read as they are (tables
 * `effective_list`, `effective_group`, `effective_channel`, `effective_member`).
 *
 * Whatever a list is made from outdates it in its own transaction ([outdateLists]). [compute] writes another beside it, a batch at a
 * time, so that no other write waits for a whole list, then puts it in place: no read ever sees a part of one. Nothing is
 * put in place once what it was made from changed, and what a stopped run left goes at the next one.
 *
 * No list decrypts anything, [logoUrl] alone does: a source whose vault changed keeps its channels in the list until it is imported again.
 *
 * A list keeps the adult channels, whatever the profile: they are left out as it is read, unless the pass of its PIN is given. That of a
 * child's profile shows none.
 *
 * The qualities of a channel are one line ([arrangeList]); the line is adult when one of them is.
 *
 * A list in place that changes little is changed where it is, in one transaction: only the rows of what moved are written.
 *
 * One instance per database: [compute] runs alone.
 *
 * @param settings where the order the device plays the qualities in is kept ([usePlayOrder]).
 * @param inPlaceLimit the most rows a change written over the list in place may take, the time other writes wait for it; one that
 * takes more is written beside, a batch at a time. Negative for never.
 */
class EffectiveListStore(
    private val database: QorvelDatabase,
    private val vault: SecretVault,
    private val ioContext: CoroutineContext,
    adultWords: () -> AdultDictionary = { ClassifyDictionaries.bundled.adult },
    private val settings: DeviceSettingStore = DeviceSettingStore(database, Clock.System),
    private val inPlaceLimit: Int = BATCH,
) {
    private val adults by lazy { AdultDetector(adultWords()) }
    private val lists = database.effectiveListQueries
    private val channels = database.channelQueries
    private val sets = database.overlaySetQueries

    private val secrets = OverlaySecrets(database, vault, ioContext)
    private val alone = Mutex()

    /**
     * Makes the list of profile [profileId], unless the one in place still holds. False when something it is made from changed
     * meanwhile: the former list stays, and this is to be called again. What changes it time after time, as the classification of a
     * source, is better waited for.
     */
    suspend fun compute(profileId: String): Boolean = alone.withLock {
        withContext(ioContext) {
            purgeReplaced()
            // Only once: a write that changes nothing would still tell those who follow the lists, and have a run that fails tried without end.
            if (header(profileId) == null) lists.open(request = newRecordId(), profile_id = profileId)
            // A profile that is gone asks for nothing.
            val wanted = header(profileId) ?: return@withContext true
            if (wanted.made_for == wanted.request) return@withContext true
            traced(COMPUTE_SECTION) {
                // Read after the request: a change that comes in between gives another one.
                val arranged = traced(ARRANGE_SECTION) { arrangeList(deliveredSources(), overlayOf(profileId)) }
                currentCoroutineContext().ensureActive()
                val isInPlace = traced(WRITE_SECTION) {
                    wanted.list_id?.let { Patch(profileId, wanted.request, it).put(arranged) } ?: Writing(profileId, wanted.request).put(arranged)
                }
                purgeReplaced()
                isInPlace
            }
        }
    }

    /**
     * Makes the lists for a device that renders at [level]: the light one plays the heavy qualities of a channel last, hence another
     * one may come first in its line. Every list no longer holds when that changes.
     */
    suspend fun usePlayOrder(level: RenderLevel) = withContext(ioContext) {
        val order = if (level == RenderLevel.LIGHT) LIGHT_ORDER else FULL_ORDER
        database.transaction {
            if ((settings.get(PLAY_ORDER_KEY) ?: FULL_ORDER) != order) {
                settings.put(PLAY_ORDER_KEY, order)
                database.outdateLists()
            }
        }
    }

    /** The qualities of the line of [channel] in the list in place of profile [profileId], in the order they are played; empty for one alone. */
    suspend fun variantsOf(profileId: String, channel: ChannelItem): List<ChannelItem> = withContext(ioContext) {
        lists.selectLine(profileId, channel.sourceId, channel.key).executeAsList().map { ChannelItem(channel.sourceId, it) }
    }

    /** [variantsOf] for each of [channels], read a few hundred at a time: those alone are not in it. */
    suspend fun variantsOf(profileId: String, channels: Collection<ChannelItem>): Map<ChannelItem, List<ChannelItem>> = withContext(ioContext) {
        buildMap {
            channels.groupBy { it.sourceId }.forEach { (sourceId, ofSource) ->
                ofSource.map { it.key }.distinct().chunked(ChannelStore.KEYS_AT_ONCE).forEach { keys ->
                    lists.selectLines(profileId, sourceId, keys).executeAsList().groupBy({ it.channel_key }, { it.member_key }).forEach { (key, members) ->
                        put(ChannelItem(sourceId, key), members.map { ChannelItem(sourceId, it) })
                    }
                }
            }
        }
    }

    /** The list of profile [profileId] in [grouping], null until it is made for the first time; with its adult channels for the [pass] of its PIN. */
    suspend fun read(profileId: String, grouping: ListGrouping, pass: PinPass? = null): EffectiveList? = withContext(ioContext) {
        val readAt = TimeSource.Monotonic.markNow()
        database.transactionWithResult {
            val header = header(profileId)
            if (header?.list_id == null) null else read(profileId, listOf(grouping), header.isCurrent(), readAt, shownOf(profileId), database.showsAdults(profileId, pass)).getValue(grouping)
        }
    }

    /**
     * The list of profile [profileId] in every grouping, read in one go: at once, null until it is made for the first time, then
     * each time another one is put in place, or a name or a logo is corrected. What changes neither says nothing, a ranking for one.
     * With its adult channels for the [pass] of its PIN.
     */
    fun follow(profileId: String, pass: PinPass? = null): Flow<Map<ListGrouping, EffectiveList>?> = flow {
        // The request the list in place answers: another one each time it is put in place, or changed where it is.
        var last: Pair<String?, Shown>? = null
        // Both wake for each write to their tables, whoever it is for: what it changed is looked at first.
        merge(lists.selectByProfile(profileId).changes(), database.overlayFieldQueries.selectByRecord("").changes()).conflate().collect {
            val readAt = TimeSource.Monotonic.markNow()
            val (seen, read) = database.transactionWithResult {
                val header = header(profileId)
                val seen = header?.made_for to shownOf(profileId)
                seen to if (seen == last || header?.list_id == null) null else traced(READ_SECTION) {
                    read(profileId, ListGrouping.entries, header.isCurrent(), readAt, seen.second, database.showsAdults(profileId, pass))
                }
            }
            if (seen == last || (seen.first == null && last != null && last?.first == null)) return@collect
            last = seen
            emit(read)
        }
    }.flowOn(ioContext)

    /**
     * What profile [profileId] hid, as it is listed: the channels, the groups, the countries, the themes, each in the order they were hidden.
     * The hidden qualities of one channel are listed once, by the best one, while the profile shows them as one line.
     */
    suspend fun hidden(profileId: String): List<ListItem> = withContext(ioContext) { hiddenListed(profileId).first }

    /** What showing [item] again shows, as [hidden] lists it: the qualities of its channel that are hidden, or [item] alone. */
    suspend fun hiddenWith(profileId: String, item: ListItem): List<ListItem> = withContext(ioContext) {
        hiddenListed(profileId).second[item] ?: listOf(item)
    }

    /** [hidden], with the qualities each channel listed stands for when there are several. */
    private fun hiddenListed(profileId: String): Pair<List<ListItem>, Map<ListItem, List<ChannelItem>>> {
        val all = additions(OverlayRecord.Hidden(profileId))
        val lines = hiddenLines(profileId, all.keys)
        val others = lines.values.flatMapTo(HashSet()) { it.drop(1) }
        val listed = all.entries.filter { it.key !in others }
            .sortedWith(compareBy<Map.Entry<ListItem, Hlc?>> { it.key.kind() }.thenBy(nullsFirst()) { it.value }).map { it.key }
        return listed to lines
    }

    /** The lines the hidden channels among [items] would make, by the best quality of each, as [arrangeList] makes them of those that show. */
    private fun hiddenLines(profileId: String, items: Collection<ListItem>): Map<ListItem, List<ChannelItem>> {
        val fields = database.overlayFieldQueries
        val isGrouped = fields.selectField(OverlayRecord.Layout(profileId).encode(), GROUP_VARIANTS).executeAsOneOrNull()?.toField()?.value != OverlayValue.Integer(0)
        if (!isGrouped) return emptyMap()
        val read = items.filterIsInstance<ChannelItem>().mapNotNull { channel ->
            val isAlone = fields.selectField(OverlayRecord.ChannelMeta(channel).encode(), VARIANT_ALONE).executeAsOneOrNull()?.toField()?.value == OverlayValue.Integer(1)
            if (isAlone) null else channels.selectByKey(channel.sourceId, channel.key).executeAsOneOrNull()?.let { channel to it }
        }
        return variantLines(read, { (channel, row) -> row.variant_key?.let { "${channel.sourceId} $it" } }, { it.second.tvg_id }).associate { line ->
            val played = line.sortedWith(compareBy({ it.second.variant_rank }, { it.second.sort_order })).map { it.first }
            played.first() to played
        }
    }

    /**
     * [hidden] with what there is to say of each, then each time it changes: at once, the list following once it is made again. The adult
     * channels and groups for the [pass] of the PIN alone: even their names are not to be read.
     */
    fun followHidden(profileId: String, pass: PinPass? = null): Flow<List<HiddenItem>> = merge(
        sets.selectAdditions(OverlayRecord.Hidden(profileId).encode()).changes(),
        // Their names: those the user gives, then those of an import. That one dates its source, even when it only deletes what went long ago.
        database.overlayFieldQueries.selectByRecord("").changes(),
        database.sourceQueries.selectAll().changes(),
        // What is adult: other words to tell it by have the lists made again.
        lists.selectByProfile(profileId).changes(),
    ).conflate().map { hiddenListed(profileId).let { (items, lines) -> described(items, lines, profileId, pass) } }.distinctUntilChanged().flowOn(ioContext)

    private fun described(items: List<ListItem>, lines: Map<ListItem, List<ChannelItem>>, profileId: String, pass: PinPass?): List<HiddenItem> = if (items.isEmpty()) emptyList() else database.transactionWithResult {
        val corrections = corrections()
        val ofProvider = items.filterIsInstance<ProviderGroup>().mapTo(HashSet()) { it.sourceId }
            .flatMap { id -> database.providerGroupQueries.selectAdults(id).executeAsList().map { ProviderGroup(id, it.key) to it } }.toMap()
        val showsAdults = database.showsAdults(profileId, pass)
        val simplifies = simplifiesNames(profileId)
        // A source whose list was dropped, to be read again, says nothing of its channels.
        val hasList = HashMap<String, Boolean>()
        items.mapNotNull { item ->
            when (item) {
                is ChannelItem -> {
                    val corrected = corrections.channels[item]
                    val last = channels.selectLastKnown(item.sourceId, item.key).executeAsOneOrNull()
                    val isGone = last == null && hasList.getOrPut(item.sourceId) { channels.selectAnyKey(item.sourceId).executeAsOneOrNull() != null }
                    val qualities = lines[item]
                    val lastName = last?.let { if (simplifies) it.shown_name ?: it.name else it.name }
                    HiddenItem(item, corrected?.name ?: lastName ?: corrected?.deliveredName, isGone, qualities?.size ?: 1)
                        .takeIf { showsAdults || !(last?.is_adult ?: adults.isAdult(corrected?.deliveredName)) && qualities.orEmpty().none { isAdult(it) } }
                }
                is ProviderGroup -> {
                    val corrected = corrections.groups[item]
                    val known = ofProvider[item]
                    HiddenItem(item, corrected?.name ?: known?.name ?: corrected?.deliveredName)
                        .takeIf { showsAdults || !(known?.let { it.adult_found != 0L } ?: adults.isAdult(corrected?.deliveredName)) }
                }
                else -> HiddenItem(item)
            }
        }
    }

    /**
     * Where profile [profileId] has [item] in [container], as a key of [FractionalIndex]: the position it was given, or
     * the one it has by default. One made between those of two neighbours takes an item there. What was given stays as long as it is
     * not taken back, even for an item that left; otherwise null for a channel that is gone, for one that is not in the set
     * [container] stands for, and for a group of which the list in place shows no channel.
     */
    suspend fun positionOf(profileId: String, container: OrderContainer, item: ListItem): String? = withContext(ioContext) {
        val given = database.overlayFieldQueries.selectField(OverlayRecord.Order(profileId, container).encode(), item.encode())
            .executeAsOneOrNull()?.toField()?.let { positionsOf(mapOf(it.field to it))[item] }
        given?.key ?: when {
            container == OrderContainer.Groups -> lists.selectGroups(profileId).executeAsList().firstOrNull { it.key == item.encode() }?.default_place
            item is ChannelItem -> defaultPosition(profileId, container, item)
            else -> null
        }
    }

    /**
     * What to write for [item] to come between [after] and [before] in [container], null at its ends: its position, and those of the next ones when they leave no
     * room for it, which is rare. Null when one of the two is no longer there, or when they are the other way round.
     */
    suspend fun placesBetween(profileId: String, container: OrderContainer, item: ListItem, after: ListItem?, before: ListItem?): Map<ListItem, String>? =
        placesBetween(profileId, container, listOf(item), after, before)

    /** [placesBetween] for [items], which come one after the other in their order, wherever they were. */
    suspend fun placesBetween(profileId: String, container: OrderContainer, items: List<ListItem>, after: ListItem?, before: ListItem?): Map<ListItem, String>? =
        withContext(ioContext) {
            require(items.isNotEmpty()) { "Nothing to place" }
            val low = after?.let { positionOf(profileId, container, it) ?: return@withContext null }
            val high = before?.let { positionOf(profileId, container, it) ?: return@withContext null }
            // Those after the place are read only when it leaves no room.
            val isCrowded = low != null && high != null && high <= low
            val moved = items.toSet()
            val next = if (isCrowded) itemsOf(profileId, container, before).dropWhile { it != before }.filter { it !in moved } else emptyList()
            val places = if (isCrowded) positionsOf(profileId, container, next) else emptyMap()
            val keys = FractionalIndex.placesAfter(low, items.size) { rank -> if (rank == 0) high else next.getOrNull(rank)?.let(places::get) } ?: return@withContext null
            // Those in the way, before first: one keeps its position when it leaves the list, where nothing tells what comes after it.
            val pushed = keys.size - items.size
            if (pushed > 0 && next.size < pushed) return@withContext null
            buildMap {
                items.zip(keys).forEach { (item, key) -> put(item, key) }
                for (rank in 0..<pushed) put(next[rank], keys[items.size + rank])
            }
        }

    /** Where profile [profileId] has each of [items] in [container], as [positionOf] says, read at once; those that have none are left out. */
    suspend fun positionsOf(profileId: String, container: OrderContainer, items: Collection<ListItem>): Map<ListItem, String> = withContext(ioContext) {
        database.transactionWithResult {
            val given = positionsOf(database.overlayFieldQueries.selectByRecord(OverlayRecord.Order(profileId, container).encode()).executeAsList().associate { it.field_ to it.toField() })
            val set = when (container) {
                OrderContainer.Favourites -> OverlayRecord.Favourites(profileId)
                is PersonalGroup -> OverlayRecord.PersonalGroupMeta(profileId, container)
                else -> null
            }
            val added = set?.let(::additions)
            buildMap {
                items.forEach { item ->
                    val position = given[item]?.key ?: (item as? ChannelItem)?.let { channel ->
                        if (added == null) defaultPosition(profileId, container, channel) else if (channel in added) deliveryOf(channel)?.let { DefaultPosition.added(added[channel], it) } else null
                    }
                    position?.let { put(item, it) }
                }
            }
        }
    }

    /** What the list in place has in [container], in its order, what does not show included; in [OrderContainer.Groups], the groups that move among themselves, [sample] being one. */
    private fun itemsOf(profileId: String, container: OrderContainer, sample: ListItem?): List<ListItem> {
        val grouping = when (val it = if (container == OrderContainer.Groups) sample else container) {
            is Country -> ListGrouping.COUNTRY
            is Theme -> ListGrouping.THEME
            is CountryTheme -> ListGrouping.COUNTRY_THEME
            else -> ListGrouping.PROVIDER.also { _ -> check(it != null) }
        }
        return database.transactionWithResult {
            val groups = read(profileId, listOf(grouping), isCurrent = true, TimeSource.Monotonic.markNow(), shownOf(profileId), showsAdults = true).getValue(grouping).groups
            if (container != OrderContainer.Groups) {
                groups.firstOrNull { it.container == container }?.channels.orEmpty()
            } else {
                groups.mapNotNull { it.container as? ListItem }.filter { (it as? CountryTheme)?.country == (sample as? CountryTheme)?.country }
            }
        }
    }

    /**
     * The address of the logo of [channel]: the one the user gave, or the provider's; null also when it no longer decrypts. It may
     * hold credentials.
     */
    suspend fun logoUrl(channel: ChannelItem): String? = withContext(ioContext) {
        val given = database.overlayFieldQueries.selectField(OverlayRecord.ChannelMeta(channel).encode(), LOGO).executeAsOneOrNull()?.toField()
        given?.let { ChannelCorrections.of(secrets.open(mapOf(LOGO to it))).logoUrl }
            ?: channels.selectLogo(channel.sourceId, channel.key).executeAsOneOrNull()?.logo_cipher?.let { vault.decryptOrNull(it) }
    }

    /** [channel] as its provider has it, for a gesture to keep; null once it is gone. */
    suspend fun delivered(channel: ChannelItem): Delivered<ChannelItem>? = withContext(ioContext) {
        channels.selectByKey(channel.sourceId, channel.key).executeAsOneOrNull()?.let { row ->
            val logo = row.logo_cipher?.let { vault.decryptOrNull(it) }
            Delivered(channel, row.name, logo, isLogoKnown = row.logo_cipher == null || logo != null)
        }
    }

    /** [delivered] for each of [channels] still delivered, read a few hundred at a time. */
    suspend fun delivered(channels: Collection<ChannelItem>): Map<ChannelItem, Delivered<ChannelItem>> = withContext(ioContext) {
        buildMap {
            channels.groupBy { it.sourceId }.forEach { (sourceId, ofSource) ->
                ofSource.map { it.key }.distinct().chunked(ChannelStore.KEYS_AT_ONCE).forEach { keys ->
                    this@EffectiveListStore.channels.selectByKeys(sourceId, keys).executeAsList().forEach { row ->
                        val logo = row.logo_cipher?.let { vault.decryptOrNull(it) }
                        put(ChannelItem(sourceId, row.key), Delivered(ChannelItem(sourceId, row.key), row.name, logo, isLogoKnown = row.logo_cipher == null || logo != null))
                    }
                }
            }
        }
    }

    /** [group] likewise. */
    suspend fun delivered(group: ProviderGroup): Delivered<ProviderGroup>? = withContext(ioContext) {
        database.providerGroupQueries.selectBySource(group.sourceId).executeAsList().firstOrNull { it.key == group.key }?.let { Delivered(group, it.name) }
    }

    /** Where the country and the theme of each channel come from, whoever may see it: the choices of the user first, as in [arrangeList]. */
    suspend fun origins(): Map<ChannelItem, ChannelOrigins> = withContext(ioContext) {
        // The same few come back on every channel.
        val shared = HashMap<ChannelOrigins, ChannelOrigins>()
        val origins = HashMap<ChannelItem, ChannelOrigins>()
        val corrections = database.transactionWithResult { corrections() }
        // The channels are read whole, which takes long with long lists: outside a transaction, which nothing could write during.
        database.sourceQueries.selectAll().executeAsList().forEach { source ->
            channels.selectOrigins(source.id) { key, group, country, theme ->
                val channel = ChannelItem(source.id, key)
                val ofChannel = corrections.channels[channel]
                val ofGroup = corrections.groups[ProviderGroup(source.id, group.orEmpty())]
                val its = ChannelOrigins(chosen(ofChannel?.country, ofGroup?.country) ?: country.asPlaceOrigin(), chosen(ofChannel?.theme, ofGroup?.theme) ?: theme.asPlaceOrigin())
                origins[channel] = shared.getOrPut(its) { its }
            }.executeAsList()
        }
        origins
    }

    /** By itself or by its group, as the lists tell it. */
    private fun isAdult(channel: ChannelItem): Boolean = channels.selectLastKnown(channel.sourceId, channel.key).executeAsOneOrNull()?.is_adult == true

    /** An empty code corrects nothing. */
    private fun chosen(forChannel: String?, forGroup: String?): PlaceOrigin? = when {
        !forChannel.isNullOrEmpty() -> PlaceOrigin.CHOSEN
        !forGroup.isNullOrEmpty() -> PlaceOrigin.CHOSEN_FOR_GROUP
        else -> null
    }

    private fun header(profileId: String): Effective_list? = lists.selectByProfile(profileId).executeAsOneOrNull()

    /** Deletes the rows of every list that is not in place: replaced, or begun by a run that stopped. */
    private fun purgeReplaced() {
        val inPlace = database.profileQueries.selectAll().executeAsList().mapNotNull { header(it.id)?.list_id }.toSet()
        (lists.selectListIds().executeAsList() - inPlace).forEach { listId ->
            // Each by itself, so that other writes come in between; the groups, which tell of the list, last.
            lists.deleteChannels(listId)
            lists.deleteMembers(listId)
            lists.deleteVariants(listId)
            lists.deleteGroups(listId)
        }
    }

    /** One new list of [profileId], written as long as [request] is the last one. */
    private inner class Writing(private val profileId: String, private val request: String) {
        private val listId = Random.nextLong()

        suspend fun put(list: ArrangedList): Boolean = put(list.groups) { position, group ->
            lists.insertGroup(listId, group.id.toLong(), group.grouping, position.toLong(), group.container.encode(), group.defaultPlace)
        } && put(
            list.members.flatMap { (group, channels) -> channels.mapIndexed { rank, it -> Triple(group, rank, it.channel) } },
        ) { _, (group, rank, channel) ->
            lists.insertMember(listId, group.toLong(), rank.toLong(), channel.sourceId, channel.key)
        } && put(list.channels) { _, it ->
            insertChannel(listId, it.row { group -> group.toLong() })
        } && put(list.variants.flatMap { (line, qualities) -> qualities.mapIndexed { rank, it -> Triple(line, rank, it) } }) { _, (line, rank, quality) ->
            lists.insertVariant(listId, line.sourceId, line.key, rank.toLong(), quality.key)
        } && ifWanted { lists.putInPlace(listId, profileId) }

        private suspend fun <T> put(rows: List<T>, insert: (Int, T) -> Unit): Boolean {
            for (from in rows.indices step BATCH) {
                currentCoroutineContext().ensureActive()
                val isWritten = ifWanted { for (index in from until minOf(from + BATCH, rows.size)) insert(index, rows[index]) }
                if (!isWritten) return false
            }
            return true
        }

        private fun ifWanted(write: () -> Unit): Boolean = database.transactionWithResult {
            (header(profileId)?.request == request).also { if (it) write() }
        }
    }

    /**
     * What changed between [list] and the list in place [listId] of [profileId], written over it in one transaction as long as [request] is the
     * last one: the rows of the groups, the channels, the members and the lines that differ, and no other.
     */
    private inner class Patch(private val profileId: String, private val request: String, private val listId: Long) {
        private val groupsIn = ArrayList<SelectGroupRows>()
        private val groupsOut = ArrayList<Long>()
        private val channelsIn = ArrayList<SelectChannelRows>()
        private val channelsOut = ArrayList<SelectChannelRows>()
        private val membersIn = HashMap<Long, List<ChannelItem>>()
        private val membersOut = ArrayList<Long>()
        private val linesIn = HashMap<ChannelItem, List<String>>()
        private val linesOut = ArrayList<ChannelItem>()
        private var rows = 0

        /** Null when it would take more than [inPlaceLimit] rows, or when the groups of [list] cannot be told from each other. */
        fun put(list: ArrangedList): Boolean? {
            if (inPlaceLimit < 0) return null
            val groups = lists.selectGroupRows(listId).executeAsList()
            val ids = idsOf(list, groups) ?: return null
            if (!compareGroups(list, ids, groups) || !compareChannels(list, ids) || !compareMembers(list, ids) || !compareLines(list)) return null
            return database.transactionWithResult {
                val header = header(profileId)
                if (header?.request != request || header.list_id != listId) return@transactionWithResult false
                groupsOut.forEach { lists.deleteGroup(listId, it) }
                groupsIn.forEach { lists.insertGroup(listId, it.id, it.grouping, it.position, it.key, it.default_place) }
                channelsOut.forEach { lists.deleteChannel(listId, it.source_id, it.channel_key) }
                channelsIn.forEach { insertChannel(listId, it) }
                membersOut.forEach { lists.deleteMembersOf(listId, it) }
                membersIn.forEach { (group, channels) ->
                    channels.forEachIndexed { rank, it -> lists.insertMember(listId, group, rank.toLong(), it.sourceId, it.key) }
                }
                linesOut.forEach { lists.deleteLine(listId, it.sourceId, it.key) }
                linesIn.forEach { (line, qualities) -> qualities.forEachIndexed { rank, it -> lists.insertVariant(listId, line.sourceId, line.key, rank.toLong(), it) } }
                lists.putInPlace(listId, profileId)
                true
            }
        }

        /** The number the list in place has for each group of [list], by [ArrangedGroup.id]; a new one has the next free number. */
        private fun idsOf(list: ArrangedList, before: List<SelectGroupRows>): LongArray? {
            val known = HashMap<Pair<ListGrouping?, String>, Long>()
            var next = 0L
            before.forEach {
                known[it.grouping to it.key] = it.id
                next = maxOf(next, it.id + 1)
            }
            val ids = LongArray(list.groups.size)
            val seen = HashSet<Pair<ListGrouping?, String>>()
            list.groups.forEach { group ->
                val key = group.grouping to group.container.encode()
                if (!seen.add(key) || group.id !in ids.indices) return null
                ids[group.id] = known[key] ?: next++
            }
            return ids
        }

        private fun counted(written: Int): Boolean {
            rows += written
            return rows <= inPlaceLimit
        }

        private fun compareGroups(list: ArrangedList, ids: LongArray, rows: List<SelectGroupRows>): Boolean {
            val before = rows.associateByTo(HashMap()) { it.id }
            list.groups.forEachIndexed { position, group ->
                val row = SelectGroupRows(ids[group.id], group.grouping, position.toLong(), group.container.encode(), group.defaultPlace)
                val was = before.remove(row.id)
                if (was != row) {
                    if (was != null) groupsOut += row.id
                    groupsIn += row
                }
            }
            groupsOut += before.keys
            return counted(groupsIn.size + groupsOut.size)
        }

        private fun compareChannels(list: ArrangedList, ids: LongArray): Boolean {
            val before = HashMap<ChannelItem, SelectChannelRows>()
            lists.selectChannelRows(listId).executeAsList().forEach { before[ChannelItem(it.source_id, it.channel_key)] = it }
            for (channel in list.channels) {
                val row = channel.row { ids[it] }
                val was = before.remove(channel.channel)
                if (was != row) {
                    if (was != null) channelsOut += was
                    channelsIn += row
                    if (!counted(if (was == null) 1 else 2)) return false
                }
            }
            channelsOut += before.values
            return counted(before.size)
        }

        private fun compareMembers(list: ArrangedList, ids: LongArray): Boolean {
            val before = lists.selectMemberRows(listId).executeAsList().groupByTo(HashMap(), { it.group_id }, { ChannelItem(it.source_id, it.channel_key) })
            list.members.forEach { (group, channels) ->
                val id = ids[group]
                val now = channels.map { it.channel }
                val was = before.remove(id)
                if (was != now) {
                    if (was != null) membersOut += id
                    membersIn[id] = now
                    if (!counted(now.size + was.orEmpty().size)) return false
                }
            }
            membersOut += before.keys
            return counted(before.values.sumOf { it.size })
        }

        private fun compareLines(list: ArrangedList): Boolean {
            val before = lists.selectVariantRows(listId).executeAsList().groupByTo(HashMap(), { ChannelItem(it.source_id, it.channel_key) }, { it.member_key })
            list.variants.forEach { (line, qualities) ->
                val now = qualities.map { it.key }
                val was = before.remove(line)
                if (was != now) {
                    if (was != null) linesOut += line
                    linesIn[line] = now
                    if (!counted(now.size + was.orEmpty().size)) return false
                }
            }
            linesOut += before.keys
            return counted(before.values.sumOf { it.size })
        }
    }

    /** The row of a channel in the list, its groups numbered by [id]. */
    private fun ArrangedChannel.row(id: (Int) -> Long): SelectChannelRows {
        fun group(grouping: ListGrouping) = id(groups[grouping.ordinal])
        fun rank(grouping: ListGrouping) = ranks[grouping.ordinal].toLong()
        return SelectChannelRows(
            channel.sourceId, channel.key,
            group(ListGrouping.PROVIDER), rank(ListGrouping.PROVIDER), group(ListGrouping.COUNTRY), rank(ListGrouping.COUNTRY),
            group(ListGrouping.THEME), rank(ListGrouping.THEME), group(ListGrouping.COUNTRY_THEME), rank(ListGrouping.COUNTRY_THEME),
        )
    }

    private fun insertChannel(listId: Long, row: SelectChannelRows) = lists.insertChannel(
        listId, row.source_id, row.channel_key, row.provider_group, row.provider_position, row.country_group, row.country_position,
        row.theme_group, row.theme_position, row.country_theme_group, row.country_theme_position,
    )

    private suspend fun deliveredSources(): List<DeliveredSource> {
        // The same few texts come back on every channel.
        val texts = HashMap<String, String>()
        fun String.shared() = texts.getOrPut(this) { this }
        return database.sourceQueries.selectAll().executeAsList().map { source ->
            currentCoroutineContext().ensureActive()
            DeliveredSource(
                source.id, source.created_at,
                groups = database.providerGroupQueries.selectBySource(source.id).executeAsList().associate { it.key to it.sort_order },
                channels = channels.selectToList(source.id) { key, group, order, country, theme, tvgId, variantKey, variantRank ->
                    DeliveredChannel(key, group?.shared(), order, country?.shared(), theme?.shared(), tvgId, variantKey, variantRank.toInt())
                }.executeAsList(),
            )
        }
    }

    private fun overlayOf(profileId: String): ListOverlay {
        val corrections = corrections()
        return ListOverlay(
            corrections.channels,
            corrections.groups,
            hidden = additions(OverlayRecord.Hidden(profileId)).keys,
            favourites = additions(OverlayRecord.Favourites(profileId)).ofChannels(),
            personalGroups = personalGroups(profileId).map { (group, state) ->
                PersonalList(group, state, additions(OverlayRecord.PersonalGroupMeta(profileId, group)).ofChannels())
            },
            positions = buildMap<OrderContainer, Map<ListItem, OrderPosition>> {
                database.fieldsByRecord(OverlayRecord.ordersPrefix(profileId)).forEach { (record, fields) ->
                    if (record is OverlayRecord.Order) positionsOf(fields).takeIf { it.isNotEmpty() }?.let { put(record.container, it) }
                }
            },
            groupsVariants = database.overlayFieldQueries.selectField(OverlayRecord.Layout(profileId).encode(), GROUP_VARIANTS).executeAsOneOrNull()
                ?.toField()?.value != OverlayValue.Integer(0),
            alone = corrections.channels.filterValues { it.isAlone }.keys,
            isLight = settings.get(PLAY_ORDER_KEY) == LIGHT_ORDER,
        )
    }

    private fun Effective_list.isCurrent() = made_for == request

    /** What is read along with a list, and changes without another one being made. The [logos] stay encrypted, only to be compared. */
    private data class Shown(
        val names: Map<ChannelItem, String>,
        val logos: Map<ChannelItem, OverlayValue>,
        val groupNames: Map<OrderContainer, String>,
        val alone: Set<ChannelItem> = emptySet(),
        /** Whether the names shown are those without country prefix nor quality marks, rather than those delivered. */
        val simplifiesNames: Boolean = true,
    ) {
        /** The address of a logo may hold credentials. */
        override fun toString() = "Shown(${names.size} names, ${logos.size} logos, ${groupNames.size} names of groups)"
    }

    private fun shownOf(profileId: String): Shown {
        val corrections = corrections()
        return Shown(
            names = corrections.channels.mapNotNull { (channel, it) -> it.name?.let { channel to it } }.toMap(),
            logos = corrections.logos,
            groupNames = buildMap {
                personalGroups(profileId).forEach { (group, state) -> put(group, state.name) }
                corrections.groups.forEach { (group, correction) -> correction.name?.let { put(group, it) } }
            },
            alone = corrections.channels.filterValues { it.isAlone }.keys,
            simplifiesNames = simplifiesNames(profileId),
        )
    }

    private fun simplifiesNames(profileId: String): Boolean =
        database.overlayFieldQueries.selectField(OverlayRecord.Layout(profileId).encode(), SIMPLE_NAMES).executeAsOneOrNull()?.toField()?.value != OverlayValue.Integer(0)

    /** [logos] are apart, encrypted: [channels] know none. */
    private class Corrections(
        val channels: Map<ChannelItem, ChannelCorrections>,
        val groups: Map<ProviderGroup, GroupCorrections>,
        val logos: Map<ChannelItem, OverlayValue>,
    )

    private fun corrections(): Corrections {
        val ofChannels = HashMap<ChannelItem, ChannelCorrections>()
        val ofGroups = HashMap<ProviderGroup, GroupCorrections>()
        val logos = HashMap<ChannelItem, OverlayValue>()
        OverlayRecord.CORRECTIONS_PREFIXES.flatMap { database.fieldsByRecord(it).entries }.forEach { (record, fields) ->
            when (record) {
                is OverlayRecord.ChannelMeta -> {
                    ofChannels[record.channel] = ChannelCorrections.of(fields)
                    fields[LOGO]?.value?.takeIf { it != OverlayValue.Cleared }?.let { logos[record.channel] = it }
                }
                is OverlayRecord.GroupMeta -> ofGroups[record.group] = GroupCorrections.of(fields)
                else -> Unit
            }
        }
        return Corrections(ofChannels, ofGroups, logos)
    }

    private fun personalGroups(profileId: String): Map<PersonalGroup, PersonalGroupState> = buildMap {
        database.fieldsByRecord(OverlayRecord.groupsPrefix(profileId)).forEach { (record, fields) ->
            if (record is OverlayRecord.PersonalGroupMeta) PersonalGroupState.of(fields)?.let { put(record.group, it) }
        }
    }

    /** The items of a set, each with its oldest addition that stands: one added twice stays where it was. */
    private fun additions(record: OverlayRecord): Map<ListItem, Hlc?> = buildMap {
        sets.selectAdditions(record.encode()).executeAsList().forEach { (element, tag) ->
            val item = ListItem.decode(element) ?: return@forEach
            val at = Hlc.decode(tag)
            val known = get(item)
            if (known == null || (at != null && at < known)) put(item, at)
        }
    }

    private fun Map<ListItem, Hlc?>.ofChannels(): Map<ChannelItem, Hlc?> =
        buildMap { this@ofChannels.forEach { (item, at) -> if (item is ChannelItem) put(item, at) } }

    /** Where [channel] comes in what the providers deliver, null once it is gone. */
    private fun deliveryOf(channel: ChannelItem): String? {
        val source = database.sourceQueries.selectById(channel.sourceId).executeAsOneOrNull() ?: return null
        val order = channels.selectOrder(channel.sourceId, channel.key).executeAsOneOrNull() ?: return null
        return DefaultPosition.delivery(source.created_at, order)
    }

    private fun defaultPosition(profileId: String, container: OrderContainer, channel: ChannelItem): String? {
        val delivery = deliveryOf(channel) ?: return null
        val set = when (container) {
            OrderContainer.Favourites -> OverlayRecord.Favourites(profileId)
            is PersonalGroup -> OverlayRecord.PersonalGroupMeta(profileId, container)
            else -> return DefaultPosition.channel(delivery)
        }
        val additions = additions(set)
        return if (channel in additions) DefaultPosition.added(additions[channel], delivery) else null
    }

    /** A channel with its group and its rank in each grouping, in the order of [ListGrouping]. */
    private class Row(val channel: ChannelItem, val groups: LongArray, val ranks: LongArray)

    private fun read(
        profileId: String,
        groupings: List<ListGrouping>,
        isCurrent: Boolean,
        readAt: ComparableTimeMark,
        shown: Shown,
        showsAdults: Boolean,
    ): Map<ListGrouping, EffectiveList> {
        val groups = lists.selectGroups(profileId).executeAsList().mapNotNull { row -> OrderContainer.decode(row.key)?.let { row to it } }
        val places = groups.mapNotNull { (row, container) -> (container as? CountryTheme)?.let { row.id to it } }.toMap()
        val channels = LinkedHashMap<ChannelItem, EffectiveChannel>()
        val sourceIds = HashMap<String, String>()
        // Those whose name is not the user's, with what tells two of the same name apart.
        val named = HashMap<ChannelItem, Delivery>()
        val rows = lists.selectChannels(profileId, if (showsAdults) 1L else 0L) {
                source, key, provider, inProvider, country, inCountry, theme, inTheme, both, inBoth, name, shownName, quality, number, order, catchup, days ->
            val channel = ChannelItem(sourceIds.getOrPut(source) { source }, key)
            val given = shown.names[channel]
            if (given == null && shown.simplifiesNames) named[channel] = Delivery(name, quality)
            val listed = given ?: shown.nameOf(name, shownName)
            channels[channel] = EffectiveChannel(
                listed, (number ?: (order + 1)).toInt(), places[both] ?: CountryTheme(null, null), catchup != 0L, days?.toInt(),
                isProviderNumber = number != null, isAlone = channel in shown.alone, deliveredName = name.takeIf { it != listed },
            )
            Row(channel, longArrayOf(provider, country, theme, both), longArrayOf(inProvider, inCountry, inTheme, inBoth))
        }.executeAsList().let { read -> withVariants(profileId, read, channels, shown, showsAdults) }
        if (named.isNotEmpty()) partSameNames(rows, channels, named)
        val ofUser = lists.selectMembers(profileId).executeAsList().groupBy({ it.group_id }, { ChannelItem(it.source_id, it.channel_key) })
            .mapValues { (_, members) -> members.filter { it in channels } }
        val names = names(shown, if (ListGrouping.PROVIDER in groupings) sourceIds.keys else emptySet())
        return groupings.associateWith { grouping ->
            val ofGroups = rows.groupBy { it.groups[grouping.ordinal] }
            EffectiveList(
                groups.filter { (row, _) -> row.grouping == null || row.grouping == grouping }.mapNotNull { (row, container) ->
                    val ofGroup = if (row.grouping == null) {
                        ofUser[row.id].orEmpty()
                    } else {
                        ofGroups[row.id].orEmpty().filter { it.ranks[grouping.ordinal] >= 0 }.sortedBy { it.ranks[grouping.ordinal] }.map { it.channel }
                    }
                    // Emptied since the list was made, as what it never had.
                    if (ofGroup.isEmpty() && container !is PersonalGroup) null else EffectiveGroup(container, names[container], ofGroup)
                },
                channels,
                isCurrent,
                readAt,
            )
        }
    }

    /**
     * Gives the lines of [rows] their qualities, those that went left out, and leaves out the lines one of whose qualities is adult
     * unless [showsAdults].
     */
    private fun withVariants(profileId: String, rows: List<Row>, channels: MutableMap<ChannelItem, EffectiveChannel>, shown: Shown, showsAdults: Boolean): List<Row> {
        val adult = HashSet<ChannelItem>()
        var line: ChannelItem? = null
        val qualities = ArrayList<Variant>()
        var guideFrom: ChannelItem? = null
        fun close() {
            val its = line?.let(channels::get)
            if (its != null && line !in adult && qualities.size > 1) {
                channels[line!!] = its.copy(variants = qualities.toList(), guideFrom = guideFrom.takeIf { qualities.first().channel != it })
            }
            qualities.clear()
            guideFrom = null
        }
        lists.selectVariants(profileId).executeAsList().forEach { row ->
            if (line?.sourceId != row.source_id || line?.key != row.channel_key) {
                close()
                line = ChannelItem(row.source_id, row.channel_key)
            }
            val quality = ChannelItem(row.source_id, row.member_key)
            if (row.is_adult && !showsAdults) adult += line!!
            if (row.has_guide && guideFrom == null) guideFrom = quality
            qualities += Variant(quality, shown.names[quality] ?: shown.nameOf(row.name, row.shown_name), (row.number ?: (row.sort_order + 1)).toInt(), isProviderNumber = row.number != null, row.variant_quality)
        }
        close()
        if (adult.isEmpty()) return rows
        adult.forEach(channels::remove)
        return rows.filter { it.channel !in adult }
    }

    private fun Shown.nameOf(delivered: String, simplified: String?): String = if (simplifiesNames) simplified ?: delivered else delivered

    /** What the provider delivers of a channel shown by the name it makes of it: its name, and the mark of its quality. */
    private class Delivery(val name: String, val quality: String?)

    /**
     * Gives back what tells apart the lines [named] shows by the same name in one group of the provider, of a country or of a country
     * and theme: the mark of their quality when that differs, the code of their country prefix when that does (`Beta · ARG`); nothing
     * when they are alike in all (the number does). Names alike but for their case are the same. A line keeps all it needs in any of
     * them, wherever it is shown. One pass by grouping, on the few lines of the same name.
     */
    private fun partSameNames(rows: List<Row>, channels: MutableMap<ChannelItem, EffectiveChannel>, named: Map<ChannelItem, Delivery>) {
        val byQuality = HashSet<ChannelItem>()
        val byCode = HashMap<ChannelItem, String>()
        PARTED_IN.forEach { grouping ->
            val at = grouping.ordinal
            val byGroup = HashMap<Long, HashMap<String, ArrayList<ChannelItem>>>()
            rows.forEach { row ->
                if (row.channel !in named || row.ranks[at] < 0) return@forEach
                // Names that differ by their case only read the same.
                val name = channels[row.channel]?.name?.lowercase() ?: return@forEach
                byGroup.getOrPut(row.groups[at]) { HashMap() }.getOrPut(name) { ArrayList(1) } += row.channel
            }
            byGroup.values.forEach { names ->
                names.values.forEach { same ->
                    if (same.size < 2) return@forEach
                    if (same.mapTo(HashSet()) { qualityOf(it, channels, named) }.size > 1) byQuality += same
                    val codes = same.map { ShownNames.prefixCode(named.getValue(it).name) }
                    if (codes.toSet().size > 1) same.forEachIndexed { index, channel -> codes[index]?.let { byCode[channel] = it } }
                }
            }
        }
        (byQuality + byCode.keys).forEach { channel ->
            val its = channels.getValue(channel)
            val code = byCode[channel]
            channels[channel] = its.copy(
                name = if (code == null) its.name else "${its.name}$CODE_SEPARATOR$code",
                mark = if (channel in byQuality) qualityOf(channel, channels, named) else null,
            )
        }
    }

    private fun qualityOf(channel: ChannelItem, channels: Map<ChannelItem, EffectiveChannel>, named: Map<ChannelItem, Delivery>): String? =
        channels.getValue(channel).quality ?: named.getValue(channel).quality

    /** What the groups of [sourceIds] and those of the user are called. */
    private fun names(shown: Shown, sourceIds: Set<String>): Map<OrderContainer, String> = buildMap {
        sourceIds.forEach { id ->
            database.providerGroupQueries.selectBySource(id).executeAsList().forEach { put(ProviderGroup(id, it.key), it.name) }
        }
        putAll(shown.groupNames)
    }

    private fun ListItem.kind(): Int = when (this) {
        is ChannelItem -> 0
        is ProviderGroup, is CountryTheme -> 1
        is Country -> 2
        is Theme -> 3
    }

    private companion object {
        /** Between a name and the code of the country prefix that tells it from another of the same name. */
        const val CODE_SEPARATOR = " · "

        /** The groupings where two lines of the same name stand side by side; a theme mixes countries, the code would say little. */
        val PARTED_IN = listOf(ListGrouping.PROVIDER, ListGrouping.COUNTRY, ListGrouping.COUNTRY_THEME)

        /** Rows written in one transaction. */
        const val BATCH = 1_000

        /** The sections of the system trace the bench times. */
        const val COMPUTE_SECTION = "EffectiveList.compute"
        const val ARRANGE_SECTION = "EffectiveList.arrange"
        const val WRITE_SECTION = "EffectiveList.write"
        const val READ_SECTION = "EffectiveList.read"

        /** The order the device plays the qualities of a channel in. */
        const val PLAY_ORDER_KEY = "list_play_order"
        const val FULL_ORDER = "full"
        const val LIGHT_ORDER = "light"
    }
}
