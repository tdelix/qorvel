package io.github.zimbrel.qorvel.core.overlay

/** A group of the user as it is kept: its [fields], of every source, and its [channels], of any of them. */
data class OwnGroup(val group: PersonalGroup, val fields: Map<String, OverlayField>, val channels: Set<Channel>) {
    // It is what the user watches.
    override fun toString() = "OwnGroup(${channels.size})"
}

/**
 * What profile [profileId] writes as it arranges the list of one source, which [parts] tell. It writes for this source alone, or for every one as former versions do when the household has
 * no other: what was said for this one then goes, for it not to hide what those versions write next. It does not come back either: what held in the list is then given back to every one.
 *
 * It is told what is kept rather than what the list shows, which another device may have changed since; the app and the site write the same.
 *
 * @param isChild has what is hidden from a child in one source hidden in all of them, but where it shows now: a former version, or a source that is added later, is to show no more.
 */
class SourceGestures(private val profileId: String, private val parts: SourceParts, private val isChild: Boolean) {
    private val sourceId = parts.sourceId
    private val hidden = OverlayRecord.Hidden(profileId).encode()

    /**
     * Hides [groups], [standing] being all that the profile hides, with the latest of the additions of each. [showing] gives the other sources whose list shows a group now: asked for a child
     * alone, and only for a group that nothing hides everywhere.
     */
    fun hide(groups: Collection<DetectedGroup>, standing: Map<ListItem, Hlc>, showing: (DetectedGroup) -> Collection<String>): ListGesture {
        if (parts.isAlone) {
            val hiddenHere = hiddenHere(standing)
            val own = groups.flatMap { ownOf(it, standing) }
            // Shown there in spite of all, it would come back so though it was hidden since.
            val back = own.filterNot { it.isShown && it.item.asOther() in hiddenHere }
            return ListGesture(having(groups) + lacking(own), lacking(groups.filter { it !in standing }) + having(back))
        }
        val written = groups.flatMap { group ->
            val isEverywhere = standing.keys.any { it !is InSource && it.asOther() == group.asOther() }
            // In this order: whoever gives each a clock value of its own has the exceptions come last.
            listOf(InSource(sourceId, group)) + if (isChild && !isEverywhere) listOf(group) + showing(group).sorted().map { InSource(it, group, isShown = true) } else emptyList()
        }
        return ListGesture(having(written), lacking(written.filter { (it as? InSource)?.isShown == true || it !in standing }))
    }

    /**
     * Shows [groups] again, those that are hidden in the list. All that hides one there goes, what followed a source merged into this one included; what hides it in every list stays, with
     * an exception for this one.
     */
    fun show(groups: Collection<DetectedGroup>, standing: Map<ListItem, Hlc>): ListGesture {
        val hiddenHere = hiddenHere(standing)
        val shown = groups.filter { it.asOther() in hiddenHere }.distinctBy { it.asOther() }
        val own = shown.flatMap { ownOf(it, standing) }.filterNot { it.isShown }
        if (parts.isAlone) {
            // Under either of its names, for a theme of no name.
            val common = shown.flatMap { group -> standing.keys.filter { it !is InSource && it.asOther() == group.asOther() } }
            // An exception that hid nothing any more is not to hold again.
            return ListGesture(lacking(common + own) + lacking(shown.flatMap { ownOf(it, standing) }.filter { it.isShown }), having(common + own))
        }
        val everywhere = standing.keys.filter { it !is InSource }.mapTo(HashSet()) { it.asOther() }
        val exceptions = shown.filter { it.asOther() in everywhere }.map { InSource(sourceId, it, isShown = true) }
        return ListGesture(lacking(own) + having(exceptions), having(own) + lacking(exceptions))
    }

    private fun hiddenHere(standing: Map<ListItem, Hlc>): Set<ListItem> = parts.hiddenOf(standing).mapTo(HashSet()) { it.asOther() }

    /** All that is said of [group] for this source, a theme of no name under either of its names. */
    private fun ownOf(group: DetectedGroup, standing: Map<ListItem, Hlc>): List<InSource> =
        standing.keys.filterIsInstance<InSource>().filter { it.sourceId == sourceId && it.item.asOther() == group.asOther() }

    /** Puts the groups that a provider or QorveL made at [positions] among those of their kind, [fields] being those of their order. Those of a provider are of their source already. */
    fun place(positions: Map<ListItem, String>, fields: Map<String, OverlayField>): ListGesture {
        val record = OverlayRecord.Order(profileId, OrderContainer.Groups).encode()
        // One that does not read holds nowhere.
        val read = fields.filterValues { it.position() != null }
        return positions.map { (item, position) ->
            val own = (item as? DetectedGroup)?.let { InSource(sourceId, it).encode() }
            said(record, item.encode(), own, OverlayValue.Text(position), read)
        }.together()
    }

    /** Gives [field] of the layout, one of [OF_A_SOURCE], the [value]; [fields] are those of the layout. */
    fun choose(field: String, value: OverlayValue, fields: Map<String, OverlayField>): ListGesture {
        require(field in OF_A_SOURCE) { "The same in every list" }
        return said(OverlayRecord.Layout(profileId).encode(), field, SourceField(field, sourceId).encode(), value, fields)
    }

    /** Puts groups of the user at [positions] in the list, which is not the order of the others. */
    fun placeGroups(positions: Map<PersonalGroup, String>, groups: Map<PersonalGroup, OwnGroup>): ListGesture = positions.map { (group, position) ->
        said(recordOf(group), POSITION, SourceField(POSITION, sourceId).encode(), OverlayValue.Text(position), groups[group]?.fields.orEmpty())
    }.together()

    /** What a group that is made in this list, without any channel, says besides: it would be in all of them. */
    fun madeEmpty(group: PersonalGroup): List<RecordChange> = if (parts.isAlone) emptyList() else listOf(shownIn(group, sourceId, isShown = true))

    /** Calls [its] group [name]: in this list alone when it has something of another one. */
    fun rename(its: OwnGroup, name: String): ListGesture {
        val record = recordOf(its.group)
        val own = SourceField(NAME, sourceId).encode()
        return if (its.isElsewhere()) alone(record, own, OverlayValue.Text(name), its.fields) else common(record, NAME, own, OverlayValue.Text(name), its.fields)
    }

    /** What taking [removed] out of [its] group says besides: it stays, empty, in each list whose last channel goes. */
    fun emptiedOf(its: OwnGroup, removed: Collection<Channel>): ListGesture {
        if (parts.isAlone) return ListGesture(emptyList(), emptyList())
        val left = (its.channels - removed.toSet()).mapTo(HashSet()) { it.sourceId }
        val emptied = removed.filter { it in its.channels }.map { it.sourceId }.distinct().filter { it !in left && !its.isSaidIn(it) }
        return emptied.map { shownIn(its.group, it, isShown = true).with(its.fields) }.together()
    }

    /**
     * Deletes [its] group from this list: with the channels that this source has there when something of another one is in it, which goes on as it was, and for good otherwise. [places] are
     * where those channels are, for them to come back there.
     */
    fun delete(its: OwnGroup, places: Map<Channel, String>): ListGesture {
        val record = recordOf(its.group)
        // Its channels stay, for its name alone to bring it back with them.
        if (!its.isElsewhere()) return common(record, NAME, SourceField(NAME, sourceId).encode(), OverlayValue.Cleared, its.fields)
        val here = its.channels.filter { it.sourceId == sourceId }.map { it.encode() }
        val out = shownIn(its.group, sourceId, isShown = false).with(its.fields)
        val order = OverlayRecord.Order(profileId, its.group).encode()
        return ListGesture(
            here.map { RecordChange.Element(record, it, isIn = false) } + out.changes,
            here.map { RecordChange.Element(record, it, isIn = true) } + places.map { (channel, place) -> RecordChange.Field(order, channel.encode(), OverlayValue.Text(place)) } + out.undo,
        )
    }

    private fun recordOf(group: PersonalGroup) = OverlayRecord.PersonalGroupMeta(profileId, group).encode()

    private fun shownIn(group: PersonalGroup, sourceId: String, isShown: Boolean) =
        RecordChange.Field(recordOf(group), SourceField(SHOWN_IN, sourceId).encode(), OverlayValue.Integer(if (isShown) 1 else 0))

    /** Whether another source has something in it: a channel, or that the group stays in its list. */
    private fun OwnGroup.isElsewhere(): Boolean =
        !parts.isAlone && (channels.any { it.sourceId != sourceId } || SourceParts.sourcesShowing(fields).any { it != sourceId })

    private fun OwnGroup.isSaidIn(sourceId: String): Boolean = sourceId in SourceParts.sourcesShowing(fields)

    /** Gives [value] to what [field] is in every list and [own] in this one, null for what is not told apart. */
    private fun said(record: String, field: String, own: String?, value: OverlayValue, fields: Map<String, OverlayField>): ListGesture =
        if (own == null || parts.isAlone) common(record, field, own, value, fields) else alone(record, own, value, fields)

    private fun alone(record: String, own: String, value: OverlayValue, fields: Map<String, OverlayField>): ListGesture = RecordChange.Field(record, own, value).with(fields)

    /**
     * With one source, the later of the two values holds: given back both at one clock value, it might be the other one. What held goes to every list then, and nothing is said of this
     * one any more.
     */
    private fun common(record: String, field: String, own: String?, value: OverlayValue, fields: Map<String, OverlayField>): ListGesture {
        val isSaidHere = own != null && (fields[own]?.value ?: OverlayValue.Cleared) != OverlayValue.Cleared
        val goes = if (isSaidHere) listOf(RecordChange.Field(record, checkNotNull(own), OverlayValue.Cleared).with(fields)) else emptyList()
        if (!parts.isAlone) return (listOf(RecordChange.Field(record, field, value).with(fields)) + goes).together()
        return ListGesture(listOf(RecordChange.Field(record, field, value)) + goes.flatMap { it.changes }, listOf(RecordChange.Field(record, field, parts.valueOf(field, own, fields))))
    }

    /** This change, with what gives back to the field what it has among [fields], those of its record. */
    private fun RecordChange.Field.with(fields: Map<String, OverlayField>) = ListGesture(listOf(this), listOf(copy(value = fields[field]?.value ?: OverlayValue.Cleared)))

    private fun List<ListGesture>.together() = ListGesture(flatMap { it.changes }, flatMap { it.undo })

    private fun having(items: Collection<ListItem>): List<RecordChange> = items.map { RecordChange.Element(hidden, it.encode(), isIn = true) }

    private fun lacking(items: Collection<ListItem>): List<RecordChange> = items.map { RecordChange.Element(hidden, it.encode(), isIn = false) }

    companion object {
        /** What a source may have of its own in the layout of a profile. */
        val OF_A_SOURCE = setOf(RANKING, GROUP_MODE)
    }
}
