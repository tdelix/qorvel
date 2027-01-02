package io.github.zimbrel.qorvel.core.overlay

/**
 * Everything the overlay holds, in memory, the secrets in clear: what a device makes of all it received, by the rules the
 * tables of the app follow. Whoever merged the same writes, in any order and however often, has the same state. Unchanging: a merge
 * gives another one.
 */
class OverlayState private constructor(private val byRecord: Map<String, Map<String, OverlayField>>, private val sets: Map<String, OverlaySet>) {
    constructor() : this(emptyMap(), emptyMap())

    /** Every field ever written, the cleared ones included. */
    val fields: Set<OverlayField> get() = byRecord.values.flatMapTo(LinkedHashSet()) { it.values }

    /** Every addition, tombstones included. */
    val entries: Set<OverlaySetEntry> get() = sets.values.flatMapTo(LinkedHashSet()) { it.entries }

    /** The elements present in the set [recordId]. */
    fun elementsOf(recordId: String): Set<String> = sets[recordId]?.elements.orEmpty()

    /**
     * With [fields] and [entries], written elsewhere. Nothing about a deleted source or profile stays or comes back, and its deletion is for good:
     * a removal of it, which only a fault can have written, is ignored.
     */
    fun mergedWith(fields: Collection<OverlayField>, entries: Collection<OverlaySetEntry>): OverlayState {
        val mergedSets = sets.toMutableMap()
        entries.groupBy { it.recordId }.forEach { (recordId, received) ->
            val kept = if (recordId in DELETIONS) received.map { it.copy(removedAtMillis = null) } else received
            mergedSets[recordId] = (mergedSets[recordId] ?: OverlaySet(recordId)).mergedWith(kept)
        }
        val mergedFields = byRecord.toMutableMap()
        fields.groupBy { it.recordId }.forEach { (recordId, received) ->
            val record = mergedFields[recordId].orEmpty().toMutableMap()
            received.forEach { record[it.field] = record[it.field]?.mergedWith(it) ?: it }
            mergedFields[recordId] = record
        }
        val deleted = DELETIONS.mapNotNull { (recordId, record) ->
            mergedSets[recordId]?.elements.orEmpty().mapNotNullTo(HashSet(), record::idOf).takeIf { it.isNotEmpty() }?.let { record to it }
        }
        if (deleted.isEmpty()) return OverlayState(mergedFields, mergedSets)
        fun isKept(recordId: String, key: String) = deleted.none { (record, ids) -> record.takingAway(recordId, key).any { it in ids } }
        return OverlayState(
            mergedFields.mapValues { (recordId, record) -> record.filterKeys { isKept(recordId, it) } }.filterValues { it.isNotEmpty() },
            mergedSets.mapValues { (recordId, set) -> set.keeping { isKept(recordId, it) } }.filterValues { it.entries.isNotEmpty() },
        )
    }

    /** What the [field] of [recordId] holds, cleared when it was never written. */
    internal fun valueOf(recordId: String, field: String): OverlayValue = byRecord[recordId]?.get(field)?.value ?: OverlayValue.Cleared

    /** The fields of [recordId], the cleared ones included. */
    internal fun fieldsOf(recordId: String): Map<String, OverlayField> = byRecord[recordId].orEmpty()

    fun layoutOf(profileId: String): ListLayout = ListLayout.of(byRecord[OverlayRecord.Layout(profileId).encode()].orEmpty())

    /** The layout of the list that [parts] are of. */
    fun layoutOf(profileId: String, parts: SourceParts): ListLayout = ListLayout.of(parts.fieldsOf(byRecord[OverlayRecord.Layout(profileId).encode()].orEmpty()))

    /** What was answered of the sources of the children. */
    fun childSources(): ChildSources = ChildSources.of(fields)

    /**
     * Tells whether a source is closed to profile [profileId], which is then to be shown nothing of it, not even that something is missing: only a child's has any, those that a parent
     * refused, or is still to answer about.
     */
    internal fun closedTo(profileId: String): (sourceId: String) -> Boolean {
        if (!isChild(profileId)) return { false }
        val answers = childSources()
        val known = HashMap<String, Boolean>()
        return { sourceId -> known.getOrPut(sourceId) { answers.accessOf(profileId, sourceId, before = null) != ChildAccess.SHOWN } }
    }

    /** What the list of source [sourceId] takes of what profile [profileId] says, [isAlone] when the household has no other one. */
    fun partsOf(profileId: String, isChild: Boolean, sourceId: String, isAlone: Boolean): SourceParts =
        SourceParts(sourceId, isAlone, if (isChild) childSources().lastMergeOf(profileId, sourceId) else null)

    /** The same for a source that the household has, or that is deleted meanwhile. */
    fun partsOf(profileId: String, sourceId: String): SourceParts = partsOf(profileId, isChild(profileId), sourceId, isAlone = sources().keys == setOf(sourceId))

    internal fun isChild(profileId: String): Boolean = valueOf(SharedRecord.Profile(profileId).encode(), IS_CHILD) == SAID

    /** What the lists of profile [profileId] are made with, for a device that plays heavy qualities last if [isLight]: that of one source with its [parts], or else that of all of them. */
    fun listOverlay(profileId: String, isLight: Boolean = false, parts: SourceParts? = null): ListOverlay {
        val corrections = HashMap<Channel, ChannelCorrections>()
        val groupCorrections = HashMap<ProviderGroup, GroupCorrections>()
        val personalGroups = ArrayList<PersonalList>()
        val positions = HashMap<OrderContainer, Map<ListItem, OrderPosition>>()
        byRecord.forEach { (recordId, fields) ->
            val record = OverlayRecord.decode(recordId)
            if (record == null || (record.profileId != null && record.profileId != profileId)) return@forEach
            when (record) {
                is OverlayRecord.ChannelMeta -> corrections[record.channel] = ChannelCorrections.of(fields)
                is OverlayRecord.GroupMeta -> groupCorrections[record.group] = GroupCorrections.of(fields)
                is OverlayRecord.PersonalGroupMeta -> {
                    val channels = additions(record).ofChannels()
                    // Its common name tells whether it is there at all.
                    if (fields.text(NAME) == null || parts?.hasGroup(fields, channels.keys) == false) return@forEach
                    PersonalGroupState.of(parts?.fieldsOf(fields) ?: fields)?.let { personalGroups += PersonalList(record.group, it, channels) }
                }
                is OverlayRecord.Order -> (if (parts != null && record.container == OrderContainer.Groups) parts.positionsOf(fields) else positionsOf(fields)).takeIf { it.isNotEmpty() }?.let { positions[record.container] = it }
                else -> Unit
            }
        }
        return ListOverlay(
            corrections,
            groupCorrections,
            hidden = parts?.hiddenOf(latestAdditions(OverlayRecord.Hidden(profileId))) ?: additions(OverlayRecord.Hidden(profileId)).keys,
            favourites = additions(OverlayRecord.Favourites(profileId)).ofChannels(),
            personalGroups = personalGroups,
            positions = positions,
            groupsVariants = layoutOf(profileId).groupsVariants,
            alone = corrections.filterValues { it.isAlone }.keys,
            isLight = isLight,
            inPlaylists = playlistsOf(profileId).keys.flatMapTo(HashSet()) { additions(SharedRecord.Playlist(profileId, it)).ofChannels().keys },
        )
    }

    /** The lists profile [profileId] made, by their identifier, in their order. */
    fun playlistsOf(profileId: String): Map<String, PlaylistContent> = contentsOf { record, fields ->
        (record as? SharedRecord.Playlist)?.takeIf { it.profileId == profileId }?.let { PlaylistContent.of(fields)?.let { content -> it.id to content } }
    }.inOrder()

    /** The channels of its list [id], [content] being what it holds, in their order. */
    fun membersOf(profileId: String, id: String, content: PlaylistContent): List<Channel> = content.ordered(additions(SharedRecord.Playlist(profileId, id)).ofChannels())

    /** The sources by their identifier, in the order they were added; one never received whole is left out. */
    fun sources(): Map<String, SourceContent> =
        contentsOf { record, fields -> (record as? SharedRecord.Source)?.let { SourceContent.of(fields)?.let { content -> it.sourceId to content } } }
            .sortedWith(compareBy({ it.second.createdAt }, { it.first })).toMap()

    /** The profiles by their identifier, in the order they were made. */
    fun profiles(): Map<String, ProfileContent> =
        contentsOf { record, fields -> (record as? SharedRecord.Profile)?.let { ProfileContent.of(fields)?.let { content -> it.id to content } } }
            .sortedWith(compareBy({ it.second.createdAt }, { it.first })).toMap()

    /**
     * Where the index of source [sourceId] is, null while there is none. A device writes all of it at one clock value: a part of another one is
     * that of an index whose rest is still to come.
     */
    fun indexOf(sourceId: String): SourceIndexContent? = byRecord[SharedRecord.SourceIndex(sourceId).encode()].orEmpty()
        .filterKeys { it in SourceIndexContent.FIELDS }.takeIf { its -> its.values.distinctBy { it.hlc }.size == 1 }?.let(SourceIndexContent::of)

    private inline fun <T : Any> contentsOf(read: (OverlayRecord, Map<String, OverlayField>) -> Pair<String, T>?): List<Pair<String, T>> =
        byRecord.mapNotNull { (recordId, fields) -> OverlayRecord.decode(recordId)?.let { read(it, fields) } }

    /** What profile [profileId] watched, but for what it forgot since. */
    fun watchedBy(profileId: String): Map<Channel, WatchedChannel> {
        val erasedAt = WatchedChannel.erasureOf(byRecord[SharedRecord.HistoryErasure(profileId).encode()].orEmpty())
        return buildMap {
            byRecord.forEach { (recordId, fields) ->
                val record = OverlayRecord.decode(recordId) as? SharedRecord.History
                if (record?.profileId == profileId) WatchedChannel.of(fields, erasedAt)?.let { put(record.channel, it) }
            }
        }
    }

    /** The guides that serve source [sourceId], those that were deleted left out. */
    fun guidesOf(sourceId: String): Set<String> = elementsOf(SharedRecord.Source(sourceId).encode()).mapNotNullTo(LinkedHashSet()) { element ->
        SharedRecord.Source.guideOf(element)?.takeIf { GuideContent.of(byRecord[element].orEmpty()) != null }
    }

    /** The name that the item of [record] was last delivered under, null when nobody kept it. */
    internal fun nameDelivered(record: OverlayRecord): String? = byRecord[record.encode()].orEmpty().text(DELIVERED_NAME)

    /** The items of a set, those of one source alone left out, each with its oldest addition that stands: one added twice stays where it was. */
    internal fun additions(record: OverlayRecord): Map<ListItem, Hlc> = buildMap {
        sets[record.encode()]?.entries.orEmpty().filter { it.removedAtMillis == null }.forEach { entry ->
            val item = ListItem.decode(entry.element)?.takeUnless { it is InSource } ?: return@forEach
            val known = get(item)
            if (known == null || entry.tag < known) put(item, entry.tag)
        }
    }

    /** Every item of a set, each with its latest addition that stands. */
    internal fun latestAdditions(record: OverlayRecord): Map<ListItem, Hlc> = buildMap {
        sets[record.encode()]?.entries.orEmpty().filter { it.removedAtMillis == null }.forEach { entry ->
            val item = ListItem.decode(entry.element) ?: return@forEach
            put(item, maxOf(entry.tag, get(item) ?: entry.tag))
        }
    }

    private fun Map<ListItem, Hlc>.ofChannels(): Map<Channel, Hlc> = buildMap { this@ofChannels.forEach { (item, at) -> if (item is Channel) put(item, at) } }

    override fun equals(other: Any?) = other is OverlayState && other.byRecord == byRecord && other.sets == sets
    override fun hashCode() = 31 * byRecord.hashCode() + sets.hashCode()

    /** Never what it holds: it says what the user watches. */
    override fun toString() = "OverlayState(${byRecord.size} records, ${sets.size} sets)"

    private companion object {
        val DELETIONS = listOf(OverlayRecord.DeletedSources, OverlayRecord.DeletedProfiles).associateBy { it.encode() }
    }
}
