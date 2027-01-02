package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.closedSources
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.model.GroupMode
import io.github.zimbrel.qorvel.core.profile.PinPass

/**
 * What became of a gesture on the list of a source.
 *
 * @property isOfTheDevice whether this device keeps for itself what it changed: it holds for every source here, and no other device is told.
 */
class SourceWrite internal constructor(val result: HlcResult, val isOfTheDevice: Boolean = false, private val back: suspend (PinPass?) -> HlcResult?) {
    /** Gives back all that the gesture changed, as it was. Null, and nothing is written, for a child's profile without the [pass] of its PIN when that shows something again. */
    suspend fun undo(pass: PinPass? = null): HlcResult? = back(pass)
}

/**
 * How profile [profileId] organises the list that it has of source [sourceId] alone, by the same rules as the site ([SourceGestures]). What is of a source already, as a channel, is written
 * as for the list of them all.
 *
 * What a gesture finds is still so in the transaction that writes it. It is null, and nothing is written, once the group it is about is gone; one about a source deleted meanwhile does nothing.
 */
class SourceListOverlay internal constructor(private val profileId: String, val sourceId: String, private val editor: OverlayEditor) {
    private val hidden = OverlayRecord.Hidden(profileId)

    /** What the database holds of the source and of the profile, and [rows], what the gesture is to look at. */
    private data class Found<T>(val isAlone: Boolean, val isChild: Boolean, val endedAt: Hlc?, val rows: T)

    private fun <T> Found<T>.parts() = SourceParts(sourceId, isAlone, endedAt)

    /** What [make] makes of what [read] finds; [alongside] is written with it. [isHiding] tells that taking it back shows something again. */
    private suspend fun <T> write(
        read: QorvelDatabase.() -> T, isHiding: Boolean = false, alongside: OverlayEditor.Gesture.() -> Unit = {}, make: SourceGestures.(SourceParts, T) -> ListGesture?,
    ): SourceWrite? {
        var made: ListGesture? = null
        val result = editor.gestureOver({
            val sources = sourceQueries.selectAll().executeAsList().map { it.id }
            if (sourceId !in sources) return@gestureOver null
            val isChild = profileQueries.selectIsChild(profileId).executeAsOneOrNull() == true
            Found(sources.size == 1, isChild, if (isChild) childSources().lastMergeOf(profileId, sourceId) else null, read())
        }) { found ->
            made = if (found == null) ListGesture(emptyList(), emptyList()) else SourceGestures(profileId, found.parts(), found.isChild).make(found.parts(), found.rows)
            made?.let { write(it.changes) }
            if (found != null) alongside()
        }
        if (result !is HlcResult.Issued) return SourceWrite(result) { result }
        val undo = made?.undo ?: return null
        return SourceWrite(result) { pass ->
            val back = suspend { editor.gesture { write(undo) } }
            if (isHiding) editor.unlocked(profileId, pass, back) else back()
        }
    }

    /** Hides them all in one gesture: [items] as their providers deliver them, and [groups] QorveL made, in this list alone, or for a child in all but those where they show now. */
    suspend fun hide(items: Collection<Delivered<*>>, groups: Collection<DetectedGroup>): SourceWrite? {
        require(items.isNotEmpty() || groups.isNotEmpty()) { "Nothing to hide" }
        val delivered = items.map { it.item }
        return write({ latestAdditionsOf(hidden).let { it to showing(groups, it) } }, isHiding = true, alongside = { describe(items) }) { _, (standing, showing) ->
            val detected = hide(groups, standing) { showing.getValue(it) }
            ListGesture(delivered.map { it.change(isIn = true) } + detected.changes, delivered.filter { it !in standing }.map { it.change(isIn = false) } + detected.undo)
        }
    }

    /** For a child, the other sources whose list shows each of [groups] now: neither one that is closed, nor one where it was hidden since that list was made. */
    private fun QorvelDatabase.showing(groups: Collection<DetectedGroup>, standing: Map<ListItem, Hlc>): Map<DetectedGroup, List<String>> {
        if (groups.isEmpty() || profileQueries.selectIsChild(profileId).executeAsOneOrNull() != true) return groups.associateWith { emptyList() }
        val closed = closedSources(profileId, isListPerSource = true)
        val others = sourceQueries.selectAll().executeAsList().map { it.id }.filter { it != sourceId && it !in closed }
            .associateWith { other -> partsOf(profileId, other).hiddenOf(standing).mapTo(HashSet()) { it.asOther() } }
        return groups.associateWith { group ->
            val listed = group.asOther()
            others.filter { (other, hiddenThere) -> listed !in hiddenThere && effectiveListQueries.selectShowsGroup(listed.encode(), profileId, other).executeAsOne() }.keys.toList()
        }
    }

    /** Shows [items] again in this list. Null, and nothing is written, for a child's profile without [pass], that of its PIN. */
    suspend fun show(items: Collection<ListItem>, pass: PinPass? = null): SourceWrite? {
        if (pass?.profileId != profileId && editor.isChild(profileId)) return null
        val (groups, others) = items.partition { it is DetectedGroup }
        val (categories, channels) = others.partition { it is TitleCategory }
        val ofCategories = OverlayRecord.HiddenCategories(profileId)
        return write({ latestAdditionsOf(hidden) to latestAdditionsOf(ofCategories).keys }) { _, (standing, notShown) ->
            val detected = show(groups.map { it as DetectedGroup }, standing)
            val shown = channels.filter { it in standing }.map { hidden to it } + categories.filter { it in notShown }.map { ofCategories to it }
            fun changes(isIn: Boolean) = shown.map { (record, item) -> RecordChange.Element(record.encode(), item.encode(), isIn) }
            ListGesture(changes(isIn = false) + detected.changes, changes(isIn = true) + detected.undo)
        }
    }

    private fun ListItem.change(isIn: Boolean) = RecordChange.Element(hidden.encode(), encode(), isIn)

    /** Puts groups of a provider or of QorveL at [positions], keys of [FractionalIndex] made for this list. */
    suspend fun place(positions: Map<ListItem, String>): SourceWrite? {
        positions.values.forEach(::requirePosition)
        return write({ fieldsOf(OverlayRecord.Order(profileId, OrderContainer.Groups)) }) { _, fields -> place(positions, fields) }
    }

    /** How the lists are grouped: by what this device keeps for itself, or by what is said of this source, or of all of them. */
    suspend fun layout(): ListLayout = editor.layoutOf(profileId, sourceId)

    /** A device that keeps its own ranking has one for all its sources: that one changes then, and nothing is said to the others. */
    suspend fun setRanking(ranking: ChannelRanking): SourceWrite = editor.choose(profileId, sourceId, RANKING, ranking.code)

    /** As [setRanking]. */
    suspend fun setGroupMode(mode: GroupMode): SourceWrite = editor.choose(profileId, sourceId, GROUP_MODE, mode.code)

    /** The groups of the user that are in this list, in no order, as it has them. */
    suspend fun groups(): Map<PersonalGroup, PersonalGroupState> = editor.reading { ownGroups().shownBy(partsOf(profileId, sourceId)) }

    private fun Map<PersonalGroup, OwnGroup>.shownBy(parts: SourceParts): Map<PersonalGroup, PersonalGroupState> = buildMap {
        this@shownBy.values.filter { parts.hasGroup(it.fields, it.channels) }.forEach { its -> PersonalGroupState.of(parts.fieldsOf(its.fields))?.let { put(its.group, it) } }
    }

    /** Has [groups] of the user come one after the other between [after] and [before] in this list, null at its ends; null too when one of them is no longer there, or when they are the other way round. */
    suspend fun moveGroups(groups: List<PersonalGroup>, after: PersonalGroup?, before: PersonalGroup?): SourceWrite? = write({ ownGroups() }) { parts, all ->
        val places = all.shownBy(parts).mapValues { it.value.position }
        if (groups.any { it !in places }) null else placesBetween(places, groups, after, before)?.let { placeGroups(it, all) }
    }

    /** As [ProfileOverlay.createGroup]; one without any channel is in this list alone. */
    suspend fun createGroup(name: String, members: Collection<Delivered<Channel>>): CreatedGroup = editor.profile(profileId).createGroup(name, position = null, members, inListOf = sourceId)

    /** Calls [group] [name]: in this list alone when something of another source is in it. */
    suspend fun renameGroup(group: PersonalGroup, name: String): SourceWrite? {
        requireName(name)
        return write({ ownGroup(group) }) { _, its -> its?.let { rename(it, name) } }
    }

    /** Deletes [group], or takes it out of this list when something of another source is in it, which stays there. [places] are those of its channels, for them to come back to. */
    suspend fun deleteGroup(group: PersonalGroup, places: Map<ListItem, String>): SourceWrite? {
        places.values.forEach(::requirePosition)
        return write({ ownGroup(group) }) { _, its -> its?.let { delete(it, places.filterKeys { item -> item is Channel && item in it.channels && item.sourceId == sourceId }.mapKeys { (item, _) -> item as Channel }) } }
    }

    /** Takes [channels] out of [group], which stays in this list without any. [places] as in [deleteGroup]. */
    suspend fun removeMembers(group: PersonalGroup, channels: Collection<Channel>, places: Map<ListItem, String> = emptyMap()): SourceWrite? {
        places.values.forEach(::requirePosition)
        val record = OverlayRecord.PersonalGroupMeta(profileId, group).encode()
        val order = OverlayRecord.Order(profileId, group).encode()
        return write({ ownGroup(group) }) { _, its ->
            val removed = its?.let { all -> channels.distinct().filter { it in all.channels } } ?: return@write null
            val emptied = emptiedOf(its, removed)
            ListGesture(
                removed.map { RecordChange.Element(record, it.encode(), isIn = false) } + emptied.changes,
                removed.map { RecordChange.Element(record, it.encode(), isIn = true) } +
                    removed.mapNotNull { channel -> places[channel]?.let { RecordChange.Field(order, channel.encode(), OverlayValue.Text(it)) } } + emptied.undo,
            )
        }
    }

    /** Null for a group that was deleted. */
    private fun QorvelDatabase.ownGroup(group: PersonalGroup): OwnGroup? {
        val record = OverlayRecord.PersonalGroupMeta(profileId, group)
        return ownGroup(record, fieldsOf(record))
    }

    private fun QorvelDatabase.ownGroup(record: OverlayRecord.PersonalGroupMeta, fields: Map<String, OverlayField>): OwnGroup? =
        if (PersonalGroupState.of(fields) == null) null else OwnGroup(record.group, fields, additionsOf(record).keys.filterIsInstanceTo(HashSet()))

    private fun QorvelDatabase.ownGroups(): Map<PersonalGroup, OwnGroup> = buildMap {
        fieldsByRecord(OverlayRecord.groupsPrefix(profileId)).forEach { (record, fields) -> if (record is OverlayRecord.PersonalGroupMeta) ownGroup(record, fields)?.let { put(record.group, it) } }
    }
}

internal fun QorvelDatabase.fieldsOf(record: OverlayRecord): Map<String, OverlayField> =
    overlayFieldQueries.selectByRecord(record.encode()).executeAsList().associate { it.field_ to it.toField() }
