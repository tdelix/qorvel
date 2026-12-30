package io.github.zimbrel.qorvel.core.db

import app.cash.sqldelight.Query
import io.github.zimbrel.qorvel.core.classify.AdultDetector
import io.github.zimbrel.qorvel.core.classify.AdultDictionary
import io.github.zimbrel.qorvel.core.classify.ClassifyDictionaries
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.epg.variantLines
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel as ChannelItem
import io.github.zimbrel.qorvel.core.overlay.ChannelCorrections
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.DELIVERED_NAME
import io.github.zimbrel.qorvel.core.overlay.DefaultPosition
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.DeliveredChannel
import io.github.zimbrel.qorvel.core.overlay.DeliveredSource
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.EffectiveList
import io.github.zimbrel.qorvel.core.overlay.FractionalIndex
import io.github.zimbrel.qorvel.core.overlay.GroupCorrections
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.LOGO
import io.github.zimbrel.qorvel.core.overlay.ListArrangement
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
import io.github.zimbrel.qorvel.core.overlay.SHOW_NUMBERS
import io.github.zimbrel.qorvel.core.overlay.SIMPLE_NAMES
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.core.overlay.Title
import io.github.zimbrel.qorvel.core.overlay.TitleCategory
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.core.overlay.additionsOf
import io.github.zimbrel.qorvel.core.overlay.fieldsByRecord
import io.github.zimbrel.qorvel.core.overlay.ofLine
import io.github.zimbrel.qorvel.core.overlay.placeOfLine
import io.github.zimbrel.qorvel.core.overlay.playlistsOf
import io.github.zimbrel.qorvel.core.overlay.positionsOf
import io.github.zimbrel.qorvel.core.overlay.showsNumbers
import io.github.zimbrel.qorvel.core.overlay.toField
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.secret.decryptOrNull
import io.github.zimbrel.qorvel.core.settings.layoutFieldHere
import kotlin.concurrent.Volatile
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.TimeSource
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The channels of every source as each profile organises them, made once and kept for the screens to read as they are (tables
 * `effective_list`, `effective_group`, `effective_channel`, `effective_member`).
 *
 * Whatever a list is made from outdates it in its own transaction ([outdateLists]). [compute] writes another beside it, a batch at a
 * time, so that no other write waits for a whole list, then puts it in place: no read ever sees a part of one. Nothing is
 * put in place once what it was made from changed. What is replaced, and what a stopped run left, stays until [purgeReplaced].
 *
 * No list decrypts anything, [logoUrl] alone does: a source whose vault changed keeps its channels in the list until it is imported again.
 *
 * A list keeps the adult channels, whatever the profile: they are left out as it is read, unless the pass of its PIN is given. That of a
 * child's profile shows none.
 *
 * The qualities of a channel are one line ([ListArrangement]); the line is adult when one of them is.
 *
 * A list in place that changes little is changed where it is, in one transaction: only the rows of what moved are written.
 *
 * What the last list was made from is kept in memory, for the next one to look only at what the user did since: the channels as long as
 * the providers deliver the same ([Effective_list.delivered]), their places as long as no correction nor setting changes them
 * ([ListArrangement.holdsFor]), the rows as long as they are those of the list in place. That of one profile only, the one followed.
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
    private val playlists = PlaylistReading(database) { adults.isAdult(it) }

    /** What the last list of a profile was made from; [rows] are those of list [listId], put in place for [madeFor], null when they are not known. */
    private class Kept(val profileId: String, val delivered: String, val arrangement: ListArrangement, val rows: ListRows?, val listId: Long?, val madeFor: String?)

    /** Only while [alone] is held. */
    private var kept: Kept? = null

    /** The last profile whose list is followed: its gestures are those waited for. */
    @Volatile
    private var followed: String? = null

    /** A list changed where it is: the one made for [from] became that made for [to], no channel but those of [touched] reading otherwise. */
    private class Step(val from: String?, val to: String, val touched: Set<ChannelItem>)

    /** The last ones; noted before they are to be seen, so that one may be of a change that failed. */
    @Volatile
    private var steps: List<Step> = emptyList()

    /**
     * All that tells whether lines read before would read the same now: whose they are, what may be shown of them, and the list in place, which nothing changed since.
     * [request] is another one as soon as anything a list is made from changes, what the providers deliver and what is adult included.
     */
    private data class LinesState(
        val profileId: String, val isChild: Boolean, val ratingCap: Long?, val showsAdults: Boolean,
        val sources: List<String>, val listId: Long, val request: String, val names: ListNames,
    )

    private class LinesInHand(val state: LinesState, val lines: Map<ChannelItem, EffectiveChannel>)

    /** Those a screen follows, as long as it does. */
    @Volatile
    private var inHand: LinesInHand? = null

    /** Null for a list that no longer holds, or not known to: its lines are to be read. In the transaction that reads them. */
    private fun linesState(profileId: String, names: ListNames, showsAdults: Boolean): LinesState? {
        val header = header(profileId)?.takeIf { it.isCurrent() } ?: return null
        val profile = database.profileQueries.selectAll().executeAsList().firstOrNull { it.id == profileId } ?: return null
        val sources = database.sourceQueries.selectAll().executeAsList().map { it.id }
        return LinesState(profileId, profile.is_child, profile.rating_cap, showsAdults, sources, header.list_id ?: return null, header.request, names)
    }

    /**
     * The lines [read] gives, in any grouping, for what looks through all of them: those a screen follows, which takes no time, where reading them again would give the
     * same; at the least doubt, they are read. Which quality a line takes its programmes from may have changed since.
     */
    suspend fun lines(profileId: String, pass: PinPass? = null): Map<ChannelItem, EffectiveChannel>? = withContext(ioContext) {
        database.transactionWithResult {
            if (header(profileId)?.list_id == null) return@transactionWithResult null
            val names = namesOf(profileId)
            val showsAdults = database.showsAdults(profileId, pass)
            inHand?.takeIf { it.state == linesState(profileId, names, showsAdults) }?.lines
                ?: ListReading(database, profileId, names, showsAdults).apply { readAll() }.channels
        }
    }

    /**
     * Makes the list of profile [profileId], unless the one in place still holds. False when something it is made from changed
     * meanwhile: the former list stays, and this is to be called again. What changes it time after time, as the classification of a
     * source, is better waited for.
     */
    suspend fun compute(profileId: String): Boolean = alone.withLock {
        withContext(ioContext) {
            // Only once: a write that changes nothing would still tell those who follow the lists, and have a run that fails tried without end.
            if (header(profileId) == null) lists.open(request = newListRequest(), profile_id = profileId)
            // A profile that is gone asks for nothing.
            val wanted = header(profileId) ?: return@withContext true
            if (wanted.made_for == wanted.request) return@withContext true
            traced(COMPUTE_SECTION) { compute(wanted) }
        }
    }

    private suspend fun compute(wanted: Effective_list): Boolean {
        val profileId = wanted.profile_id
        val last = kept
        val former = last?.takeIf { it.profileId == profileId }
        // Given back at the end: a run that stops may leave it half changed.
        if (former != null) kept = null
        // Read after the request: a change that comes in between gives another one.
        val (arrangement, arranged) = traced(ARRANGE_SECTION) {
            val overlay = overlayOf(profileId)
            val sources = last?.takeIf { it.delivered == wanted.delivered }?.arrangement?.sources ?: deliveredSources()
            val arrangement = former?.arrangement?.takeIf { it.sources === sources && it.holdsFor(overlay) } ?: ListArrangement(sources, overlay)
            arrangement to arrangement.arrange(overlay)
        }
        currentCoroutineContext().ensureActive()
        fun keep(rows: ListRows?, listId: Long?) {
            if (followed == null || followed == profileId) kept = Kept(profileId, wanted.delivered, arrangement, rows, listId, wanted.request)
        }
        // What was arranged holds for what it was read from, whatever comes of the rows.
        keep(rows = null, listId = null)
        return traced(WRITE_SECTION) {
            val known = former?.takeIf { it.listId == wanted.list_id && it.madeFor == wanted.made_for }?.rows
            val rows = known ?: wanted.list_id?.let { ListRows.of(lists, it) } ?: ListRows()
            val changes = rows.changesTo(arranged, isWhole = known == null)
            val inPlace = wanted.list_id?.takeIf { changes.count <= inPlaceLimit }
            val listId = inPlace ?: Random.nextLong()
            val isInPlace = if (inPlace != null) {
                change(wanted, inPlace, changes).also { if (it) rows.apply(changes) }
            } else {
                rows.apply(changes)
                Writing(wanted, listId).put(rows.all(arranged))
            }
            if (isInPlace) keep(rows, listId)
            isInPlace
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
                database.outdateOverlays()
            }
        }
    }

    /** The qualities of the line of [channel] in the list in place of profile [profileId], in the order they are played; empty for one alone. */
    suspend fun variantsOf(profileId: String, channel: ChannelItem): List<ChannelItem> = withContext(ioContext) {
        lineOf(profileId, channel)
    }

    private fun lineOf(profileId: String, channel: ChannelItem): List<ChannelItem> =
        lists.selectLine(profileId, channel.sourceId, channel.key).executeAsList().map { ChannelItem(channel.sourceId, it) }

    /**
     * The qualities of the line that [channel] is one of, whichever leads it, in the list in place of profile [profileId] and in the order they are played: now,
     * then each time that list makes them others; empty for a channel alone, or that the list does not have.
     */
    fun followLine(profileId: String, channel: ChannelItem): Flow<List<ChannelItem>> = lists.selectByProfile(profileId).changes().map {
        database.transactionWithResult {
            lists.selectLeaders(profileId, channel.sourceId, listOf(channel.key)).executeAsOneOrNull()
                ?.let { lineOf(profileId, ChannelItem(channel.sourceId, it.channel_key)) }.orEmpty()
        }
    }.distinctUntilChanged().flowOn(ioContext)

    /** The channels of the playlist [id] of profile [profileId] that [line], one of its lines, stands for: they are what is moved and removed. */
    suspend fun membersOf(profileId: String, id: String, line: ChannelItem): List<ChannelItem> =
        withContext(ioContext) { database.transactionWithResult { playlists.membersOf(profileId, id, line) } }

    /** Those of [lines], lines of the list, that the playlist [id] of profile [profileId] has one of the channels of. */
    suspend fun linesIn(profileId: String, id: String, lines: Collection<ChannelItem>): Set<ChannelItem> =
        withContext(ioContext) { database.transactionWithResult { playlists.linesIn(profileId, id, lines) } }

    /** [variantsOf] for each of [channels], read a few hundred at a time: those alone are not in it. */
    suspend fun variantsOf(profileId: String, channels: Collection<ChannelItem>): Map<ChannelItem, List<ChannelItem>> = withContext(ioContext) {
        linesOf(profileId, channels)
    }

    private fun linesOf(profileId: String, channels: Collection<ChannelItem>): Map<ChannelItem, List<ChannelItem>> = buildMap {
        channels.groupBy { it.sourceId }.forEach { (sourceId, ofSource) ->
            ofSource.map { it.key }.distinct().chunked(ChannelStore.KEYS_AT_ONCE).forEach { keys ->
                lists.selectLines(profileId, sourceId, keys).executeAsList().groupBy({ it.channel_key }, { it.member_key }).forEach { (key, members) ->
                    put(ChannelItem(sourceId, key), members.map { ChannelItem(sourceId, it) })
                }
            }
        }
    }

    /** The list of profile [profileId] in [grouping], null until it is made for the first time; with its adult channels for the [pass] of its PIN. */
    suspend fun read(profileId: String, grouping: ListGrouping, pass: PinPass? = null): EffectiveList? = withContext(ioContext) {
        val readAt = TimeSource.Monotonic.markNow()
        database.transactionWithResult {
            val header = header(profileId)
            if (header?.list_id == null) null else ListReading(database, profileId, namesOf(profileId), database.showsAdults(profileId, pass))
                .apply { readAll() }.lists(listOf(grouping), header.isCurrent(), readAt, playlists).getValue(grouping)
        }
    }

    /**
     * The list of profile [profileId] in every grouping, read in one go: at once, null until it is made for the first time, then
     * each time another one is put in place, a name or a logo is corrected, or a line takes its programmes from another of its qualities. What
     * changes none of them says nothing, a ranking for one.
     * With its adult channels for the [pass] of its PIN.
     */
    fun follow(profileId: String, pass: PinPass? = null): Flow<Map<ListGrouping, EffectiveList>?> = flow {
        followed = profileId
        // The request the list in place answers: another one each time it is put in place, or changed where it is.
        var last: Pair<String?, ListNames>? = null
        // What was read last, and what the providers delivered then.
        var reading: ListReading? = null
        var delivered: String? = null
        var given: LinesInHand? = null
        // The guides matched since: a line tells which of its qualities has one, though no list is made again for them.
        val guides = Changed()
        val matched = database.epgMatchQueries.selectOne("", "")
        matched.addListener(guides)
        try {
            // They wake for each write to their tables, whoever it is for: what it changed is looked at first.
            merge(lists.selectByProfile(profileId).changes(), database.overlayFieldQueries.selectByRecord("").changes(), guides.changes()).conflate().collect {
                val readAt = TimeSource.Monotonic.markNow()
                // Before anything is read: what comes later wakes this again.
                val areMatched = guides.take()
                val (seen, read) = database.transactionWithResult {
                    val header = header(profileId)
                    val seen = header?.made_for to namesOf(profileId)
                    val isSame = seen == last && !(areMatched && reading?.isGuidedOtherwise() == true)
                    seen to if (isSame || header?.list_id == null) null else traced(READ_SECTION) {
                        val showsAdults = database.showsAdults(profileId, pass)
                        val holds = !areMatched && delivered == header.delivered
                        val known = reading?.takeIf { holds && it.shown == seen.second && it.showsAdults == showsAdults }
                        val touched = if (known == null) null else touchedBetween(last?.first, header.made_for)
                        val current = if (known != null && touched != null) known.apply { readAgain(touched) } else ListReading(database, profileId, seen.second, showsAdults).apply { readAll() }
                        reading = current
                        delivered = header.delivered
                        given = linesState(profileId, seen.second, showsAdults)?.let { LinesInHand(it, current.channels) }
                        current.lists(ListGrouping.entries, header.isCurrent(), readAt, playlists)
                    }
                }
                if ((seen == last && read == null) || (seen.first == null && last != null && last?.first == null)) return@collect
                last = seen
                inHand = given
                emit(read)
            }
        } finally {
            matched.removeListener(guides)
            if (inHand === given) inHand = null
        }
    }.flowOn(ioContext)

    /** Whether something changed since it was last asked. */
    private class Changed : Query.Listener {
        @Volatile
        private var isChanged = false

        private val wakes = Channel<Unit>(Channel.CONFLATED)

        override fun queryResultsChanged() {
            // In this order: whoever is woken finds it.
            isChanged = true
            wakes.trySend(Unit)
        }

        fun changes(): Flow<Unit> = wakes.receiveAsFlow()

        fun take(): Boolean {
            if (!isChanged) return false
            isChanged = false
            return true
        }
    }

    /** The channels that may read otherwise in the list made for [to] than in that made for [from], null when it is not known. */
    private fun touchedBetween(from: String?, to: String?): Set<ChannelItem>? {
        val steps = steps
        val touched = HashSet<ChannelItem>()
        var at = to
        for (step in steps.asReversed()) {
            if (at == from) break
            if (step.to != at) continue
            touched += step.touched
            at = step.from
        }
        return touched.takeIf { at == from }
    }

    /**
     * What profile [profileId] hid, as it is listed: the channels, the groups, the countries, the themes, the categories of the movies, those of the series, each in the order they were hidden.
     * The categories are left out for a profile that is shown neither movies nor series.
     * The hidden qualities of one channel are listed once, by the best one, while the profile shows them as one line.
     */
    suspend fun hidden(profileId: String): List<ListItem> = withContext(ioContext) { hiddenListed(profileId).first }

    /** What showing [item] again shows, as [hidden] lists it: the qualities of its channel that are hidden, or [item] alone. */
    suspend fun hiddenWith(profileId: String, item: ListItem): List<ListItem> = hiddenWith(profileId, listOf(item))

    /** The same for each of [items], read at once. */
    suspend fun hiddenWith(profileId: String, items: Collection<ListItem>): List<ListItem> = withContext(ioContext) {
        val lines = hiddenListed(profileId).second
        items.flatMap { lines[it] ?: listOf(it) }
    }

    /** [hidden], with the qualities each channel listed stands for when there are several. */
    private fun hiddenListed(profileId: String): Pair<List<ListItem>, Map<ListItem, List<ChannelItem>>> {
        val categories = if (database.showsMovies(profileId)) additions(OverlayRecord.HiddenCategories(profileId)) else emptyMap()
        val all = additions(OverlayRecord.Hidden(profileId)) + categories
        val lines = hiddenLines(profileId, all.keys)
        val others = lines.values.flatMapTo(HashSet()) { it.drop(1) }
        val listed = all.entries.filter { it.key !in others }
            .sortedWith(compareBy<Map.Entry<ListItem, Hlc?>> { it.key.kind() }.thenBy(nullsFirst()) { it.value }).map { it.key }
        return listed to lines
    }

    /** The lines the hidden channels among [items] would make, by the best quality of each, as [ListArrangement] makes them of those that show. */
    private fun hiddenLines(profileId: String, items: Collection<ListItem>): Map<ListItem, List<ChannelItem>> {
        if (!database.groupsVariants(profileId)) return emptyMap()
        val hidden = items.filterIsInstance<ChannelItem>()
        val alone = database.aloneAmong(hidden)
        val facts = hidden.readAtOnce { sourceId, keys -> channels.selectVariantFacts(sourceId, keys).executeAsList().associateBy { it.key } }
        val read = hidden.mapNotNull { channel -> facts[channel]?.takeIf { channel !in alone }?.let { channel to it } }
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
        // Whether the profile is shown the movies, of which the categories are.
        database.profileQueries.selectAll().changes(),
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
        val names = HashMap<Pair<TitleKind, String>, Map<String, String>>()
        val lastKnown = (items.filterIsInstance<ChannelItem>() + lines.values.flatten())
            .readAtOnce { sourceId, keys -> channels.selectLastKnownAmong(sourceId, keys).executeAsList().associateBy { it.key } }
        items.mapNotNull { item ->
            when (item) {
                is ChannelItem -> {
                    val corrected = corrections.channels[item]
                    val last = lastKnown[item]
                    val isGone = last == null && hasList.getOrPut(item.sourceId) { channels.selectAnyKey(item.sourceId).executeAsOneOrNull() != null }
                    val qualities = lines[item]
                    val lastName = last?.let { if (simplifies) it.shown_name ?: it.name else it.name }
                    // Nothing is left of its group, which may have told that it was an adult one.
                    val isDoubtful = last == null && !showsAdults
                    HiddenItem(item, if (isDoubtful) null else corrected?.name ?: lastName ?: corrected?.deliveredName, isGone, qualities?.size ?: 1)
                        .takeIf { showsAdults || !(last?.is_adult ?: adults.isAdult(corrected?.deliveredName)) && qualities.orEmpty().none { lastKnown[it]?.is_adult == true } }
                }
                is ProviderGroup -> {
                    val corrected = corrections.groups[item]
                    val known = ofProvider[item]
                    HiddenItem(item, corrected?.name ?: known?.name ?: corrected?.deliveredName)
                        .takeIf { showsAdults || !(known?.let { it.adult_found != 0L } ?: adults.isAdult(corrected?.deliveredName)) }
                }
                is TitleCategory -> {
                    val name = names.getOrPut(item.kind to item.sourceId) { categoryNames(item.kind, item.sourceId) }[item.key]
                        ?: database.overlayFieldQueries.selectField(OverlayRecord.CategoryMeta(item).encode(), DELIVERED_NAME).executeAsOneOrNull()?.value_text
                    HiddenItem(item, name).takeIf { showsAdults || !adults.isAdult(name) }
                }
                else -> HiddenItem(item)
            }
        }
    }

    private fun categoryNames(kind: TitleKind, sourceId: String): Map<String, String> = when (kind) {
        TitleKind.MOVIES -> database.movieQueries.selectCategories(sourceId) { key, name, _ -> key to name }.executeAsList().toMap()
        TitleKind.SERIES -> database.seriesQueries.selectCategories(sourceId) { key, name, _ -> key to name }.executeAsList().toMap()
    }

    /**
     * Where profile [profileId] has [item] in [container], as a key of [FractionalIndex]: the position it was given, or
     * the one it has by default. One made between those of two neighbours takes an item there. What was given stays as long as it is
     * not taken back, even for an item that left; otherwise null for a channel that is gone, for one that is not in the set
     * [container] stands for, and for a group of which the list in place shows no channel. A line is where it shows: by any of its qualities.
     */
    suspend fun positionOf(profileId: String, container: OrderContainer, item: ListItem): String? = withContext(ioContext) {
        val record = OverlayRecord.Order(profileId, container).encode()
        val qualities = (item as? ChannelItem)?.let { lineOf(profileId, it) }.orEmpty()
        val given = positionsOf(
            (listOf(item) + qualities).distinct().mapNotNull { database.overlayFieldQueries.selectField(record, it.encode()).executeAsOneOrNull() }.associate { it.field_ to it.toField() },
        )
        given.ofLine(item, qualities)?.key ?: when {
            container == OrderContainer.Groups -> lists.selectGroups(profileId).executeAsList().firstOrNull { it.key == item.encode() }?.default_place
            item is ChannelItem -> defaultPosition(item, qualities, addedSet(profileId, container)?.let { additions(it).ofChannels() })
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
            val added = addedSet(profileId, container)?.let { additions(it).ofChannels() }
            val lines = linesOf(profileId, items.filterIsInstance<ChannelItem>().filter { it !in given })
            buildMap {
                items.forEach { item ->
                    val qualities = (item as? ChannelItem)?.let(lines::get).orEmpty()
                    val position = given.ofLine(item, qualities)?.key ?: (item as? ChannelItem)?.let { defaultPosition(it, qualities, added) }
                    position?.let { put(item, it) }
                }
            }
        }
    }

    /**
     * What to write for [added] to come last in [container], one after the other: after every position the user ever gave there, that of what is
     * hidden or was taken out included, and after what was added without one. Nothing is read of the channels themselves.
     */
    suspend fun placesAtTheEnd(profileId: String, container: OrderContainer, added: List<ChannelItem>): Map<ListItem, String> = withContext(ioContext) {
        val last = database.transactionWithResult {
            val given = positionsOf(database.overlayFieldQueries.selectByRecord(OverlayRecord.Order(profileId, container).encode()).executeAsList().associate { it.field_ to it.toField() })
            val byDefault = addedSet(profileId, container)?.let(::additions)?.takeIf { it.isNotEmpty() }?.let { DefaultPosition.lastAdded(it.values.filterNotNull().maxOrNull()) }
            listOfNotNull(given.values.maxOfOrNull { it.key }, byDefault).maxOrNull()
        }
        added.zip(FractionalIndex.spread(last, null, added.size)).toMap()
    }

    /** Those of [channels] still delivered, in the order they are, read a few hundred at a time. */
    suspend fun asDelivered(channels: Collection<ChannelItem>): List<ChannelItem> = withContext(ioContext) {
        val places = buildMap {
            channels.groupBy { it.sourceId }.forEach { (sourceId, ofSource) ->
                val source = database.sourceQueries.selectById(sourceId).executeAsOneOrNull() ?: return@forEach
                ofSource.map { it.key }.distinct().chunked(ChannelStore.KEYS_AT_ONCE).forEach { keys ->
                    this@EffectiveListStore.channels.selectOrders(sourceId, keys).executeAsList().forEach { row ->
                        put(ChannelItem(sourceId, row.key), DefaultPosition.delivery(source.created_at, row.sort_order))
                    }
                }
            }
        }
        places.entries.sortedBy { it.value }.map { it.key }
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
            val groups = ListReading(database, profileId, namesOf(profileId), showsAdults = true).apply { readAll() }
                .lists(listOf(grouping), isCurrent = true, TimeSource.Monotonic.markNow()).getValue(grouping).groups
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

    /** Where the country and the theme of each channel come from, whoever may see it: the choices of the user first, as in [ListArrangement]. */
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

    /** An empty code corrects nothing. */
    private fun chosen(forChannel: String?, forGroup: String?): PlaceOrigin? = when {
        !forChannel.isNullOrEmpty() -> PlaceOrigin.CHOSEN
        !forGroup.isNullOrEmpty() -> PlaceOrigin.CHOSEN_FOR_GROUP
        else -> null
    }

    private fun header(profileId: String): Effective_list? = lists.selectByProfile(profileId).executeAsOneOrNull()

    /**
     * Deletes the rows of every list that is not in place: replaced, or begun by a run that stopped. A few at a time, so that other writes and
     * the reads come in between, as long as [goesOn]: what is left goes at the next call. No list waits for it: to be called once they
     * are made.
     */
    suspend fun purgeReplaced(goesOn: () -> Boolean = { true }): Unit = alone.withLock {
        withContext(ioContext) {
            val inPlace = database.profileQueries.selectAll().executeAsList().mapNotNull { header(it.id)?.list_id }.toSet()
            (lists.selectListIds().executeAsList() - inPlace).forEach { listId ->
                val deletions = listOf(
                    { lists.deleteSomeChannels(listId, BATCH.toLong()).value },
                    { lists.deleteSomeVariants(listId, BATCH.toLong()).value },
                    { lists.deleteMembers(listId).value },
                    // They tell of the list: last.
                    { lists.deleteGroups(listId).value },
                )
                deletions.forEach { delete ->
                    do {
                        currentCoroutineContext().ensureActive()
                        if (!goesOn()) return@withContext
                    } while (delete() > 0L)
                }
            }
        }
    }

    /** One new list, [listId], written as long as what [wanted] asks is the last request. */
    private inner class Writing(private val wanted: Effective_list, private val listId: Long) {
        suspend fun put(rows: ListRows.Changes): Boolean = put(rows.groupsIn) { insertGroup(listId, it) } &&
            put(rows.members.flatMap { (group, change) -> change.second.orEmpty().mapIndexed { rank, it -> Triple(group, rank, it) } }) { (group, rank, channel) ->
                lists.insertMember(listId, group, rank.toLong(), channel.sourceId, channel.key)
            } &&
            put(rows.channelsIn) { insertChannel(listId, it) } &&
            put(rows.lines.flatMap { (line, change) -> change.second.orEmpty().mapIndexed { rank, it -> Triple(line, rank, it) } }) { (line, rank, quality) ->
                lists.insertVariant(listId, line.sourceId, line.key, rank.toLong(), quality)
            } &&
            ifWanted(wanted) { lists.putInPlace(listId, wanted.profile_id) }

        private suspend fun <T> put(rows: List<T>, insert: (T) -> Unit): Boolean {
            for (from in rows.indices step BATCH) {
                currentCoroutineContext().ensureActive()
                val isWritten = ifWanted(wanted) { for (index in from until minOf(from + BATCH, rows.size)) insert(rows[index]) }
                if (!isWritten) return false
            }
            return true
        }
    }

    /** False, nothing being written, when what [wanted] asks is no longer the last request, or its list no longer the one in place. */
    private fun ifWanted(wanted: Effective_list, write: () -> Unit): Boolean = database.transactionWithResult {
        val header = header(wanted.profile_id)
        (header?.request == wanted.request && header.list_id == wanted.list_id).also { if (it) write() }
    }

    /** Writes [changes] over the list in place [listId], in one transaction: the rows that differ, and no other. */
    private fun change(wanted: Effective_list, listId: Long, changes: ListRows.Changes): Boolean = ifWanted(wanted) {
        steps = steps.takeLast(STEPS - 1) + Step(wanted.made_for, wanted.request, changes.touched)
        changes.groupsOut.forEach { lists.deleteGroup(listId, it.id) }
        changes.groupsIn.forEach { insertGroup(listId, it) }
        changes.channelsOut.forEach { lists.deleteChannel(listId, it.source_id, it.channel_key) }
        changes.channelsIn.forEach { insertChannel(listId, it) }
        changes.members.forEach { (group, change) ->
            if (change.first != null) lists.deleteMembersOf(listId, group)
            change.second?.forEachIndexed { rank, it -> lists.insertMember(listId, group, rank.toLong(), it.sourceId, it.key) }
        }
        changes.lines.forEach { (line, change) ->
            if (change.first != null) lists.deleteLine(listId, line.sourceId, line.key)
            change.second?.forEachIndexed { rank, it -> lists.insertVariant(listId, line.sourceId, line.key, rank.toLong(), it) }
        }
        lists.putInPlace(listId, wanted.profile_id)
    }

    private fun insertGroup(listId: Long, row: SelectGroupRows) = lists.insertGroup(listId, row.id, row.grouping, row.position, row.key, row.default_place)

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
                    if (record is OverlayRecord.Order && record.container !is OrderContainer.TitleCategories) positionsOf(fields).takeIf { it.isNotEmpty() }?.let { put(record.container, it) }
                }
            },
            groupsVariants = database.groupsVariants(profileId),
            alone = corrections.channels.filterValues { it.isAlone }.keys,
            isLight = settings.get(PLAY_ORDER_KEY) == LIGHT_ORDER,
            inPlaylists = database.playlistsOf(profileId).keys.flatMapTo(HashSet()) { additions(SharedRecord.Playlist(profileId, it)).ofChannels().keys },
        )
    }

    private fun Effective_list.isCurrent() = made_for == request

    private fun namesOf(profileId: String): ListNames {
        val corrections = corrections()
        return ListNames(
            names = corrections.channels.mapNotNull { (channel, it) -> it.name?.let { channel to it } }.toMap(),
            logos = corrections.logos,
            groupNames = buildMap {
                personalGroups(profileId).forEach { (group, state) -> put(group, state.name) }
                corrections.groups.forEach { (group, correction) -> correction.name?.let { put(group, it) } }
            },
            alone = corrections.channels.filterValues { it.isAlone }.keys,
            simplifiesNames = simplifiesNames(profileId),
            showsNumbers = database.layoutFieldHere(profileId, SHOW_NUMBERS).showsNumbers(),
        )
    }

    private fun simplifiesNames(profileId: String): Boolean = database.layoutFieldHere(profileId, SIMPLE_NAMES)?.value != OverlayValue.Integer(0)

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

    private fun additions(record: OverlayRecord): Map<ListItem, Hlc?> = database.additionsOf(record)

    private fun Map<ListItem, Hlc?>.ofChannels(): Map<ChannelItem, Hlc?> =
        buildMap { this@ofChannels.forEach { (item, at) -> if (item is ChannelItem) put(item, at) } }

    /** Where [channel] comes in what the providers deliver, null once it is gone. */
    private fun deliveryOf(channel: ChannelItem): String? {
        val source = database.sourceQueries.selectById(channel.sourceId).executeAsOneOrNull() ?: return null
        val order = channels.selectOrder(channel.sourceId, channel.key).executeAsOneOrNull() ?: return null
        return DefaultPosition.delivery(source.created_at, order)
    }

    /** The set of what the user put in [container], null for a group that the lists make. */
    private fun addedSet(profileId: String, container: OrderContainer): OverlayRecord? = when (container) {
        OrderContainer.Favourites -> OverlayRecord.Favourites(profileId)
        is PersonalGroup -> OverlayRecord.PersonalGroupMeta(profileId, container)
        else -> null
    }

    /** Without any position given: among those [added] by the user, or as delivered when it is null. */
    private fun defaultPosition(channel: ChannelItem, qualities: List<ChannelItem>, added: Map<ChannelItem, Hlc?>?): String? {
        val delivery = deliveryOf(channel) ?: return null
        return if (added == null) DefaultPosition.channel(delivery) else added.placeOfLine(channel, qualities, delivery)
    }

    private fun ListItem.kind(): Int = when (this) {
        is ChannelItem -> 0
        is ProviderGroup, is CountryTheme -> 1
        is Country -> 2
        is Theme -> 3
        is TitleCategory -> 4 + kind.ordinal
        is Title -> 6 + kind.ordinal
    }

    private companion object {
        /** Rows written in one transaction. */
        const val BATCH = 1_000

        /** The changes of the lists remembered for those who follow them: they read each at once, but for a burst. */
        const val STEPS = 8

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
