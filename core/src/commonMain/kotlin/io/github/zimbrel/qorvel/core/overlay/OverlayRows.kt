package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.db.GuideCorrections
import io.github.zimbrel.qorvel.core.db.Overlay_field
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.outdateList
import io.github.zimbrel.qorvel.core.db.outdateLists
import io.github.zimbrel.qorvel.core.db.outdateOverlays
import io.github.zimbrel.qorvel.core.db.withdrawClosedSources
import io.github.zimbrel.qorvel.core.settings.IS_LIST_PER_SOURCE
import io.github.zimbrel.qorvel.core.sync.Outbox

/**
 * The rows of the overlay, in its two tables. Every call is to run in a transaction of its caller: the rows are read in the
 * one that replaces them, so that no other write comes between.
 *
 * No row about a deleted source or profile stays or comes back, whoever wrote it and whenever. The lists of the profiles a change shows in
 * are outdated along with it, and the guide chosen for a channel takes its place ([GuideCorrections]).
 */
internal class OverlayRows(private val database: QorvelDatabase) {
    private val fields = database.overlayFieldQueries
    private val sets = database.overlaySetQueries
    private val outbox = Outbox(database)

    /**
     * Merges [writes] with the rows. Those this device made, [isOwn], wait to be told to the others. What is of [passing], deleted sources and profiles, is written
     * all the same: the caller takes it elsewhere, then deletes them again.
     */
    fun keepFields(writes: Collection<OverlayField>, isOwn: Boolean, passing: Set<String> = emptySet()) {
        val deleted = Deleted(passing)
        val outdated = OutdatedLists()
        val guideChanges = mutableSetOf<String>()
        writes.filterNot { deleted.covers(it.recordId, it.field) }.forEach { write ->
            val stored = fields.selectField(write.recordId, write.field).executeAsOneOrNull()?.toField()
            val kept = if (stored == null) write else latestOf(stored, write)
            if (kept != stored) {
                kept.replaceRow()
                if (isOwn) outbox.note(listOf(kept.recordId to kept.field), emptyList(), kept.hlc.physicalMillis)
                outdated.by(stored, kept)
                if (kept.field in GUIDE_FIELDS) guideChanges += kept.recordId
            }
        }
        outdated.note()
        // Once every field is written: a guide and its channel go together.
        guideChanges.forEach { (OverlayRecord.decode(it) as? OverlayRecord.ChannelMeta)?.let { record -> GuideCorrections(database).follow(record.channel) } }
    }

    /** An encrypted text is there because it wins over any other of its clock value. */
    private fun latestOf(stored: OverlayField, write: OverlayField): OverlayField =
        if (write.value is OverlayValue.Sealed && write.hlc == stored.hlc && write.value != stored.value) write else stored.mergedWith(write)

    /** Merges [entries] with the rows, [isOwn] and [passing] as in [keepFields]. A deleted source or profile among them takes its rows away, wherever it comes in [entries]. */
    fun keepEntries(entries: Collection<OverlaySetEntry>, isOwn: Boolean, passing: Set<String> = emptySet()) {
        val (deletions, others) = entries.partition { it.recordId in DELETIONS }
        // There is no way back: a removal, which only a fault can have written, would undo the deletion everywhere.
        val told = deletions.filter { keep(it.copy(removedAtMillis = null)) }.mapTo(HashSet()) { it.recordId to it.element }
        deletions.groupBy({ DELETIONS.getValue(it.recordId) }, { it.element }).forEach { (record, elements) ->
            elements.mapNotNull(record::idOf).distinct().forEach { id ->
                when (record) {
                    OverlayRecord.DeletedSources -> deleteSource(id, isKnown = record.encode() to record.elementOf(id) !in told)
                    OverlayRecord.DeletedProfiles -> deleteProfile(id)
                }
            }
        }
        if (isOwn) deletions.forEach { outbox.note(emptyList(), listOf(it.recordId to it.element), it.tag.physicalMillis) }
        val deleted = Deleted(passing)
        val kept = others.filterNot { deleted.covers(it.recordId, it.element) }
        val changed = kept.filter(::keep)
        if (isOwn) kept.forEach { outbox.note(emptyList(), listOf(it.recordId to it.element), it.tag.physicalMillis) }
        OutdatedLists().apply { changed.forEach { by(it.recordId, it.element) } }.note()
    }

    /** Removes [elements] from the set [recordId], at [removedAtMillis]: every addition of them held here. */
    fun remove(recordId: String, elements: Collection<String>, removedAtMillis: Long) {
        require(recordId !in DELETIONS) { "A deletion is for good" }
        val removed = elements.filter { sets.removeStanding(removedAtMillis, recordId, it).value > 0L }
        if (removed.isEmpty()) return
        outbox.note(emptyList(), removed.map { recordId to it }, removedAtMillis)
        OutdatedLists().apply { removed.forEach { by(recordId, it) } }.note()
    }

    /**
     * Deletes every row about source [sourceId], of the household and of every profile, tombstones included, but for those that tell what was merged into it. It outdates every list,
     * but for one that [isKnown] to be deleted and left nothing: whoever deletes the source with its channels does so in the same transaction.
     *
     * What is left of a variant stays, be it a single channel, which stands for nothing: another device may have put one with it that is not known here yet.
     */
    fun deleteSource(sourceId: String, isKnown: Boolean = false) {
        // The query finds the text anywhere in the row; only its parts tell whether it is the source.
        val text = OverlayRecord.DeletedSources.elementOf(sourceId)
        val written = fields.selectMentioning(text).executeAsList().filter { sourceId in OverlayRecord.DeletedSources.takingAway(it.record_id, it.field_) }
        written.forEach { fields.deleteField(it.record_id, it.field_) }
        val elements = sets.selectMentioning(text).executeAsList().filter { sourceId in OverlayRecord.DeletedSources.takingAway(it.record_id, it.element) }
        elements.forEach { sets.deleteElement(it.record_id, it.element) }
        outbox.forget(OverlayRecord.DeletedSources, sourceId)
        if (isKnown && written.isEmpty() && elements.isEmpty()) return
        database.outdateLists(sourceId)
        // The others have the same channels, but what is said for every source may be read otherwise.
        database.outdateOverlays()
    }

    /**
     * Deletes the groups that were taken out of the list of each source by devices that did not know of one another. It is for once all that they told is read: a part of it may lack what
     * keeps one. All those that find one write the same, and tell it, for a device that had a channel for it meanwhile.
     */
    fun clearGroupsLeftNowhere() {
        fields.selectBetween(PERSONAL_GROUPS, PERSONAL_GROUPS.pastEvery()).executeAsList().map { it.toField() }.groupBy { it.recordId }.forEach { (recordId, written) ->
            val byField = written.associateBy { it.field }
            val name = byField[NAME]?.takeIf { it.value != OverlayValue.Cleared } ?: return@forEach
            // Most were never taken out of any: their channels are not read.
            if (SourceParts.leftNowhereAt(byField, emptyList()) == null) return@forEach
            val entries = sets.selectByRecord(recordId).executeAsList().mapNotNull { row -> Hlc.decode(row.tag)?.let { OverlaySetEntry(recordId, row.element, it, row.removed_at) } }
            val at = SourceParts.leftNowhereAt(byField, entries)?.takeIf { it > name.hlc } ?: return@forEach
            keepFields(listOf(name.copy(value = OverlayValue.Cleared, hlc = at)), isOwn = true)
        }
    }

    /** Deletes every row of profile [profileId], tombstones included, and those that describe it; the others of the household stay, and those that tell what was merged into it. It outdates its list. */
    fun deleteProfile(profileId: String) {
        val text = OverlayRecord.DeletedProfiles.elementOf(profileId)
        fields.selectMentioning(text).executeAsList().filter { profileId in OverlayRecord.DeletedProfiles.takingAway(it.record_id, it.field_) }.forEach { fields.deleteField(it.record_id, it.field_) }
        sets.selectMentioning(text).executeAsList().filter { profileId in OverlayRecord.DeletedProfiles.takingAway(it.record_id, it.element) }.forEach { sets.deleteElement(it.record_id, it.element) }
        outbox.forget(OverlayRecord.DeletedProfiles, profileId)
        database.outdateList(profileId)
    }

    /**
     * Notes that the source or the profile [id] is deleted, as [record] says, for this device and the others. No clock is asked, so that a device with a
     * wrong time deletes too: the set only grows, and one addition is as good as another. All of them have the
     * same tag, on every device. [atMillis] is only when it waits from, to be told.
     */
    fun markDeleted(record: OverlayRecord.Deletions, id: String, atMillis: Long) {
        keep(OverlaySetEntry(record.encode(), record.elementOf(id), NO_CLOCK, removedAtMillis = null))
        outbox.note(emptyList(), listOf(record.encode() to record.elementOf(id)), atMillis)
    }

    /** What is deleted by now, but for [passing]. */
    private inner class Deleted(passing: Set<String>) {
        private val ids = DELETIONS.values.map { record -> record to sets.selectElements(record.encode()).executeAsList().mapNotNull(record::idOf).toSet() - passing }
            .filter { (_, ids) -> ids.isNotEmpty() }

        fun covers(recordId: String, key: String) = ids.any { (record, ids) -> record.takingAway(recordId, key).any { it in ids } }
    }

    /** Whether it changed anything. */
    private fun keep(entry: OverlaySetEntry): Boolean {
        val tag = entry.tag.encode()
        val stored = sets.selectEntry(entry.recordId, entry.element, tag).executeAsOneOrNull()
            ?.let { entry.copy(removedAtMillis = it.removed_at) }
        val kept = stored?.mergedWith(entry) ?: entry
        if (kept == stored) return false
        sets.replace(kept.recordId, kept.element, tag, kept.removedAtMillis)
        return true
    }

    private fun OverlayField.replaceRow() {
        check(value !is OverlayValue.Text || !isSecretField(field)) { "A secret in clear" }
        val sealed = value as? OverlayValue.Sealed
        fields.replace(
            recordId,
            field,
            (value as? OverlayValue.Text)?.value,
            (value as? OverlayValue.Integer)?.value,
            hlc.physicalMillis,
            hlc.counter.toLong(),
            hlc.deviceId,
            sealed?.cipher,
            sealed?.digest,
        )
    }

    /** The lists that do not hold once the rows are written: those that a source is in, for what is about one source alone. */
    private inner class OutdatedLists {
        /** Every list of a profile. */
        private val profiles = mutableSetOf<String>()

        /** Those of a source, by profile, then those of a source in every profile. */
        private val ofSources = mutableSetOf<Pair<String, String>>()
        private val sources = mutableSetOf<String>()

        /** The channels that came in a group of the user, or left it. */
        private val moved = mutableMapOf<OverlayRecord.PersonalGroupMeta, MutableSet<ListItem>>()
        private var isEveryChild = false

        /** A set changed: those of the household make no list. */
        fun by(recordId: String, element: String) {
            val record = OverlayRecord.decode(recordId) ?: return
            if (record.isOfTitles || (record is SharedRecord && record !is SharedRecord.Playlist)) return
            val item = if (record is OverlayRecord.PersonalGroupMeta) ListItem.decode(element) else null
            if (item == null) record.profileId?.let { of(it, recordId, element) } else moved.getOrPut(record as OverlayRecord.PersonalGroupMeta) { mutableSetOf() } += item
        }

        /** A row of profile [profileId]: of its lists of one source when [key] is about that one alone. */
        private fun of(profileId: String, recordId: String, key: String) {
            val source = sourcesOf(recordId, key).distinct().singleOrNull()
            if (source == null) profiles += profileId else ofSources += profileId to source
        }

        fun by(stored: OverlayField?, kept: OverlayField) {
            when (val record = OverlayRecord.decode(kept.recordId)) {
                // The names and the logos are read as they are, and every gesture writes down those that were delivered.
                is OverlayRecord.ChannelMeta, is OverlayRecord.GroupMeta -> if (kept.field in PLACE_FIELDS || kept.field == VARIANT_ALONE) sources += sourcesOf(kept.recordId, kept.field)
                // A group is there as long as it has a name, whichever it is.
                is OverlayRecord.PersonalGroupMeta ->
                    if (kept.field != NAME || stored?.value !is OverlayValue.Text || kept.value !is OverlayValue.Text) {
                        // A group without a channel is in every list as long as nothing says it is in one.
                        if (SourceField.of(record, kept.field)?.name == SHOWN_IN) profiles += record.profileId else of(record.profileId, kept.recordId, kept.field)
                    }
                // The ranking only picks one of the lists, which are made for each.
                is OverlayRecord.Layout -> if (kept.field == GROUP_VARIANTS) profiles += record.profileId
                is SharedRecord.Playlist -> of(record.profileId, kept.recordId, kept.field)
                // What a child may see is read from the answers for all the profiles it was merged with, and from what tells of the merges.
                is OverlayRecord.ChildAnswers -> isEveryChild = true
                is SharedRecord.SourceTwins, is SharedRecord.ProfileTwins -> if (SharedRecord.mergedOf(kept.field) != null) isEveryChild = true
                // None of the others makes a list yet.
                is SharedRecord -> Unit
                is OverlayRecord.Order -> if (record.container !is OrderContainer.TitleCategories) of(record.profileId, kept.recordId, kept.field)
                else -> record?.takeUnless { it.isOfTitles }?.profileId?.let(profiles::add)
            }
        }

        /** Whether it is about the movies and the series alone, which no list of channels is made from. */
        private val OverlayRecord.isOfTitles: Boolean
            get() = this is OverlayRecord.HiddenCategories || this is OverlayRecord.TitleFavourites || this is OverlayRecord.TitlePlaylist

        fun note() {
            // The first channel of a group and its last one tell in which lists the group is.
            moved.forEach { (group, items) ->
                if ((database.additionsOf(group).keys - items).isEmpty()) profiles += group.profileId else items.forEach { of(group.profileId, group.encode(), it.encode()) }
            }
            val children = if (isEveryChild) database.profileQueries.selectAll().executeAsList().filter { it.is_child }.map { it.id } else emptyList()
            profiles += children
            sources.forEach { database.outdateOverlays(it) }
            profiles.forEach { database.outdateList(it) }
            ofSources.forEach { (profileId, sourceId) -> if (profileId !in profiles && sourceId !in sources) database.outdateList(profileId, sourceId) }
            // What a parent takes back does not stay on the screen until another list is made.
            children.forEach { database.withdrawClosedSources(it, IS_LIST_PER_SOURCE) }
        }
    }

    private companion object {
        val DELETIONS = listOf(OverlayRecord.DeletedSources, OverlayRecord.DeletedProfiles).associateBy { it.encode() }
        val NO_CLOCK = Hlc(physicalMillis = 0, counter = 0, deviceId = "")
        const val PERSONAL_GROUPS = "personal_group/"
    }
}

/** The fields of the records whose identifier starts with [prefix], by record; those this version does not know are left out. */
internal fun QorvelDatabase.fieldsByRecord(prefix: String): Map<OverlayRecord, Map<String, OverlayField>> = buildMap {
    overlayFieldQueries.selectBetween(prefix, prefix.pastEvery()).executeAsList().map { it.toField() }
        .groupBy { it.recordId }
        .forEach { (recordId, fields) -> OverlayRecord.decode(recordId)?.let { put(it, fields.associateBy(OverlayField::field)) } }
}

/** Every text that starts with this prefix, and no other, sorts before the same one with its last character one further. */
private fun String.pastEvery(): String = dropLast(1) + (last() + 1)

/** The items of each set whose record starts with [prefix], read at once. */
internal fun QorvelDatabase.itemsByRecord(prefix: String): Map<OverlayRecord, Set<ListItem>> = buildMap {
    overlaySetQueries.selectAdditionsBetween(prefix, prefix.pastEvery()).executeAsList().groupBy { it.record_id }
        .forEach { (recordId, rows) -> OverlayRecord.decode(recordId)?.let { put(it, rows.mapNotNullTo(LinkedHashSet()) { row -> itemOf(row.element) }) } }
}

/** As [additionsOf], what is of one source alone included, each item with its latest addition. */
internal fun QorvelDatabase.latestAdditionsOf(record: OverlayRecord): Map<ListItem, Hlc> = buildMap {
    overlaySetQueries.selectAdditions(record.encode()).executeAsList().forEach { (element, tag) ->
        val item = ListItem.decode(element) ?: return@forEach
        val at = Hlc.decode(tag) ?: return@forEach
        put(item, maxOf(at, get(item) ?: at))
    }
}

/** What was answered of the sources of the children. */
internal fun QorvelDatabase.childSources(): ChildSources = ChildSources.of(
    listOf(OverlayRecord.ChildAnswers(""), SharedRecord.SourceTwins(""), SharedRecord.ProfileTwins("")).map { it.encode() }
        .flatMap { overlayFieldQueries.selectBetween(it, it.pastEvery()).executeAsList() }.map { it.toField() },
)

/** What the list that profile [profileId] has of source [sourceId] alone takes of what the profile says. */
internal fun QorvelDatabase.partsOf(profileId: String, sourceId: String): SourceParts {
    val isAlone = sourceQueries.selectAll().executeAsList().size == 1
    val isChild = profileQueries.selectIsChild(profileId).executeAsOneOrNull() == true
    return SourceParts(sourceId, isAlone, if (isChild) childSources().lastMergeOf(profileId, sourceId) else null)
}

/** What the lists of every source hide or show; what is of one source alone is no item of theirs. */
private fun itemOf(element: String): ListItem? = ListItem.decode(element)?.takeUnless { it is InSource }

/** The items of the set [record], each with its oldest addition that stands: one added twice stays where it was. */
internal fun QorvelDatabase.additionsOf(record: OverlayRecord): Map<ListItem, Hlc?> = buildMap {
    overlaySetQueries.selectAdditions(record.encode()).executeAsList().forEach { (element, tag) ->
        val item = itemOf(element) ?: return@forEach
        val at = Hlc.decode(tag)
        val known = get(item)
        if (known == null || (at != null && at < known)) put(item, at)
    }
}

internal fun Overlay_field.toField(): OverlayField {
    val text = value_text
    val integer = value_integer
    val cipher = value_cipher
    val value = when {
        cipher != null -> OverlayValue.Sealed(cipher, value_digest.orEmpty())
        text != null -> OverlayValue.Text(text)
        integer != null -> OverlayValue.Integer(integer)
        else -> OverlayValue.Cleared
    }
    return OverlayField(record_id, field_, value, Hlc(hlc_time, hlc_counter.toInt(), device_id))
}
